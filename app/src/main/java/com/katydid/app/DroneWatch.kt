package com.katydid.app

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.katydid.app.design.Inter
import com.katydid.app.design.KatydidColors
import com.katydid.app.design.SpaceGrotesk
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Drones heard broadcasting Remote ID, accumulated across messages.
 *
 * Remote ID arrives as separate 25-byte messages, so a drone is described a
 * piece at a time: the Basic ID message names it, Location says where it is,
 * System says where its operator claims to be. This holds the partial picture
 * and fills it in as messages arrive.
 *
 * In-memory only, cleared with the rest of the scan state. Nothing about a
 * drone is ever written to disk or sent anywhere.
 */
class DroneWatchState {
    /**
     * Assigned by [rememberDroneWatch].
     *
     * On the state object, never in a module-level `var`: a top-level hook
     * outlives the composition that set it and two screens would fight over one
     * slot. This is the third feature in this batch to need the pattern, so it
     * is written the same way each time.
     */
    internal var sink: (DetectedDevice) -> Unit = {}

    /** Hands one sighting in. No-op unless it carried Remote ID. */
    fun offer(device: DetectedDevice) = sink(device)

    var drones by mutableStateOf<List<DroneSighting>>(emptyList())
        internal set

    /**
     * Whether this phone can do WiFi Aware (NAN) at all.
     *
     * Reported rather than assumed, because the WiFi half of Remote ID is
     * entirely device-dependent - see [wifiNote].
     */
    var wifiAwareSupported by mutableStateOf(false)
        internal set

    val count: Int get() = drones.size
}

/**
 * The honest statement about the WiFi transport.
 *
 * ASTM F3411 defines three transports: Bluetooth LE, WiFi Beacon, and WiFi NAN
 * (Aware). Katydid implements the Bluetooth one, which is the one that works on
 * an unmodified phone.
 *
 * The other two are not quietly missing - they are genuinely hard here:
 *
 * - **WiFi Beacon** carries Remote ID in a vendor-specific information element.
 *   Android only began exposing beacon IEs to apps in API 30
 *   (`ScanResult.getInformationElements()`), and even then the ~30-second scan
 *   throttle means a drone's position would be minutes stale - useless for
 *   something moving at 20 m/s.
 * - **WiFi NAN/Aware** needs the hardware feature, which many phones lack, and
 *   a subscribe session. On API 33+ it also needs NEARBY_WIFI_DEVICES, which
 *   this app already declares for the ordinary WiFi scan, so enabling it would
 *   add no new permission - but it would add a second always-on radio session,
 *   and it still only reaches drones that chose the NAN transport.
 */
fun wifiNote(supported: Boolean): String = if (supported) {
    "This phone reports WiFi Aware support, so the WiFi transport is reachable " +
        "in principle. Katydid does not use it yet: it listens on Bluetooth LE " +
        "only, which is the transport that works without a WiFi Aware session " +
        "and without the ~30s scan throttle that would make a moving drone's " +
        "position minutes stale."
} else {
    "This phone does not support WiFi Aware, so the WiFi NAN transport is not " +
        "available here at all. Katydid listens on Bluetooth LE only. A drone " +
        "broadcasting solely over WiFi will not appear."
}

/**
 * Folds one sighting into the record held for its radio address.
 *
 * Pure, so the transport bookkeeping is testable: which radios have carried
 * this drone, when WiFi last spoke, and when a WiFi Location message last
 * moved the position - the number the card shows as "position Ns old".
 */
internal fun foldSighting(existing: DroneSighting?, device: DetectedDevice, now: Long): DroneSighting {
    var sighting = existing ?: DroneSighting(key = device.key)
    for (message in device.remoteId) {
        sighting = sighting.with(message)
    }
    val wifi = device.kind == RadioKind.WIFI
    val carriedPosition = device.remoteId.any { it is RemoteIdMessage.Location }
    return sighting.copy(
        rssi = device.rssi,
        lastSeenElapsed = now,
        viaWifi = sighting.viaWifi || wifi,
        viaBluetooth = sighting.viaBluetooth || !wifi,
        wifiLastSeenElapsed = if (wifi) now else sighting.wifiLastSeenElapsed,
        // A Bluetooth Location message supersedes the WiFi age: the position
        // on screen is then the fresh one, and saying it is 30 s old would be
        // the opposite lie.
        wifiPositionElapsed = when {
            carriedPosition && wifi -> now
            carriedPosition -> null
            else -> sighting.wifiPositionElapsed
        },
        isTest = sighting.isTest || device.isTest,
    )
}

/**
 * One drone, one entry.
 *
 * Sightings are held per radio address, because that is the only thing the
 * scanners can key on - and a drone broadcasting on Bluetooth and WiFi has two
 * of them. When both carry the same ID (same type, same non-empty string) they
 * are the same aircraft and are shown once. Drones that have not yet sent a
 * Basic ID message, or sent an empty one, cannot be matched and stay separate.
 *
 * The most recently heard record is the base; every field it has not filled
 * in is taken from the others, so a WiFi record's position fills a Bluetooth
 * record that has only announced its ID so far. Radios are unioned; signal is
 * the strongest of the two. The WiFi position age follows whichever record
 * supplied the position shown. Pure, and ordered strongest-first like the
 * card has always been.
 */
