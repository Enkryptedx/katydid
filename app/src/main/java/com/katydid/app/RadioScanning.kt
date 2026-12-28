package com.katydid.app

import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
import kotlinx.coroutines.delay

/**
 * Observable state for the Nearby devices view.
 *
 * Holds only what is on screen. The authoritative device table is the
 * in-memory [RadioDeviceStore] behind it, and neither survives the screen.
 */
@Stable
class RadioScanState {
    var bluetooth by mutableStateOf<List<DetectedDevice>>(emptyList())
        internal set

    var bluetoothState by mutableStateOf(RadioAvailability.READY)
        internal set

    var wifi by mutableStateOf<List<DetectedDevice>>(emptyList())
        internal set

    var wifiState by mutableStateOf(RadioAvailability.READY)
        internal set

    /** Signature matches from both radios, strongest-at-discovery first. */
    var flagged by mutableStateOf<List<DetectedDevice>>(emptyList())
        internal set

    /**
     * True only inside a scan window.
     *
     * NOT a UI signal. This follows the 8 s on / 7 s off duty cycle, so any
     * screen that renders it directly reports a healthy scan as stopped for
     * seven seconds in every fifteen - which is exactly what put "paused" on
     * the Map. Use [listening]. This stays because the Locate loop needs to
     * know whether the platform dropped the scan underneath it.
     */
    var scanning by mutableStateOf(false)
        internal set

    /**
     * Whether the app is actually listening, and if not, why - the ONE signal
     * every screen reads.
     *
     * Derived from the radios, not from the duty cycle, and computed once here
     * rather than per screen. Two screens resolving it separately is how the
     * Map and Scan came to disagree: Scan was moved onto [ListeningStatus]
     * while the Map was left on [scanning] and went on saying "paused" at a
     * moment Scan called itself "listening". One value cannot disagree with
     * itself.
     */
    var listening by mutableStateOf(
        resolveListening(RadioAvailability.READY, RadioAvailability.READY),
    )
        internal set

    /**
     * The live smoothed reading for the device the user is trying to find, or
     * null when Locate is closed or nothing has been heard yet.
     *
     * Published on its own fast tick ([Tuning.LOCATE_REFRESH_MS]) rather than
     * with the lists: it is one number for one device, so refreshing it five
     * times a second cannot shuffle a row under a reading finger the way
     * re-publishing the lists at that rate would.
     */
    var locateReading by mutableStateOf<LocateReading?>(null)
        internal set

    /**
     * Fires a synthetic body-camera advertisement through the REAL path.
     *
     * Not a shortcut: it builds a DetectedDevice from Axon's actual 00:25:DF
     * prefix, runs it through [Signatures.matchBluetooth], and hands the
     * result to [RadioDeviceStore.record] exactly as a live advertisement
     * would be. A test that bypassed the matcher or the store would prove
     * nothing about the path a police car takes.
     *
     * Assigned by [rememberRadioScan], which is where the store and the alert
     * callback are in scope. Defaults to a no-op so the state object is safe
     * to construct in isolation.
     */
    internal var fireTestAlert: () -> Unit = {}
}

/**
 * Runs the radio duty cycle for as long as the app is in the foreground, on
 * any tab, and stops the moment it leaves.
 *
 * Foreground only, by construction:
 *
 * - start/stop is tied to [ProcessLifecycleOwner]'s `ON_START`/`ON_STOP`, so
 *   the radios follow the *app*, not one screen's composition. Scanning
 *   therefore continues while the user is on the map, which is what lets a
 *   new-detection buzz reach them there;
 * - `ON_STOP` fires when the last activity stops - i.e. the app is no longer
 *   visible - which cancels the loops and stops both scanners;
 * - the process lifecycle rather than the activity's own deliberately: an
 *   activity `ON_STOP`/`ON_START` pair also fires on rotation, which would
 *   needlessly tear the scan down and re-arm every haptic;
 * - there is no service, no `WorkManager` job and no wake lock anywhere in
 *   this app, so there is no path by which a scan could run while the app is
 *   away.
 *
 * Scanning is windowed rather than continuous: a window, then a rest, then the
 * stale entries are dropped.
 *
 * ## Locate mode
 *
 * When [locateKey] is non-null the user is on the Locate screen hunting for
 * one specific device, and the duty cycle changes: Bluetooth runs one
 * *continuous* scan instead of 8s-on/7s-off, because a meter fed by a radio
 * that is asleep half the time is a meter that lies for seven seconds at a
 * stretch. Nothing else changes — still listen-only, still no new permission,
 * still nothing written anywhere.
 *
 * ## Stage A: the sighting tap
 *
 * [onSighting] is handed every sighting as it arrives, and is the *only* route
 * by which anything in this app reaches persistent storage. It is wired to
 * [FollowMeEngine], which drops everything except stable-ID trackers, and only
 * then when the user has opted in - so with the feature off, which is the
 * default, this callback is a type check that returns immediately.
 *
 * The scanning above is unchanged by its presence: same windows, same radios,
 * same permissions, same in-memory store. A sighting is still recorded into
 * [RadioDeviceStore] and still forgotten after [Tuning.RADIO_FORGET_MS]; the
 * tap observes the stream, it does not extend anything's retention.
 */
