package com.katydid.app

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.katydid.app.design.Inter
import com.katydid.app.design.KatydidColors
import com.katydid.app.design.SpaceGrotesk
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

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

    /**
     * Whether the platform exposes beacon information elements to apps at all
     * (`ScanResult.getInformationElements()`, API 30). Below that the WiFi
     * Beacon transport is unreachable and the card says so.
     */
    var wifiBeaconReadable by mutableStateOf(false)
        internal set

    /**
     * Fires a synthetic WiFi Remote ID beacon element through the REAL parser.
     *
     * Takes the user's position so the test aircraft can be placed a short
     * walk away rather than at some fixed coordinate on another continent;
     * with no fix it sends no Location message and the row says so.
     * Assigned by [rememberDroneWatch]. Defaults to a no-op so the state
     * object is safe to construct in isolation.
     */
    internal var fireTestDrone: (userLatitude: Double?, userLongitude: Double?) -> Unit = { _, _ -> }

    val count: Int get() = drones.size
}

/**
 * The honest statement about the WiFi transport, under the drone card.
 *
 * ASTM F3411 defines three transports: Bluetooth LE, WiFi Beacon, and WiFi NAN
 * (Aware). Katydid listens on Bluetooth LE (legacy and Bluetooth 5 extended)
 * and, on API 30+, reads the Remote ID element out of WiFi beacons.
 *
 * What the note has to carry, every time:
 *
 * - WiFi scans complete about every [Tuning.WIFI_SCAN_INTERVAL_MS] (35 s), so a
 *   position that arrived over WiFi can be that old. Each row says how old.
 * - **WiFi NAN/Aware** is not listened on. It needs the hardware feature,
 *   which many phones lack, plus a subscribe session; a drone using only
 *   that transport is missed.
 * - A drone that does not broadcast at all is missed. Always.
 * - Everything a drone sends is its own claim.
 *
 * Never the words "no drones" - see [DRONE_FORBIDDEN_PHRASE].
 */