internal fun mergeDronesById(sightings: Collection<DroneSighting>): List<DroneSighting> {
    val merged = ArrayList<DroneSighting>(sightings.size)
    val groups = LinkedHashMap<String, MutableList<DroneSighting>>()
    for (sighting in sightings) {
        val id = sighting.uasId?.takeIf { it.isNotEmpty() }
        if (id == null) {
            merged += sighting
        } else {
            groups.getOrPut("${sighting.idType}:$id") { ArrayList(2) } += sighting
        }
    }
    for (group in groups.values) {
        val base = group.maxByOrNull { it.lastSeenElapsed } ?: continue
        merged += group.filter { it !== base }.fold(base) { acc, other -> acc.absorb(other) }
    }
    return merged.sortedByDescending { it.rssi ?: Int.MIN_VALUE }
}

/** Fills this record's gaps from [other], which describes the same drone. */
private fun DroneSighting.absorb(other: DroneSighting): DroneSighting {
    val positionFromOther = latitude == null && other.latitude != null
    return copy(
        operatorId = operatorId ?: other.operatorId,
        selfDescription = selfDescription ?: other.selfDescription,
        uaType = uaType ?: other.uaType,
        latitude = latitude ?: other.latitude,
        longitude = longitude ?: other.longitude,
        altitudeGeoMeters = altitudeGeoMeters ?: other.altitudeGeoMeters,
        heightMeters = heightMeters ?: other.heightMeters,
        speedMetersPerSecond = speedMetersPerSecond ?: other.speedMetersPerSecond,
        trackDegrees = trackDegrees ?: other.trackDegrees,
        operatorLatitude = operatorLatitude ?: other.operatorLatitude,
        operatorLongitude = operatorLongitude ?: other.operatorLongitude,
        operatorLocationType = operatorLocationType ?: other.operatorLocationType,
        rssi = listOfNotNull(rssi, other.rssi).maxOrNull(),
        viaWifi = viaWifi || other.viaWifi,
        viaBluetooth = viaBluetooth || other.viaBluetooth,
        wifiLastSeenElapsed = listOfNotNull(wifiLastSeenElapsed, other.wifiLastSeenElapsed).maxOrNull(),
        wifiPositionElapsed = if (positionFromOther) other.wifiPositionElapsed else wifiPositionElapsed,
        isTest = isTest || other.isTest,
    )
}

/**
 * Collects Remote ID messages off the live sighting stream.
 *
 * No new scan and no new permission: Remote ID rides in the ordinary BLE
 * advertisements and WiFi beacons the existing scans already receive, so this
 * is pure parsing of bytes already in hand.
 */
@Composable
fun rememberDroneWatch(): DroneWatchState {
    val context = LocalContext.current
    val state = remember { DroneWatchState() }
    val byKey = remember { HashMap<String, DroneSighting>() }

    remember(context) {
        state.wifiAwareSupported = hasWifiAware(context)
        true
    }

    state.sink = offer@{ device ->
        if (device.remoteId.isEmpty()) return@offer
        val now = SystemClock.elapsedRealtime()
        byKey[device.key] = foldSighting(byKey[device.key], device, now)

        // Drop anything not heard for the same window the device lists use, so
        // a drone that has flown out of range stops being listed as present.
        val cutoff = now - Tuning.RADIO_FORGET_MS
        byKey.entries.removeAll { it.value.lastSeenElapsed < cutoff }

        // One drone heard on both radios is one row - see mergeDronesById.
        state.drones = mergeDronesById(byKey.values)
    }

    return state
}

private fun hasWifiAware(context: Context): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_WIFI_AWARE)

/**
 * The drone card.
 *
 * Always visible when the category is on, including - especially - when the
 * list is empty, because the empty state is where the most important sentence
 * in this feature lives.
 */
@Composable
fun DronePanel(
    state: DroneWatchState,
    /** The user's own position, for the distance line. Null when unknown. */
    userLatitude: Double?,
    userLongitude: Double?,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(15.dp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(KatydidColors.CardSurface)
            .border(1.dp, KatydidColors.CardBorder, shape)
            .padding(horizontal = 14.dp, vertical = 13.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(color = Tuning.LensDrone)
            Spacer(modifier = Modifier.width(7.dp))
            Text(
                text = if (state.count == 0) {
                    "Drones (Remote ID)"
                } else {
                    "${state.count} drone${if (state.count == 1) "" else "s"} broadcasting Remote ID"
                },
                color = KatydidColors.TextPrimary,
                fontFamily = SpaceGrotesk,
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.sp,
            )
        }

        Spacer(modifier = Modifier.height(6.dp))

        // THE sentence. Shown whether or not anything was found, because an
        // empty list is exactly where it would otherwise be misread.
        Text(
            text = DRONE_SILENCE_NOTE,
            color = KatydidColors.TextPrimary,
            fontFamily = Inter,
            fontWeight = FontWeight.Medium,
            fontSize = 10.5.sp,
            lineHeight = 14.5.sp,
        )

        if (state.count > 0) {
            Spacer(modifier = Modifier.height(5.dp))
            Text(
                text = DRONE_SELF_REPORT_NOTE,
                color = KatydidColors.TextFaint,
                fontFamily = Inter,
                fontSize = 10.sp,
                lineHeight = 14.sp,
            )
            Spacer(modifier = Modifier.height(9.dp))
            for (drone in state.drones) {
                DroneRow(drone, userLatitude, userLongitude)
                Spacer(modifier = Modifier.height(7.dp))
            }
        }

        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = wifiNote(state.wifiAwareSupported),
            color = KatydidColors.TextFaint,
            fontFamily = Inter,
            fontSize = 9.5.sp,
            lineHeight = 13.sp,
        )
    }
}