@Composable
fun rememberRadioScan(
    locationGranted: Boolean,
    permissionTick: Int,
    locateKey: String?,
    /**
     * Fired when a newly seen match is allowed to alert.
     *
     * Carries the DEVICE now, not just the fact that something happened. The
     * buzz was the entire output before: a police car sat beside the owner at
     * a light with the Map open and nothing showed, because the Map had no way
     * to learn what had been found, how strong it was, or when.
     */
    onSurveillanceDetected: (DetectedDevice) -> Unit,
    onSighting: (DetectedDevice) -> Unit,
    /**
     * Suspends the live scan while something else needs the radio.
     *
     * Set while a Deep scan's Bluetooth Classic inquiry is running. A Classic
     * inquiry and an LE scan share one radio, and running both degrades each -
     * so the deliberate one-shot inquiry gets the radio to itself rather than
     * quietly returning worse results for both. The scan resumes when this
     * goes false; nothing is torn down and the in-memory table survives, so
     * pausing is not the same as backgrounding.
     */
    paused: Boolean = false,
): RadioScanState {
    val context = LocalContext.current
    val state = remember { RadioScanState() }
    val store = remember { RadioDeviceStore() }
    val bluetooth = remember { BluetoothRadioScanner(context.applicationContext) }
    val wifi = remember { WifiRadioScanner(context.applicationContext) }
    val currentAlert by rememberUpdatedState(onSurveillanceDetected)
    val currentSighting by rememberUpdatedState(onSighting)

    // The Test alert button's entry point.
    //
    // Deliberately NOT a shortcut. It builds a device from Axon's real
    // 00:25:DF prefix, runs it through the real Signatures.matchBluetooth,
    // and hands the result to the real RadioDeviceStore.record - so the test
    // exercises the same matcher, the same alert gate, the same buzz and the
    // same Map banner a police car would. A button that faked the banner
    // directly would prove only that the banner can be drawn.
    //
    // The key is unique per tap. That is what makes it work EVERY time
    // despite the one-buzz-per-device rule, and it is also what stops it
    // consuming a real device's alert: it can never collide with the key a
    // genuine 00:25:DF device would use.
    //
    // currentSighting is deliberately not called, so the sighting never
    // reaches the Following engine at all.
    state.fireTestAlert = {
        val address = "00:25:DF:00:00:01"
        val probe = DetectedDevice(
            key = "bt:test:${SystemClock.elapsedRealtimeNanos()}",
            kind = RadioKind.BLUETOOTH,
            shortId = "TEST",
            name = null,
            rssi = -55,
            channel = null,
            match = Signatures.matchBluetooth(
                record = null,
                advertisedName = null,
                address = address,
                addressKind = Signatures.BluetoothAddressKind.PUBLIC,
            ),
            lastSeenElapsed = SystemClock.elapsedRealtime(),
            isTest = true,
        )
        if (store.record(probe)) currentAlert(probe)
    }

    // Fed by every advertisement as it arrives, not by the throttled lists:
    // the averages want every sample the radio can give them. Holds two
    // doubles and a counter for one device, and is wiped on retarget.
    val smoother = remember { ProximitySmoother() }

    // Whether we are in Locate mode at all. Used as an effect key so the scan
    // loops re-arm with the right duty cycle on entering and leaving.
    val locating = locateKey != null

    // Whole-app foreground state. Seeded from the current state rather than
    // assumed, because ON_START has already fired by the time this composes.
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

    // Re-evaluated on every grant change so the UI stops asking once allowed.
    // Results already in hand outrank the permission prediction: if a radio is
    // demonstrably producing devices, the section must not still be showing a
    // "Permission needed" button above the list it is filling.
    state.bluetoothState = resolveBluetoothAvailability(
        context = context,
        scanner = bluetooth,
        locationGranted = locationGranted,
        hasResults = state.bluetooth.isNotEmpty(),
        permissionTick = permissionTick,
    )
    state.wifiState = resolveWifiAvailability(
        context = context,
        scanner = wifi,
        locationGranted = locationGranted,
        hasResults = state.wifi.isNotEmpty(),
        permissionTick = permissionTick,
    )

    // ONE listening signal for the whole app, derived from the radios.
    state.listening = resolveListening(
        bluetooth = state.bluetoothState,
        wifi = state.wifiState,
    )

    val running = foreground && !paused

    // Going to the background drops the whole in-memory table, so nothing is
    // held while the app is away. Coming back is a fresh look at the area, and
    // a device still present counts as newly detected again.
    LaunchedEffect(foreground) {
        if (!foreground) {
            store.clear()
            state.bluetooth = emptyList()
            state.wifi = emptyList()
            state.flagged = emptyList()
            state.locateReading = null
            smoother.retarget(null)
        }
    }

    LaunchedEffect(running, state.bluetoothState, locating) {
        if (!running || state.bluetoothState != RadioAvailability.READY) {
            bluetooth.stop()
            state.scanning = false
            return@LaunchedEffect
        }

        // Sightings are recorded as they arrive but NOT published here: a BLE
        // callback can fire many times a second, and writing the list into
        // Compose state each time re-rendered it continuously, which is what
        // moved rows under the user's finger. Publishing happens on the
        // throttled tick below. The haptic still fires immediately, because an
        // alert that waits is not an alert.
        val onDevice: (DetectedDevice) -> Unit = { device ->
            smoother.offer(device, SystemClock.elapsedRealtime())
            currentSighting(device)
            // record() returns true only for a newly seen signature match.
            if (store.record(device)) currentAlert(device)
        }

        try {
            if (locating) {
                // One continuous scan. Re-armed only if the platform dropped it
                // (a refusal calls onScanFailed, which clears the callback), so
                // a healthy scan is never stopped and restarted - which both
                // keeps every advertisement flowing to the meter and stays
                // clear of the 5-starts-per-30-seconds limit that repeated
                // restarts would trip.
                while (true) {
                    if (!bluetooth.isScanning) state.scanning = bluetooth.start(onDevice)
                    delay(Tuning.LOCATE_REARM_MS)
                }
            }
            while (true) {
                state.scanning = bluetooth.start(onDevice)
                delay(Tuning.RADIO_SCAN_WINDOW_MS)
                bluetooth.stop()
                state.scanning = false
                delay(Tuning.RADIO_SCAN_REST_MS)
            }
        } finally {
            // Cancellation lands here: leaving the tab or backgrounding the app
            // must never leave a scan running.
            bluetooth.stop()
            state.scanning = false
        }
    }

    // WiFi is paced separately from Bluetooth rather than sharing its window,
    // because the platform throttles startScan() hard (4 per 2 minutes on API
    // 29+) and asking faster simply gets refused.
    LaunchedEffect(running, state.wifiState, locating) {
        if (!running || state.wifiState != RadioAvailability.READY) {
            wifi.stop()
            return@LaunchedEffect
        }

        // Record only; the throttled tick publishes. See the Bluetooth note.
        //
        // The sighting tap is offered WiFi results too, even though no WiFi
        // signature currently carries a TrackerType and the engine will
        // therefore drop every one of them. Filtering here instead would put a
        // second, silent policy about what counts as a followable tracker in
        // the scan loop, where nobody auditing the feature would think to look
        // for it. One rule, declared in the signature library.
        val onDevice: (DetectedDevice) -> Unit = { device ->
            smoother.offer(device, SystemClock.elapsedRealtime())
            currentSighting(device)
            if (store.record(device)) currentAlert(device)
        }

        // Locating asks at the platform's floor (4 scans per 2 minutes on API
        // 29+). That is genuinely as fast as an app may go; there is no
        // faster path and the Locate screen says so on a WiFi target rather
        // than letting a meter that steps every half-minute look broken.
        //
        // Note the receiver registered by start() also fires for scans *other*
        // apps and the system trigger, so in practice a WiFi reading often
        // refreshes sooner than our own requests alone would manage.
        val interval = if (locating) {
            Tuning.LOCATE_WIFI_SCAN_INTERVAL_MS
        } else {
            Tuning.WIFI_SCAN_INTERVAL_MS
        }

        try {
            // Registers the scan-complete receiver and reads the cached list
            // immediately, so a throttled refresh still shows something.
            wifi.start(onDevice)
            while (true) {
                wifi.requestScan()
                delay(interval)
            }
        } finally {
            wifi.stop()
        }
    }

    /**
     * The Locate publisher: one device, five times a second.
     *
     * Separate from the list tick on purpose. The lists are throttled to keep
     * rows still under a reading finger; this publishes a single smoothed
     * number with nothing underneath it to disturb, and a hot/cold meter is
     * useless if it only answers every 1.5 seconds.
     *
     * Retargeting here rather than at the call site means the averages are
     * wiped exactly when the screen changes device, so one device's history
     * can never bleed into another's reading.
     */
    LaunchedEffect(running, locateKey) {
        smoother.retarget(if (running) locateKey else null)
        if (!running || locateKey == null) {
            state.locateReading = null
            return@LaunchedEffect
        }
        try {
            while (true) {
                state.locateReading = smoother.read(SystemClock.elapsedRealtime())
                delay(Tuning.LOCATE_REFRESH_MS)
            }
        } finally {
            // Leaving Locate drops the averages along with the reading.
            state.locateReading = null
            smoother.retarget(null)
        }
    }

    /**
     * The single publisher: prunes, then hands the UI a fresh ordered snapshot
     * at a human pace.
     *
     * One tick drives the Bluetooth list, the WiFi list and the flagged list
     * together, so the "Nearby - N flagged" tab count moves on exactly the same
     * schedule as the rows it counts and cannot bounce independently of them.
     */
    LaunchedEffect(running) {
        if (!running) return@LaunchedEffect
        while (true) {
            store.prune()
            state.bluetooth = store.snapshot(RadioKind.BLUETOOTH)
            state.wifi = store.snapshot(RadioKind.WIFI)
            state.flagged = store.flagged()
            delay(Tuning.UI_REFRESH_MS)
        }
    }

    // Leaving the screen entirely drops every address we were holding.
    DisposableEffect(Unit) {
        onDispose {
            bluetooth.stop()
            wifi.stop()
            store.clear()
            smoother.retarget(null)
        }
    }

    return state
}

