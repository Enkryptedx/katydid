package com.katydid.app

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper

/**
 * One-shot Bluetooth **Classic** (BR/EDR) inquiry.
 *
 * ## Why this exists at all
 *
 * [BluetoothRadioScanner] scans Bluetooth LE, and an LE scan can never return a
 * Classic-only device - they are different discovery mechanisms on the same
 * radio. That blind spot is why [SignatureCategory.CARD_SKIMMER] shipped
 * switched off: the skimmer modules people actually worry about (HC-05, HC-06,
 * HC-03, RN42, BT04-A) are Classic serial modules, so a BLE-only app is
 * structurally incapable of seeing them however good its signature table is.
 *
 * This class is the radio layer that reaches them. It runs **one inquiry per
 * tap** and then stops.
 *
 * ## What it deliberately does not do
 *
 * - **No background or repeating inquiry.** A Classic inquiry is a noisy,
 *   higher-power operation that also degrades the concurrent LE scan, which is
 *   exactly why it is not the app's default scan mode. One tap, one inquiry.
 * - **It never connects, pairs or bonds.** An inquiry is a broadcast-and-listen
 *   operation, the same as the phone's own "available devices" list.
 * - **It never performs SDP.** This is the honest limit on skimmer matching:
 *   confirming a device exposes the Serial Port Profile (UUID 0x1101) requires
 *   either [BluetoothDevice.getUuids], which returns nothing for a device that
 *   has never been bonded, or [BluetoothDevice.fetchUuidsWithSdp], which opens
 *   an actual SDP query to the device. The second is a connection in all but
 *   name and needs BLUETOOTH_CONNECT, which this app does not request and whose
 *   absence is a documented promise in the manifest. So matching is done on the
 *   inquiry's own broadcast fields and the UI says SPP is not checked rather
 *   than implying it is.
 *
 * ## Where the data comes from
 *
 * Everything is read out of the [BluetoothDevice.ACTION_FOUND] broadcast:
 * [BluetoothDevice.EXTRA_NAME] for the friendly name,
 * [BluetoothDevice.EXTRA_RSSI] for signal, and [BluetoothDevice.EXTRA_CLASS]
 * for the Class of Device. None of those needs BLUETOOTH_CONNECT -
 * deliberately not [BluetoothDevice.getName], which does.
 */
class ClassicBluetoothScanner(private val context: Context) {

    private val manager: BluetoothManager? =
        context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager

    private val adapter: BluetoothAdapter? get() = manager?.adapter

    private val main = Handler(Looper.getMainLooper())

    private var receiver: BroadcastReceiver? = null
    private var timeout: Runnable? = null

    /** False on a device with no Bluetooth radio at all. */
    val isSupported: Boolean get() = adapter != null

    /** False when the user has Bluetooth switched off; we never switch it on. */
    val isEnabled: Boolean get() = adapter?.isEnabled == true

    /** True between [startInquiry] and its completion callback. */
    var isRunning: Boolean = false
        private set