fun wifiNote(wifiAwareSupported: Boolean, wifiBeaconReadable: Boolean): String {
    val wifiSeconds = (Tuning.WIFI_SCAN_INTERVAL_MS / 1000L).toInt()
    val listening = if (wifiBeaconReadable) {
        "Katydid listens for Remote ID in Bluetooth LE advertisements, including " +
            "Bluetooth 5 Long Range, and in WiFi beacons. WiFi scans complete about " +
            "every $wifiSeconds seconds, so a position that arrived over WiFi can be " +
            "that old \u2014 each row says how old."
    } else {
        "Katydid listens for Remote ID in Bluetooth LE advertisements, including " +
            "Bluetooth 5 Long Range. This Android version does not let apps read " +
            "WiFi beacon contents, so a drone broadcasting only over WiFi is missed here."
    }
    val aware = if (wifiAwareSupported) {
        "Drones using only WiFi Aware are still missed \u2014 this phone supports it, " +
            "but Katydid does not listen on it yet."
    } else {
        "Drones using only WiFi Aware are still missed \u2014 this phone cannot " +
            "receive it at all."
    }
    return "$listening $aware Drones that do not broadcast are missed too. " +
        "Everything a drone sends is its own claim."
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
 * The drones currently held, keyed by radio address.
 *
 * Pure so its lifetime rules are testable: a drone not heard for
 * [forgetMs] is dropped by [prune], which runs on a timer rather than only
 * when another Remote ID message happens to arrive - otherwise the last drone
 * heard, or the test drone, stayed on the card for ever. [clear] empties it
 * when the app leaves the foreground, as the other device lists do.
 */
internal class DroneRegistry(private val forgetMs: Long = Tuning.RADIO_FORGET_MS) {
    private val byKey = HashMap<String, DroneSighting>()

    /** Folds one sighting in. Returns the merged list for the card. */
    fun offer(device: DetectedDevice, now: Long): List<DroneSighting> {
        byKey[device.key] = foldSighting(byKey[device.key], device, now)
        return prune(now)
    }

    /** Drops every test entry, then folds the new one in. */
    fun replaceTest(device: DetectedDevice, now: Long): List<DroneSighting> {
        byKey.entries.removeAll { it.value.isTest }
        return offer(device, now)
    }

    /** Drops anything not heard within [forgetMs]; returns the merged list. */
    fun prune(now: Long): List<DroneSighting> {
        val cutoff = now - forgetMs
        byKey.entries.removeAll { it.value.lastSeenElapsed < cutoff }
        return mergeDronesById(byKey.values)
    }

    fun clear() = byKey.clear()

    val size: Int get() = byKey.size
}

/**
 * Collects Remote ID messages off the live sighting stream.
 *
 * No new scan and no new permission: Remote ID rides in the ordinary BLE
 * advertisements and WiFi beacons the existing scans already receive, so this
 * is pure parsing of bytes already in hand.
 *
 * Lifetime follows the other device lists: entries age out on a timer after
 * [Tuning.RADIO_FORGET_MS], and the whole list is dropped the moment the app
 * leaves the foreground, so nothing about a drone is held while the app is
 * away.
 */
@Composable
fun rememberDroneWatch(): DroneWatchState {
    val context = LocalContext.current
    val state = remember { DroneWatchState() }
    val registry = remember { DroneRegistry() }

    remember(context) {
        state.wifiAwareSupported = hasWifiAware(context)
        state.wifiBeaconReadable = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
        true
    }

    // Whole-app foreground state, seeded rather than assumed because ON_START
    // has already fired by the time this composes. Same pattern as the scan.
    val processOwner = ProcessLifecycleOwner.get()
    var foreground by remember {
        mutableStateOf(processOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
    }
    DisposableEffect(processOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> foreground = true
                Lifecycle.Event.ON_STOP -> foreground = false
                else -> Unit
            }
        }
        processOwner.lifecycle.addObserver(observer)
        onDispose { processOwner.lifecycle.removeObserver(observer) }
    }

    // Leaving the foreground drops every drone, like the other lists. While
    // in the foreground, prune on the same human-paced tick the lists use, so
    // a drone that flew away leaves the card on time whether or not another
    // one is still talking.
    LaunchedEffect(foreground) {
        if (!foreground) {
            registry.clear()
            state.drones = emptyList()
            return@LaunchedEffect
        }
        while (true) {
            state.drones = registry.prune(SystemClock.elapsedRealtime())
            delay(Tuning.UI_REFRESH_MS)
        }
    }

    // The Test drone button's entry point.
    //
    // Deliberately NOT a shortcut. It builds the bytes a drone's WiFi beacon
    // would carry - OUI, type, counter, a real message pack - and hands them
    // to DroneRemoteId.parseWifiVendorElement, the same function the WiFi
    // scanner calls on a live beacon. A button that constructed a DroneSighting
    // directly would prove only that the card can draw one.
    //
    // It does NOT travel the sighting tap: the Following engine is never
    // offered it (and would refuse an isTest device anyway), and it is never
    // recorded in RadioDeviceStore, so it appears on the drone card and
    // nowhere else. A new test replaces the last, like Test alert.
    state.fireTestDrone = { userLatitude, userLongitude ->
        val now = SystemClock.elapsedRealtime()
        val probe = testDroneDevice(userLatitude, userLongitude, now)
        if (probe.remoteId.isNotEmpty()) {
            state.drones = registry.replaceTest(probe, now)
        }
    }

    // One drone heard on both radios is one row - see mergeDronesById. The
    // prune here is incidental; the timer above is what guarantees it.
    state.sink = offer@{ device ->
        if (device.remoteId.isEmpty()) return@offer
        state.drones = registry.offer(device, SystemClock.elapsedRealtime())
    }

    return state
}

private fun hasWifiAware(context: Context): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_WIFI_AWARE)

/**
 * The card's headline. A test drone is counted but named as a test, so the
 * app never claims a real aircraft it has not heard - the lesson Test alert
 * taught when four taps read as four police cameras.
 */
fun droneCardTitle(count: Int, testCount: Int): String = when {
    count == 0 -> "Drones (Remote ID)"
    testCount == count && count == 1 -> "1 test drone \u00b7 no live Remote ID heard"
    testCount > 0 -> "$count broadcasting Remote ID \u00b7 $testCount of these is the test drone"
    count == 1 -> "1 drone broadcasting Remote ID"
    else -> "$count drones broadcasting Remote ID"
}

/** The serial the Test drone announces. Starts with TEST so it cannot be misread. */
const val TEST_DRONE_SERIAL = "TEST-KATYDID-0001"

/**
 * The WiFi beacon element body the Test drone button feeds the parser.
 *
 * Pure, so a test can prove the fixture decodes as a complete drone. The
 * aircraft is placed ~120 m north-east of the user at 40 m height, with its
 * operator ~60 m away - both plainly labelled as the drone's own claim on
 * the card like any other. Without a user fix the pack carries no Location or
 * System message and the row reads "position not reported".
 */
