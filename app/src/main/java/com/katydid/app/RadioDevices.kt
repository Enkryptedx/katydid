package com.katydid.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.core.content.ContextCompat

/**
 * Stage 5 — passive radio detection, shared model.
 *
 * ## What this does
 *
 * Listens to the advertisements that nearby devices broadcast publicly, of
 * their own accord, and matches them against a signature library. That is the
 * same information the system's own Bluetooth and WiFi screens show.
 *
 * ## What this never does
 *
 * No connecting. No pairing or bonding. No joining a network. No probing for
 * credentials. No monitor mode, no raw packet capture, no deauthentication,
 * no transmission of any kind beyond the standard OS scan request. The app
 * reads the public device list and nothing else.
 *
 * ## Retention
 *
 * Zero. Addresses, SSIDs, RSSI values and match results exist only in the
 * in-memory map held by [RadioDeviceStore], which is dropped when the screen
 * leaves composition and pruned continuously by [Tuning.RADIO_FORGET_MS].
 * Nothing here is written to a file, a database, SharedPreferences, or the
 * log. There is deliberately no logging call anywhere in the radio code.
 */

/** Which radio heard the device. */
enum class RadioKind { BLUETOOTH, WIFI }

/**
 * Coarse proximity, derived from signal strength.
 *
 * Three buckets on purpose: RSSI is not distance. It moves by tens of dB with
 * antenna orientation, a body in the way, a wall, or simply a different
 * transmit power, so converting it to metres would be inventing precision the
 * radio cannot supply.
 */
enum class Closeness(val label: String) {
    NEAR("Near"),
    MEDIUM("Medium"),
    FAR("Far"),
    ;

    companion object {
        fun fromRssi(rssi: Int): Closeness = when {
            rssi >= Tuning.RSSI_NEAR_DBM -> NEAR
            rssi >= Tuning.RSSI_MEDIUM_DBM -> MEDIUM
            else -> FAR
        }
    }
}

/**
 * A signature-library hit.
 *
 * [evidence] names *why* this matched, so the UI can show its working and the
 * user can judge it rather than trusting a label.
 */
data class SignatureMatch(
    val label: String,
    val evidence: String,
    /** True when the match is the kind of device this app exists to surface. */
    val surveillance: Boolean,
    /** Best-effort matches (rotating IDs, generic names) say so in the UI. */
    val bestEffort: Boolean = false,
)

/**
 * One device heard on one radio.
 *
 * [key] is the hardware address, held in memory purely to recognise the same
 * device across scan windows. It is never written anywhere and never shown in
 * full; the UI renders [shortId].
 */
data class DetectedDevice(
    val key: String,
    val kind: RadioKind,
    val shortId: String,
    val name: String?,
    val rssi: Int,
    /** WiFi only: 2.4/5/6 GHz channel, null for Bluetooth. */
    val channel: Int?,
    val match: SignatureMatch?,
    val lastSeenElapsed: Long,
) {
    val closeness: Closeness get() = Closeness.fromRssi(rssi)
}

/**
 * The in-memory device table.
 *
 * Not a cache and not a history: entries are overwritten on each sighting and
 * dropped once stale. This class is the *only* place scan data lives.
 */
class RadioDeviceStore {

    private val devices = LinkedHashMap<String, DetectedDevice>()

    /** Keys already buzzed for, so one device cannot buzz twice. */
    private val alerted = HashSet<String>()

    /**
     * Records a sighting.
     *
     * @return true when this is a newly seen surveillance match, which is the
     *   only thing that earns a haptic buzz.
     */
    fun record(device: DetectedDevice): Boolean {
        devices[device.key] = device
        val worthAlerting = device.match?.surveillance == true
        if (!worthAlerting) return false
        return alerted.add(device.key)
    }

    /** Drops anything not heard from inside the retention window. */
    fun prune(nowElapsed: Long = SystemClock.elapsedRealtime()) {
        val cutoff = nowElapsed - Tuning.RADIO_FORGET_MS
        val gone = devices.entries.filter { it.value.lastSeenElapsed < cutoff }.map { it.key }
        for (key in gone) {
            devices.remove(key)
            // Forgotten entirely: if it comes back it is a new detection and
            // may buzz again.
            alerted.remove(key)
        }
    }

    /**
     * Flagged devices first, then unknowns, each strongest-signal first, so
     * the thing worth looking at is never below the fold.
     */
    fun snapshot(kind: RadioKind): List<DetectedDevice> = devices.values
        .filter { it.kind == kind }
        .sortedWith(
            compareByDescending<DetectedDevice> { it.match?.surveillance == true }
                .thenByDescending { it.match != null }
                .thenByDescending { it.rssi },
        )

    fun clear() {
        devices.clear()
        alerted.clear()
    }
}

/**
 * Last two octets of a hardware address, e.g. `…:A3:7F`.
 *
 * Enough to tell two devices apart on screen without rendering a full,
 * trackable identifier. The full address is never displayed and never stored.
 */
fun shortenAddress(address: String): String {
    val parts = address.split(":")
    return if (parts.size >= 2) {
        "…:" + parts.takeLast(2).joinToString(":").uppercase()
    } else {
        "…"
    }
}

/** The runtime permissions this build needs for each radio, by API level. */
object RadioPermissions {

    /**
     * Android 12+ gates scanning behind BLUETOOTH_SCAN. Below that, the
     * install-time BLUETOOTH/BLUETOOTH_ADMIN pair plus the location grant the
     * app already holds is what allows a BLE scan.
     */
    val bluetooth: Array<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN)
        } else {
            emptyArray()
        }

    /**
     * Android 13+ has a dedicated NEARBY_WIFI_DEVICES permission; before that,
     * scan results are covered by the existing location grant.
     */
    val wifi: Array<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            arrayOf(Manifest.permission.NEARBY_WIFI_DEVICES)
        } else {
            emptyArray()
        }

    val all: Array<String> get() = (bluetooth + wifi).distinct().toTypedArray()

    fun granted(context: Context, permissions: Array<String>): Boolean =
        permissions.all {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }

    /**
     * On API 26-30 a BLE scan still needs the location grant, because the
     * platform treated nearby radios as a location signal before the
     * neverForLocation split existed.
     */
    fun bluetoothUsable(context: Context, locationGranted: Boolean): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            granted(context, bluetooth)
        } else {
            locationGranted
        }

    /**
     * WiFi scan results are readable with NEARBY_WIFI_DEVICES **or** the
     * location grant, on every API level this app supports.
     *
     * Getting this wrong is what made the WiFi section sit on "Permission
     * needed - tap to allow scanning" while the list below it was filling up:
     * the check demanded NEARBY_WIFI_DEVICES on API 33+, but the location
     * permission the app already held was satisfying the platform perfectly
     * well. Either grant is sufficient, so either grant counts.
     */
    fun wifiUsable(context: Context, locationGranted: Boolean): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            granted(context, wifi) || locationGranted
        } else {
            locationGranted
        }
}
