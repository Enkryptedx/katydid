package com.katydid.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.WifiManager
import android.os.SystemClock
import androidx.core.content.ContextCompat

/**
 * Passive WiFi listener: the standard system scan, and nothing else.
 *
 * This reads exactly the list the phone's own WiFi screen shows -
 * [WifiManager.startScan] to ask the platform for a refresh, and
 * [WifiManager.getScanResults] to read the public beacons access points
 * broadcast continuously by design.
 *
 * ## What this is not
 *
 * No monitor mode. No raw packet capture. No deauthentication. No joining,
 * configuring or forgetting a network. No reading, guessing or probing of any
 * credential, and no connection attempt of any kind. Those would require root
 * and/or a radio mode this app never requests; the only WiFi calls in this
 * file are the two scan calls above, plus the status reads.
 *
 * ## What is read from each result
 *
 * SSID, BSSID, RSSI and frequency. Nothing else is read, and none of it is
 * written anywhere - see [RadioDeviceStore].
 *
 * ## Throttling
 *
 * `startScan` is rate-limited by the platform (4 calls per 2 minutes on API
 * 29+). A refused request is not an error state: the cached results are still
 * read, so a throttled scan shows slightly older data rather than an empty
 * list.
 */
class WifiRadioScanner(context: Context) {

    private val appContext = context.applicationContext

    private val manager: WifiManager? =
        appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager

    private var receiver: BroadcastReceiver? = null

    /** False on a device with no WiFi radio. */
    val isSupported: Boolean get() = manager != null

    /** False when WiFi is switched off; this app never switches it on. */
    val isEnabled: Boolean get() = manager?.isWifiEnabled == true

    /**
     * Starts listening for scan-complete broadcasts and reads whatever the
     * platform already has cached.
     *
     * @return false when the scan-complete receiver could not be registered,
     *   which is the only genuine "the platform refused us" signal WiFi has.
     *   Deliberately NOT derived from [requestScan]: that is throttled to 4
     *   calls per 2 minutes by design, so a refused request is routine and
     *   reporting it as a fault would put "the WiFi scan was refused" on
     *   screen almost permanently while the cached list filled in happily.
     */
    fun start(onDevice: (DetectedDevice) -> Unit): Boolean {
        if (receiver == null) {
            val created = object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    readResults(onDevice)
                }
            }
            val filter = IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION)
            // Not exported: this receiver is for the platform's own broadcast
            // and must not be reachable by other apps.
            runCatching {
                ContextCompat.registerReceiver(
                    appContext,
                    created,
                    filter,
                    ContextCompat.RECEIVER_NOT_EXPORTED,
                )
            }.onSuccess { receiver = created }
        }
        // Read the cached list straight away, so a throttled startScan still
        // shows something rather than an empty screen.
        readResults(onDevice)
        return receiver != null
    }

    /**
     * Asks the platform for a fresh scan.
     *
     * @return false when refused (throttled, radio off, or permission
     *   missing). Not fatal: cached results are still served.
     */
    @Suppress("DEPRECATION")
    fun requestScan(): Boolean {
        val wifi = manager ?: return false
        if (!wifi.isWifiEnabled) return false
        // Deprecated since API 28 with no replacement for a foreground app
        // that wants a refresh on demand; the platform still honours it,
        // subject to its own throttle.
        return runCatching { wifi.startScan() }.getOrDefault(false)
    }

    /** Reads the public access-point list. Never connects to any of it. */
    fun readResults(onDevice: (DetectedDevice) -> Unit) {
        val wifi = manager ?: return
        val results = runCatching { wifi.scanResults }.getOrNull() ?: return
        val now = SystemClock.elapsedRealtime()

        for (result in results) {
            val bssid = result.BSSID ?: continue
            @Suppress("DEPRECATION")
            val rawSsid = result.SSID
            val ssid = rawSsid?.trim()?.takeIf { it.isNotEmpty() && it != "<unknown ssid>" }

            onDevice(
                DetectedDevice(
                    key = "wifi:$bssid",
                    kind = RadioKind.WIFI,
                    shortId = shortenAddress(bssid),
                    // A hidden network beacons without its name; say so rather
                    // than rendering a blank row.
                    name = ssid ?: "(hidden network)",
                    rssi = result.level,
                    channel = Signatures.channelForFrequency(result.frequency),
                    match = Signatures.matchWifi(ssid, bssid),
                    lastSeenElapsed = now,
                ),
            )
        }
    }

    fun stop() {
        val current = receiver ?: return
        receiver = null
        runCatching { appContext.unregisterReceiver(current) }
    }
}