private fun resolveWifiAvailability(
    context: Context,
    scanner: WifiRadioScanner,
    locationGranted: Boolean,
    hasResults: Boolean,
    @Suppress("UNUSED_PARAMETER") permissionTick: Int,
): RadioAvailability = when {
    !scanner.isSupported -> RadioAvailability.UNSUPPORTED
    // Access points in the list are proof the scan is working.
    hasResults -> RadioAvailability.READY
    !RadioPermissions.wifiUsable(context, locationGranted) -> RadioAvailability.NEEDS_PERMISSION
    !scanner.isEnabled -> RadioAvailability.RADIO_OFF
    else -> RadioAvailability.READY
}

private fun resolveBluetoothAvailability(
    context: Context,
    scanner: BluetoothRadioScanner,
    locationGranted: Boolean,
    hasResults: Boolean,
    @Suppress("UNUSED_PARAMETER") permissionTick: Int,
): RadioAvailability = when {
    !scanner.isSupported -> RadioAvailability.UNSUPPORTED
    // Devices in the list are proof the scan is working, whatever the
    // permission check predicted.
    hasResults -> RadioAvailability.READY
    !RadioPermissions.bluetoothUsable(context, locationGranted) -> RadioAvailability.NEEDS_PERMISSION
    !scanner.isEnabled -> RadioAvailability.RADIO_OFF
    else -> RadioAvailability.READY
}
