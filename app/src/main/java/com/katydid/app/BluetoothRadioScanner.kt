package com.katydid.app

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanRecord
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.util.Locale

/**
 * Passive Bluetooth LE listener.
 *
 * Starts a scan, reads the advertisements that arrive, stops. That is the
 * whole lifecycle. It **never** connects, pairs, bonds, reads a GATT
 * characteristic, or transmits anything: a BLE scan is a receive-only
 * operation, and nothing in this class does more than receive.
 *
 * The device name comes from [ScanResult.getScanRecord]'s advertisement
 * payload, deliberately not from `BluetoothDevice.getName()` - the latter
 * needs BLUETOOTH_CONNECT, which this app does not request.
 *
 * Classic (non-LE) Bluetooth discovery is not used. It is a noisier,
 * higher-power inquiry, and reading names from it needs BLUETOOTH_CONNECT.
 * Devices that advertise only over classic Bluetooth will therefore not
 * appear - a known limitation the UI states.
 *
 * ## Extended advertising (Bluetooth 5)
 *
 * Android's scanner defaults to `setLegacy(true)`: only Bluetooth 4.x-style
 * advertisements are reported and every extended advertisement - including
 * Remote ID over Bluetooth 5 Long Range (Coded PHY), which is how a drone
 * carries a whole message pack in one frame - is silently dropped. So this
 * asks for `setLegacy(false)`, on every PHY the controller supports when it
 * has Coded PHY, which returns BOTH legacy and extended advertisements. A
 * platform that refuses that (synchronously, or via [ScanCallback.onScanFailed])
 * is retried once with the legacy settings this class always used, and stays
 * on them for the life of the scanner. See [chooseBleScanPlan].
 */
class BluetoothRadioScanner(private val context: Context) {

    private val manager: BluetoothManager? =
        context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager

    private val main = Handler(Looper.getMainLooper())

    private var callback: ScanCallback? = null

    /**
     * Set once the platform has refused a non-legacy scan. Never cleared: a
     * controller that could not do it a minute ago cannot do it now, and
     * retrying on every window would spend scan starts against the
     * 5-in-30-seconds limit for nothing.
     */
    private var extendedRefused = false

    /** The settings the live scan (or the last one) actually ran with. */
    var activePlan: BleScanPlan = BleScanPlan.LEGACY
        private set

    /** Kept so a fallback restart can re-deliver to the same consumer. */
    private var consumer: ((DetectedDevice) -> Unit)? = null

    /** False on a device with no Bluetooth radio at all. */
    val isSupported: Boolean get() = manager?.adapter != null

    /** False when the user has Bluetooth switched off; we never switch it on. */
    val isEnabled: Boolean get() = manager?.adapter?.isEnabled == true

    /**
     * Whether a scan is currently armed.
     *
     * Locate mode runs one continuous scan rather than the windowed duty
     * cycle, so it needs to know whether the platform dropped that scan
     * underneath it — [onScanFailed] clears the callback, and without this the
     * Locate meter would sit dead forever waiting on advertisements that are
     * no longer being delivered.
     */
    val isScanning: Boolean get() = callback != null

    /**
     * Begins a scan window.
     *
     * @return false when the radio is unavailable, off, or the platform
     *   refuses the scan - never a thrown exception, so a missing grant
     *   degrades to "no results" rather than a crash.
     */
    fun start(onDevice: (DetectedDevice) -> Unit): Boolean {
        if (callback != null) return true
        val adapter = manager?.adapter?.takeIf { it.isEnabled } ?: return false
        val scanner = adapter.bluetoothLeScanner ?: return false
        consumer = onDevice

        // Both capability reads are API 26 and need no permission. A refused
        // read counts as "not supported", which lands on the legacy plan - the
        // settings this class has always used - rather than on a start that
        // would be refused anyway.
        val plan = chooseBleScanPlan(
            extendedAdvertisingSupported =
                runCatching { adapter.isLeExtendedAdvertisingSupported }.getOrDefault(false),
            codedPhySupported = runCatching { adapter.isLeCodedPhySupported }.getOrDefault(false),
            extendedRefused = extendedRefused,
        )
        if (startWith(scanner, plan, onDevice)) return true
        if (plan == BleScanPlan.LEGACY) return false

        // The platform refused the extended scan outright. Fall back to
        // today's settings, once, and remember the refusal.
        extendedRefused = true
        return startWith(scanner, BleScanPlan.LEGACY, onDevice)
    }

    private fun startWith(
        scanner: android.bluetooth.le.BluetoothLeScanner,
        plan: BleScanPlan,
        onDevice: (DetectedDevice) -> Unit,
    ): Boolean {
        val settings = scanSettingsFor(plan)

        val created = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult?) {
                result?.let { publish(it, onDevice) }
            }