    /**
     * Runs one inquiry.
     *
     * @param onDevice called on the main thread for each Classic device heard.
     * @param onFinished called exactly once, with the reason the inquiry ended.
     * @return false when the radio is missing, switched off, or the platform
     *   refuses the inquiry. Never throws: a missing grant degrades to "no
     *   results" rather than a crash, same contract as the LE scanner.
     */
    fun startInquiry(
        onDevice: (ClassicDevice) -> Unit,
        onFinished: (ClassicInquiryOutcome) -> Unit,
    ): Boolean {
        if (isRunning) return false
        val adapter = this.adapter ?: return false
        if (!adapter.isEnabled) return false

        val created = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                when (intent?.action) {
                    BluetoothDevice.ACTION_FOUND -> {
                        val device = readFound(intent) ?: return
                        onDevice(device)
                    }

                    BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> {
                        finish(ClassicInquiryOutcome.COMPLETED, onFinished)
                    }
                }
            }
        }

        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_FOUND)
            addAction(BluetoothAdapter.ACTION_DISCOVERY_STARTED)
            addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
        }

        // These are protected system broadcasts, so the export flag is not
        // strictly required - it is passed anyway because targetSdk 35 is past
        // the point where an unflagged dynamic registration is a hard error for
        // anything that is NOT a protected broadcast, and relying on that
        // distinction is a trap for the next person to add an action here.
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(created, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                context.registerReceiver(created, filter)
            }
        }.getOrElse { return false }

        receiver = created
        isRunning = true

        // An already-running inquiry (the user's own phone settings screen, say)
        // has to be cancelled or startDiscovery returns false.
        if (adapter.isDiscovering) {
            runCatching { adapter.cancelDiscovery() }
        }

        val started = runCatching { adapter.startDiscovery() }.getOrDefault(false)
        if (!started) {
            finish(ClassicInquiryOutcome.REFUSED, onFinished)
            return false
        }

        // Backstop. ACTION_DISCOVERY_FINISHED is the normal path, but if the
        // broadcast never arrives - radio switched off mid-inquiry, or the
        // platform dropping it - the UI must not sit on a spinner forever.
        val guard = Runnable { finish(ClassicInquiryOutcome.TIMED_OUT, onFinished) }
        timeout = guard
        main.postDelayed(guard, Tuning.DEEP_SCAN_TIMEOUT_MS)
        return true
    }

    /**
     * Stops an inquiry in progress and reports it as cancelled.
     *
     * Called when the user leaves the screen, so an inquiry can never outlive
     * the thing that asked for it.
     */
    fun cancel(onFinished: (ClassicInquiryOutcome) -> Unit = {}) {
        if (!isRunning) return
        finish(ClassicInquiryOutcome.CANCELLED, onFinished)
    }

    private fun finish(
        outcome: ClassicInquiryOutcome,
        onFinished: (ClassicInquiryOutcome) -> Unit,
    ) {
        if (!isRunning) return
        isRunning = false

        timeout?.let { main.removeCallbacks(it) }
        timeout = null

        runCatching { adapter?.cancelDiscovery() }

        receiver?.let { current ->
            // Unregistering a receiver that is already gone throws; the app
            // must not crash on a lifecycle race.
            runCatching { context.unregisterReceiver(current) }
        }
        receiver = null

        onFinished(outcome)
    }

    /**
     * Reads one ACTION_FOUND broadcast.
     *
     * Returns null when the broadcast carries no device, which the platform
     * does occasionally deliver.
     */
    private fun readFound(intent: Intent): ClassicDevice? {
        val device: BluetoothDevice? =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
            }
        val address = device?.address ?: return null

        // EXTRA_NAME, never device.getName(): the latter needs
        // BLUETOOTH_CONNECT. A Classic device can legitimately report no name.
        val name = intent.getStringExtra(BluetoothDevice.EXTRA_NAME)?.trim()?.takeIf {
            it.isNotEmpty()
        }

        val rssi = intent.getShortExtra(BluetoothDevice.EXTRA_RSSI, Short.MIN_VALUE)
            .takeIf { it != Short.MIN_VALUE }
            ?.toInt()

        val deviceClass: BluetoothClass? =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(BluetoothDevice.EXTRA_CLASS, BluetoothClass::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(BluetoothDevice.EXTRA_CLASS)
            }

        return ClassicDevice(
            address = address,
            name = name,
            rssi = rssi,
            majorClass = deviceClass?.majorDeviceClass,
            deviceClass = deviceClass?.deviceClass,
            match = Signatures.matchClassic(name, deviceClass),
        )
    }
}

/** How one inquiry ended. The UI says which, rather than just "done". */
enum class ClassicInquiryOutcome {
    /** The platform reported discovery finished: a complete inquiry. */
    COMPLETED,

    /** The platform refused to start one. */
    REFUSED,

    /** No finish broadcast arrived inside the backstop window. */
    TIMED_OUT,

    /** The user left before it finished. */
    CANCELLED,
}

/**
 * One Classic device heard during an inquiry.
 *
 * [address] is held only to de-duplicate repeat broadcasts for the same device
 * within one inquiry; it is never written anywhere and never shown in full.
 */
data class ClassicDevice(
    val address: String,
    val name: String?,
    val rssi: Int?,
    val majorClass: Int?,
    val deviceClass: Int?,
    val match: SignatureMatch?,
) {
    /** Last two bytes only, matching how the LE list renders an address. */
    val shortId: String
        get() = address.takeLast(5)
}