internal fun testDroneElement(userLatitude: Double?, userLongitude: Double?): ByteArray {
    val messages = ArrayList<ByteArray>(4)
    messages += RemoteIdFrames.basicId(idType = 1, uaType = 2, uasId = TEST_DRONE_SERIAL)
    messages += RemoteIdFrames.selfId("Katydid test drone")
    if (userLatitude != null && userLongitude != null) {
        // ~0.0008 deg lat ~= 89 m; ~0.001 deg lon ~= 80 m at mid-latitudes.
        messages += RemoteIdFrames.location(
            status = 2,
            trackDegrees = 45,
            speedMetersPerSecond = 3.0,
            latitude = userLatitude + 0.0008,
            longitude = userLongitude + 0.001,
            altitudeGeoMeters = 40.0,
            heightMeters = 40.0,
        )
        messages += RemoteIdFrames.system(
            operatorLocationType = 0,
            operatorLatitude = userLatitude + 0.0004,
            operatorLongitude = userLongitude + 0.0005,
            operatorAltitudeGeoMeters = 0.0,
        )
    }
    return RemoteIdFrames.wifiVendorElement(RemoteIdFrames.pack(messages), counter = 1)
}

/**
 * The synthetic WiFi sighting the Test drone button offers the card, built by
 * running [testDroneElement] through the REAL [DroneRemoteId.parseWifiVendorElement].
 *
 * Unique key per tap, like Test alert; `isTest` so the row is labelled and
 * so [FollowMeEngine] would refuse it even if it were ever offered.
 */
internal fun testDroneDevice(userLatitude: Double?, userLongitude: Double?, now: Long): DetectedDevice =
    DetectedDevice(
        key = "wifi:test:$now",
        kind = RadioKind.WIFI,
        shortId = "TEST",
        name = "KATYDID-TEST",
        rssi = -58,
        channel = 6,
        match = Signatures.droneRemoteId(RadioKind.WIFI),
        lastSeenElapsed = now,
        remoteId = DroneRemoteId.parseWifiVendorElement(testDroneElement(userLatitude, userLongitude)),
        isTest = true,
    )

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

    // A once-a-second clock for the "WiFi position - N s old" line. Only the
    // age text reads it, so the tick cannot reorder rows; and it only runs
    // while something has a WiFi position to age.
    var nowElapsed by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    val anyWifiPosition = state.drones.any { it.wifiPositionElapsed != null }
    LaunchedEffect(anyWifiPosition) {
        if (!anyWifiPosition) return@LaunchedEffect
        while (true) {
            nowElapsed = SystemClock.elapsedRealtime()
            delay(1_000L)
        }
    }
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
                text = droneCardTitle(state.count, state.drones.count { it.isTest }),
                color = KatydidColors.TextPrimary,
                fontFamily = SpaceGrotesk,
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.sp,
                modifier = Modifier.weight(1f),
            )
            // Same shape as "Test alert" on the Map: a text button that pushes
            // a realistic frame through the real decoder, labelled as a test.
            Text(
                text = "Test drone",
                color = Tuning.LensDrone,
                fontFamily = Inter,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable { state.fireTestDrone(userLatitude, userLongitude) }
                    .semantics {
                        contentDescription =
                            "Send a test drone beacon through the real Remote ID parser"
                    }
                    .padding(horizontal = 8.dp, vertical = 4.dp),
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
                DroneRow(drone, userLatitude, userLongitude, nowElapsed)
                Spacer(modifier = Modifier.height(7.dp))
            }
        }

        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = wifiNote(state.wifiAwareSupported, state.wifiBeaconReadable),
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
    nowElapsed: Long,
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
            text = TestDevicePolicy.label(
                drone.uasId?.takeIf { it.isNotEmpty() } ?: "(ID not broadcast)",
                drone.isTest,
            ),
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
                append(" \u00b7 ")
                append(droneTransportLabel(drone.viaBluetooth, drone.viaWifi))
            },
            color = KatydidColors.TextFaint,
            fontFamily = Inter,
            fontSize = 10.sp,
            lineHeight = 14.sp,
        )

        // The WiFi age line, only when the position on screen came over WiFi.
        drone.wifiPositionElapsed?.let { readAt ->
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = wifiPositionAgeLabel(nowElapsed - readAt),
                color = Tuning.LensDrone,
                fontFamily = Inter,
                fontWeight = FontWeight.Medium,
                fontSize = 10.sp,
            )
        }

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