            override fun onBatchScanResults(results: MutableList<ScanResult>?) {
                results?.forEach { publish(it, onDevice) }
            }

            override fun onScanFailed(errorCode: Int) {
                // Nothing to report and nothing to log: an error code here is
                // not scan data, and the UI already distinguishes "radio off"
                // from "no devices".
                val wasThisScan = callback === this
                stopScanOnly()
                // A non-legacy scan the platform accepted and then failed is
                // retried once on the legacy settings. Not for "scanning too
                // frequently" (code 6): that is the start budget, not the
                // settings, and another start would make it worse.
                if (wasThisScan && plan != BleScanPlan.LEGACY && errorCode != 6) {
                    extendedRefused = true
                    main.post {
                        // consumer is cleared by stop(), so a window that
                        // ended before this ran does not get a scan restarted
                        // into its rest phase.
                        val again = consumer ?: return@post
                        if (callback == null) start(again)
                    }
                }
            }
        }

        // No filters: a filtered scan would only return devices we already
        // know to look for, and the whole point is to also list the unknowns.
        val started = runCatching {
            scanner.startScan(null, settings, created)
        }.isSuccess
        if (!started) return false

        callback = created
        activePlan = plan
        return true
    }

    /**
     * Foreground, user-initiated, short window: latency matters more than the
     * small power saving of a balanced scan. The legacy plan is exactly the
     * builder this class shipped with; the other two add only the
     * extended-advertising flags.
     */
    private fun scanSettingsFor(plan: BleScanPlan): ScanSettings {
        val builder = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
        when (plan) {
            BleScanPlan.LEGACY -> Unit
            // Legacy AND extended advertisements, on the 1M PHY the
            // controller scans by default.
            BleScanPlan.EXTENDED -> builder.setLegacy(false)
            // Legacy AND extended, on every PHY the controller has - which is
            // what reaches a Long Range (Coded PHY) Remote ID broadcast.
            BleScanPlan.EXTENDED_ALL_PHYS -> builder
                .setLegacy(false)
                .setPhy(ScanSettings.PHY_LE_ALL_SUPPORTED)
        }
        return builder.build()
    }

    fun stop() {
        consumer = null
        stopScanOnly()
    }

    /** Tears the platform scan down without forgetting who wanted it. */
    private fun stopScanOnly() {
        val current = callback ?: return
        callback = null
        runCatching {
            manager?.adapter?.takeIf { it.isEnabled }?.bluetoothLeScanner?.stopScan(current)
        }
    }

    /**
     * Scan callbacks arrive on a binder thread; hop to main before handing the
     * result to Compose state.
     */
    private fun publish(result: ScanResult, onDevice: (DetectedDevice) -> Unit) {
        val record = result.scanRecord
        val advertised = record?.deviceName?.trim()?.takeIf { it.isNotEmpty() }
        val address = runCatching { result.device?.address }.getOrNull() ?: return

        // Read once and used twice: the matcher needs it to decide whether the
        // maker registry may be consulted, and the detail page needs it to tell
        // the user whether this address will still be this device tomorrow.
        // Asking the platform twice could hand back two different answers for
        // one advertisement, which would put a match and a label at odds.
        val addressKind = bluetoothAddressKind(result)

        // ASTM F3411 Remote ID, when the advertisement carries it. Decoded
        // here because the ScanRecord does not survive into the device list.
        val remoteId = parseRemoteId(record)

        val device = DetectedDevice(
            key = "bt:$address",
            kind = RadioKind.BLUETOOTH,
            shortId = shortenAddress(address),
            name = advertised,
            rssi = result.rssi,
            channel = null,
            // The address is passed so the maker tables can be consulted.
            // Without it an Axon body camera advertising from its public
            // 00:25:DF address, with no company ID and no name, matched
            // nothing at all and was listed as unknown.
            // The address TYPE travels with it, because the bit heuristic
            // that stands in for it is lossy: treating top bits 0b01 and 0b11
            // as random excludes 48 of our 117 maker prefixes, all of them
            // legal IEEE registrations. When the platform states the type,
            // the registry is consulted directly and those 48 become
            // reachable over Bluetooth.
            // A decoded Remote ID payload outranks a maker lookup: the row is
            // labelled a drone on Scan, the same label the WiFi side uses, so
            // one aircraft heard on both radios reads as one thing.
            match = if (remoteId.isNotEmpty()) {
                Signatures.droneRemoteId(RadioKind.BLUETOOTH)
            } else {
                Signatures.matchBluetooth(
                    record,
                    advertised,
                    address,
                    addressKind,
                )
            },
            // Shown on the detail page as Public / Random / Not reported. This
            // is the platform's answer only - the bit heuristic that stands in
            // for matching is never displayed, because a printed guess reads
            // exactly like a measurement.
            addressKind = addressKind,
            lastSeenElapsed = SystemClock.elapsedRealtime(),
            remoteId = remoteId,
        )
        main.post { onDevice(device) }
    }

    /**
     * What the platform says about this device's address type.
     *
     * `BluetoothDevice.getAddressType()` arrived in API 35. Below that - and
     * whenever the controller answers UNKNOWN, or the call is refused - this
     * returns UNKNOWN and the matcher falls back to the bit heuristic, which
     * errs toward silence rather than toward calling a stranger's phone a body
     * camera.
     *
     * ANONYMOUS is grouped with RANDOM: an anonymous advertisement carries no
     * vendor identity to look up at all.
     *
     * Wrapped in runCatching deliberately. This app does not hold
     * BLUETOOTH_CONNECT, and if the platform requires it for the address type
     * the call throws rather than returning - which must degrade to the
     * heuristic, not crash the scan.
     */
    @SuppressLint("MissingPermission")
    private fun bluetoothAddressKind(result: ScanResult): Signatures.BluetoothAddressKind {
        if (Build.VERSION.SDK_INT < 35) return Signatures.BluetoothAddressKind.UNKNOWN
        val type = runCatching { result.device?.addressType }.getOrNull()
            ?: return Signatures.BluetoothAddressKind.UNKNOWN
        return when (type) {
            BluetoothDevice.ADDRESS_TYPE_PUBLIC -> Signatures.BluetoothAddressKind.PUBLIC
            BluetoothDevice.ADDRESS_TYPE_RANDOM,
            BluetoothDevice.ADDRESS_TYPE_ANONYMOUS,
            -> Signatures.BluetoothAddressKind.RANDOM
            else -> Signatures.BluetoothAddressKind.UNKNOWN
        }
    }

    /**
     * Pulls ASTM Remote ID out of the advertisement's service data.
     *
     * Keyed on the 16-bit UUID ASTM International holds for Remote ID, widened
     * to the Bluetooth base form that [ScanRecord.getServiceData] uses. Returns
     * empty for every advertisement that is not a drone, which is almost all of
     * them, so the cost on the hot path is one map read.
     */
    private fun parseRemoteId(record: ScanRecord?): List<RemoteIdMessage> {
        val services = record?.serviceData ?: return emptyList()
        for ((parcelUuid, value) in services) {
            val uuid = parcelUuid.uuid.toString().lowercase(Locale.US)
            if (!uuid.endsWith("-0000-1000-8000-00805f9b34fb")) continue
            if (uuid.substring(4, 8) != DroneRemoteId.SERVICE_UUID_16) continue
            return DroneRemoteId.parseServiceData(value)
        }
        return emptyList()
    }
}