/** Small colour dot, matching how the map legend marks a category. */
@Composable
private fun Box(color: androidx.compose.ui.graphics.Color) {
    androidx.compose.foundation.layout.Box(
        modifier = Modifier
            .size(9.dp)
            .clip(CircleShape)
            .background(color),
    )
}

@Composable
private fun DroneRow(
    drone: DroneSighting,
    userLatitude: Double?,
    userLongitude: Double?,
) {
    val shape = RoundedCornerShape(11.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(KatydidColors.BackgroundBase)
            .border(1.dp, Tuning.LensDrone.copy(alpha = 0.45f), shape)
            .padding(horizontal = 10.dp, vertical = 9.dp),
    ) {
        Text(
            text = drone.uasId?.takeIf { it.isNotEmpty() } ?: "(no ID broadcast)",
            color = KatydidColors.TextPrimary,
            fontFamily = Inter,
            fontWeight = FontWeight.SemiBold,
            fontSize = 11.5.sp,
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = buildString {
                append(drone.uaType?.let { DroneRemoteId.uaTypeLabel(it) } ?: "type not reported")
                drone.idType?.let { append(" \u00b7 ${DroneRemoteId.idTypeLabel(it)}") }
                drone.rssi?.let { append(" \u00b7 $it dBm") }
            },
            color = KatydidColors.TextFaint,
            fontFamily = Inter,
            fontSize = 10.sp,
            lineHeight = 14.sp,
        )

        drone.operatorId?.takeIf { it.isNotEmpty() }?.let {
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = "Operator ID: $it",
                color = KatydidColors.TextFaint,
                fontFamily = Inter,
                fontSize = 10.sp,
            )
        }

        if (drone.hasDroneLocation) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Drone position: ${coords(drone.latitude, drone.longitude)}" +
                    (drone.heightMeters?.let { " \u00b7 ${it.roundToInt()} m above takeoff" } ?: "") +
                    distanceSuffix(drone.latitude, drone.longitude, userLatitude, userLongitude),
                color = KatydidColors.TextFaint,
                fontFamily = Inter,
                fontSize = 10.sp,
                lineHeight = 14.sp,
            )
        }

        if (drone.hasOperatorLocation) {
            Spacer(modifier = Modifier.height(5.dp))
            // Flagged hard. This is a position for a *person*, taken purely on
            // the drone's word, and presenting it as fact would be the single
            // most harmful thing this screen could do.
            Text(
                text = "Operator's SELF-REPORTED location",
                color = Tuning.LensDrone,
                fontFamily = Inter,
                fontWeight = FontWeight.SemiBold,
                fontSize = 10.sp,
            )
            Text(
                text = coords(drone.operatorLatitude, drone.operatorLongitude) +
                    (drone.operatorLocationType?.let {
                        " \u00b7 ${DroneRemoteId.operatorLocationTypeLabel(it)}"
                    } ?: "") +
                    distanceSuffix(
                        drone.operatorLatitude,
                        drone.operatorLongitude,
                        userLatitude,
                        userLongitude,
                    ),
                color = KatydidColors.TextFaint,
                fontFamily = Inter,
                fontSize = 10.sp,
                lineHeight = 14.sp,
            )
            Text(
                text = "Broadcast by the drone, not observed by this phone. " +
                    "Unverified and spoofable.",
                color = KatydidColors.TextFaint,
                fontFamily = Inter,
                fontSize = 9.5.sp,
                lineHeight = 13.sp,
            )
        }
    }
}

private fun coords(latitude: Double?, longitude: Double?): String =
    if (latitude == null || longitude == null) {
        "not reported"
    } else {
        String.format(Locale.US, "%.5f, %.5f", latitude, longitude)
    }

/** Distance from the user, computed entirely on-device. */
private fun distanceSuffix(
    latitude: Double?,
    longitude: Double?,
    userLatitude: Double?,
    userLongitude: Double?,
): String {
    if (latitude == null || longitude == null) return ""
    if (userLatitude == null || userLongitude == null) return ""
    val meters = metersBetween(userLatitude, userLongitude, latitude, longitude)
    return if (meters < 1000) {
        " \u00b7 ${meters.roundToInt()} m from you"
    } else {
        String.format(Locale.US, " \u00b7 %.1f km from you", meters / 1000.0)
    }
}
