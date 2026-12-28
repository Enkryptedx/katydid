package com.katydid.app

import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanRecord
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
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
 */
class BluetoothRadioScanner(private val context: Context) {

    private val manager: BluetoothManager? =
        context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager

    private val main = Handler(Looper.getMainLooper())

    private var callback: ScanCallback? = null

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
        val scanner = manager?.adapter?.takeIf { it.isEnabled }?.bluetoothLeScanner ?: return false

        val settings = ScanSettings.Builder()
            // Foreground, user-initiated, short window: latency matters more
            // than the small power saving of a balanced scan.
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
            .build()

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
                stop()
            }
        }

        // No filters: a filtered scan would only return devices we already
        // know to look for, and the whole point is to also list the unknowns.
        val started = runCatching {
            scanner.startScan(null, settings, created)
        }.isSuccess
        if (!started) return false

        callback = created
        return true
    }

    fun stop() {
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
            match = Signatures.matchBluetooth(record, advertised, address),
            lastSeenElapsed = SystemClock.elapsedRealtime(),
            // ASTM F3411 Remote ID, when the advertisement carries it. Decoded
            // here because the ScanRecord does not survive into the device list.
            remoteId = parseRemoteId(record),
        )
        main.post { onDevice(device) }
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
