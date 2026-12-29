package com.katydid.app

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.util.Locale
import kotlin.random.Random

/**
 * A synthetic radio feed for soak tests on an emulator, which has no
 * Bluetooth and no WiFi scan results of its own.
 *
 * ## How it is switched on
 *
 * By a file, `filesDir/debug-feed.json`, which only `adb shell run-as` on a
 * debuggable build can create. No UI, no setting, no broadcast receiver, no
 * permission: a release build has no path to it, and on a phone the file does
 * not exist, so [load] returns null and nothing here runs.
 *
 * ## What it fakes
 *
 * Advertisements shaped like the real ones - [DetectedDevice] with the same
 * fields the scanners fill, including a share of Axon-prefixed addresses that
 * match as body cameras and a share carrying Remote ID - fed into the SAME
 * callback the Bluetooth scanner feeds, at a steady rate, from a bounded pool
 * of synthetic addresses that rotate so the store sees devices come and go
 * exactly as a street does. The addresses are made up; nothing is real.
 *
 * ```json
 * {"bluetoothPerSecond": 20, "wifiCount": 30, "uniqueDevices": 300, "remoteIdShare": 0.02, "axonShare": 0.01}
 * ```
 */
data class DebugFeed(
    val bluetoothPerSecond: Int,
    val wifiCount: Int,
    val uniqueDevices: Int,
    val remoteIdShare: Double,
    val axonShare: Double,
) {
    private val random = Random(42)
    private var tick = 0L

    /** One synthetic Bluetooth advertisement. */
    fun nextBluetooth(nowElapsed: Long): DetectedDevice {
        tick++
        // Rotate through the pool so a device is heard repeatedly for a while,
        // then replaced - the store's prune and alerted sets both get exercised.
        val slot = ((tick / 50) % uniqueDevices).toInt()
        val roll = (slot.toDouble() / uniqueDevices)
        val axon = roll < axonShare
        val remoteId = !axon && roll < axonShare + remoteIdShare
        val address = if (axon) {
            String.format(Locale.US, "00:25:DF:%02X:%02X:%02X", (slot shr 16) and 0xFF, (slot shr 8) and 0xFF, slot and 0xFF)
        } else {
            String.format(Locale.US, "FA:%02X:%02X:%02X:%02X:%02X", 0x10 + (slot shr 24) and 0xFF, (slot shr 16) and 0xFF, (slot shr 8) and 0xFF, slot and 0xFF, 0x01)
        }
        val messages = if (remoteId) {
            DroneRemoteId.parseServiceData(
                RemoteIdFrames.bluetoothServiceData(
                    RemoteIdFrames.pack(
                        listOf(
                            RemoteIdFrames.basicId(1, 2, "FAKE-DRONE-%04d".format(slot)),
                            RemoteIdFrames.location(2, 90, 5.0, 38.25 + slot * 1e-4, -85.76, 60.0, 40.0),
                        ),
                    ),
                ),
            )
        } else {
            emptyList()
        }
        val addressKind = if (axon) Signatures.BluetoothAddressKind.PUBLIC else Signatures.BluetoothAddressKind.RANDOM
        return DetectedDevice(
            key = "bt:$address",
            kind = RadioKind.BLUETOOTH,
            shortId = shortenAddress(address),
            name = null,
            rssi = -40 - random.nextInt(50),
            channel = null,
            match = if (messages.isNotEmpty()) {
                Signatures.droneRemoteId(RadioKind.BLUETOOTH)
            } else {
                Signatures.matchBluetooth(null, null, address, addressKind)
            },
            lastSeenElapsed = nowElapsed,
            remoteId = messages,
            addressKind = addressKind,
        )
    }

    /** One synthetic WiFi scan result list. */
    fun nextWifi(nowElapsed: Long): List<DetectedDevice> = (0 until wifiCount).map { i ->
        val bssid = String.format(Locale.US, "3C:%02X:%02X:%02X:%02X:%02X", 0x20, i shr 8, i and 0xFF, 0x00, 0x7F)
        DetectedDevice(
            key = "wifi:$bssid",
            kind = RadioKind.WIFI,
            shortId = shortenAddress(bssid),
            name = "FAKE-AP-$i",
            rssi = -50 - random.nextInt(40),
            channel = 1 + (i % 11),
            match = Signatures.matchWifi("FAKE-AP-$i", bssid),
            lastSeenElapsed = nowElapsed,
        )
    }

    companion object {
        const val FILE = "debug-feed.json"

        fun load(context: Context): DebugFeed? {
            val file = File(context.filesDir, FILE)
            if (!file.isFile) return null
            return runCatching {
                val json = JSONObject(file.readText())
                DebugFeed(
                    bluetoothPerSecond = json.optInt("bluetoothPerSecond", 20).coerceIn(1, 200),
                    wifiCount = json.optInt("wifiCount", 30).coerceIn(0, 500),
                    uniqueDevices = json.optInt("uniqueDevices", 300).coerceIn(1, 5_000),
                    remoteIdShare = json.optDouble("remoteIdShare", 0.02).coerceIn(0.0, 1.0),
                    axonShare = json.optDouble("axonShare", 0.01).coerceIn(0.0, 1.0),
                )
            }.getOrNull()
        }
    }
}