/**
 * Which advertisements a Bluetooth LE scan asks the platform for.
 *
 * - [LEGACY] is Android's default and what this app always used: Bluetooth
 *   4.x advertisements only. Every extended advertisement is dropped.
 * - [EXTENDED] is `setLegacy(false)` on the default 1M PHY: legacy AND
 *   extended advertisements.
 * - [EXTENDED_ALL_PHYS] adds `PHY_LE_ALL_SUPPORTED`, which is what reaches a
 *   Bluetooth 5 Long Range (Coded PHY) broadcast - the transport the Remote ID
 *   standard uses to send a drone's whole message pack in one frame.
 *
 * Legacy devices appear under every plan; the extended plans only add.
 */
enum class BleScanPlan { LEGACY, EXTENDED, EXTENDED_ALL_PHYS }

/**
 * Picks the scan plan from what the controller reports, pure so it is
 * testable without a radio.
 *
 * A controller without extended advertising goes straight to [BleScanPlan.LEGACY]
 * rather than trying and failing: a refused start still counts against the
 * platform's 5-starts-in-30-seconds budget. Once the platform has refused a
 * non-legacy scan ([extendedRefused]) the answer is LEGACY for good.
 */
internal fun chooseBleScanPlan(
    extendedAdvertisingSupported: Boolean,
    codedPhySupported: Boolean,
    extendedRefused: Boolean,
): BleScanPlan = when {
    extendedRefused -> BleScanPlan.LEGACY
    !extendedAdvertisingSupported -> BleScanPlan.LEGACY
    codedPhySupported -> BleScanPlan.EXTENDED_ALL_PHYS
    else -> BleScanPlan.EXTENDED
}
