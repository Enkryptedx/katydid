package com.katydid.app

import android.bluetooth.BluetoothAdapter
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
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

    /**
     * The platform refused the Bluetooth scan - `startScan` came back false or
     * threw, or `onScanFailed` cleared the callback.
     *
     * Fed from the REAL return value of the scanner's start call, per window.
     * [resolveListening] has accepted this since it was written but nothing
     * ever passed it, so a refused scan read as a healthy "listening".
     */
    var bluetoothFailed by mutableStateOf(false)
        internal set

    /**
     * The WiFi scan-complete receiver could not be registered.
     *
     * NOT fed from `requestScan()`: the platform throttles that to 4 calls per
     * 2 minutes by design, so a refusal there is routine rather than a fault.
     */
    var wifiFailed by mutableStateOf(false)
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
     * True while the Bluetooth scan is running continuously rather than on
     * the 8 s / 7 s duty cycle - in Locate mode, or while the phone is on
     * power with the app open. Informational; [listening] is unaffected.
     */
    var bluetoothContinuous by mutableStateOf(false)
        internal set

    /**
     * Set when [MemoryGuard] decides the map must be released. The host
     * drops the map, shows the sentence, and clears this. Scanning never
     * stops for it - see MemoryGuard.
     */
    var memoryPressureNotice by mutableStateOf<String?>(null)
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
 * ## On power
 *
 * The 7 s rest in every 15 exists to spare the battery. While the phone is
 * plugged in there is nothing to spare, so the Bluetooth scan runs continuously
 * instead, exactly as Locate mode does. Unplugging cancels that effect and the
 * duty cycle resumes on the next start; every start on either path first asks
 * [ScanStartBudget] whether the platform's 5-starts-in-30-seconds limit has
 * room, and waits if not, so a cable being plugged and unplugged cannot run
 * the budget out. On battery nothing changes. WiFi is unaffected: its pace is
 * set by the platform's own throttle, not by this cycle.
 *
 * ## A continuous scan is restarted on purpose
 *
 * Android downgrades a long unfiltered scan to opportunistic - still "active",
 * no onScanFailed, nothing delivered - after 10 minutes on Android 14+, 30
 * before, 5 on some phones. So a continuous scan is stopped and immediately
 * started again every [Tuning.CONTINUOUS_SCAN_MAX_AGE_MS], and once early if it
 * has heard nothing for [Tuning.CONTINUOUS_SCAN_SILENCE_MS] (silence is not a
 * fault and shows no error). Both go through the start budget; the gap is the
 * stop-then-start of one tick. [ContinuousScanPolicy] holds the rule.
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
     * Device keys that have been retired and must stop being warned about.
     *
     * Only the test probe uses this. Its key is unique per tap so that it fires
     * every time, which meant four taps left four live "body cameras" on Scan;
     * a new test now replaces the last, and the host has to be told so its own
     * live-alert map drops the retired keys in the same frame rather than
     * holding them until each one's 30 s hold expires.
     */
    onRetireAlerts: (List<String>) -> Unit = {},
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
    val currentRetireAlerts by rememberUpdatedState(onRetireAlerts)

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
        // A NEW TEST REPLACES THE LAST ONE.
        //
        // The key below is unique per tap, which is what makes the test fire
        // every time despite the one-buzz-per-device rule and what stops it
        // consuming a real device's alert. The cost was that every tap added a
        // row: four taps produced "5 things worth a look, 4 of these are the
        // test alert", the app shouting about its own demo.
        //
        // So the previous probe is dropped first. The unique key stays - the
        // buzz depends on it - and because the eviction happens BEFORE the new
        // sighting is recorded, the new one still buzzes and still raises the
        // banner on every tap. Only the stale rows go.
        val retired = store.removeTests()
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
        // Told to the host BEFORE the new alert, so the Map's live alert map
        // drops the retired keys in the same frame the new one arrives rather
        // than keeping them until their own 30 s hold expires.
        if (retired.isNotEmpty()) currentRetireAlerts(retired)
        if (store.record(probe)) currentAlert(probe)
    }

    // Fed by every advertisement as it arrives, not by the throttled lists:
    // the averages want every sample the radio can give them. Holds two
    // doubles and a counter for one device, and is wiped on retarget.
    val smoother = remember { ProximitySmoother() }

    // Every Bluetooth scan start, on either path, passes through this first.
    // Shared across effect restarts on purpose: a mode switch is itself a
    // stop-and-start, and the budget has to remember the starts the previous
    // mode spent.
    val startBudget = remember { ScanStartBudget() }

    // Whether we are in Locate mode at all. Used as an effect key so the scan
    // loops re-arm with the right duty cycle on entering and leaving.
    val locating = locateKey != null

    // Whether the phone is on power. Seeded from the sticky battery broadcast
    // and moved by the connect/disconnect broadcasts; no permission is needed
    // for any of the three. Both actions are protected system broadcasts, so
    // the same exported-but-filtered reasoning as the radio receiver below
    // applies, and onReceive re-reads the sticky intent rather than trusting
    // the action name alone.
    var charging by remember { mutableStateOf(readPluggedIn(context)) }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (!isPowerAction(intent?.action)) return
                charging = readPluggedIn(context ?: return)
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        val registered = runCatching {
            ContextCompat.registerReceiver(
                context.applicationContext,
                receiver,
                filter,
                ContextCompat.RECEIVER_EXPORTED,
            )
        }.isSuccess
        onDispose {
            if (registered) {
                runCatching { context.applicationContext.unregisterReceiver(receiver) }
            }
        }
    }

    // Continuous in Locate mode, or on power. Keyed into the scan effect so a
    // cable going in or out re-arms the loop with the right shape.
    val continuous = bluetoothScanContinuous(locating = locating, charging = charging)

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

    // A RADIO BEING SWITCHED OFF HAS TO SHOW IMMEDIATELY.
    //
    // Availability is recomputed during composition, so without a nudge from
    // the system nothing recomposes when the user pulls down the shade and
    // kills Bluetooth - the screen went on saying "listening" over a dead
    // radio until some unrelated state change happened to repaint it.
    //
    // WHY RECEIVER_EXPORTED AND NOT RECEIVER_NOT_EXPORTED.
    //
    // RECEIVER_NOT_EXPORTED only accepts broadcasts sent from our own UID and
    // from the system UID. Android's own documentation warns that Bluetooth
    // state broadcasts are not guaranteed to be sent by the system UID - on
    // many devices they originate from the Bluetooth stack running under its
    // own identity - so a NOT_EXPORTED registration can silently drop them and
    // we are back to showing "listening" over a radio the user just killed.
    //
    // Exporting is safe here because both actions are protected system
    // broadcasts: the platform refuses to let an ordinary app send
    // BluetoothAdapter.ACTION_STATE_CHANGED or WifiManager
    // .WIFI_STATE_CHANGED_ACTION, so no third party can forge one to make us
    // report a radio state that is not real. onReceive below also ignores any
    // action other than those two, so an unexpected delivery cannot move our
    // state at all. Still no new permission: this is a notification that a
    // radio changed state, not access to anything.
    var radioStateTick by remember { mutableIntStateOf(0) }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                // Exported receivers can be handed anything, so act only on the
                // two actions we registered for and drop everything else.
                if (!isRadioStateAction(intent?.action)) return
                // Any transition at all, including the intermediate TURNING_OFF
                // and TURNING_ON states: a radio on its way down has already
                // stopped delivering, and waiting for the terminal state would
                // keep claiming to listen through it.
                radioStateTick++
            }
        }
        val filter = IntentFilter().apply {
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(WifiManager.WIFI_STATE_CHANGED_ACTION)
        }
        val registered = runCatching {
            ContextCompat.registerReceiver(
                context.applicationContext,
                receiver,
                filter,
                ContextCompat.RECEIVER_EXPORTED,
            )
        }.isSuccess
        onDispose {
            if (registered) {
                runCatching { context.applicationContext.unregisterReceiver(receiver) }
            }
        }
    }

    // Re-evaluated on every grant change so the UI stops asking once allowed,
    // and on every radio state change so switching one off lands at once.
    state.bluetoothState = resolveBluetoothAvailability(
        context = context,
        scanner = bluetooth,
        locationGranted = locationGranted,
        hasResults = state.bluetooth.isNotEmpty(),
        permissionTick = permissionTick,
        radioStateTick = radioStateTick,
    )
    state.wifiState = resolveWifiAvailability(
        context = context,
        scanner = wifi,
        locationGranted = locationGranted,
        hasResults = state.wifi.isNotEmpty(),
        permissionTick = permissionTick,
        radioStateTick = radioStateTick,
    )

    // ONE listening signal for the whole app, derived from the radios - plus
    // the refusals the scanners actually reported, and the deliberate pause.
    state.listening = resolveListening(
        bluetooth = state.bluetoothState,
        wifi = state.wifiState,
        bluetoothFailed = state.bluetoothFailed,
        wifiFailed = state.wifiFailed,
        // A Deep scan holds the Bluetooth radio, so the live scan is stopped
        // and must not go on calling itself "listening".
        paused = paused,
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

    LaunchedEffect(running, state.bluetoothState, continuous) {
        if (!running || state.bluetoothState != RadioAvailability.READY) {
            bluetooth.stop()
            state.scanning = false
            state.bluetoothContinuous = false
            // We never asked, so nothing refused us. Leaving the flag set
            // would read as "the Bluetooth scan was refused" over a radio
            // that is merely switched off or paused.
            state.bluetoothFailed = false
            return@LaunchedEffect
        }
        state.bluetoothContinuous = continuous

        // Sightings are recorded as they arrive but NOT published here: a BLE
        // callback can fire many times a second, and writing the list into
        // Compose state each time re-rendered it continuously, which is what
        // moved rows under the user's finger. Publishing happens on the
        // throttled tick below. The haptic still fires immediately, because an
        // alert that waits is not an alert.
        // The continuous-scan watchdog's only input: when the radio last
        // delivered anything at all. Written from the scan callback (which
        // the scanner posts to main) and read by the loop below, same thread.
        val policy = ContinuousScanPolicy()

        val onDevice: (DetectedDevice) -> Unit = { device ->
            policy.onResult(SystemClock.elapsedRealtime())
            smoother.offer(device, SystemClock.elapsedRealtime())
            currentSighting(device)
            // record() returns true only for a newly seen signature match.
            if (store.record(device)) currentAlert(device)
        }

        // One gate for every start on either path: wait out the platform's
        // start budget, then start and record it. A start the platform
        // refused still counts - the platform counted it.
        suspend fun gatedStart(): Boolean {
            delay(startBudget.waitBeforeStart(SystemClock.elapsedRealtime()))
            val now = SystemClock.elapsedRealtime()
            startBudget.recordStart(now)
            val started = bluetooth.start(onDevice)
            if (started) policy.onStarted(now)
            return started
        }

        try {
            if (continuous) {
                // One continuous scan, used by Locate mode and - since the
                // phone has nothing to save while on power - whenever it is
                // charging. It IS stopped and restarted, deliberately: every
                // CONTINUOUS_SCAN_MAX_AGE_MS, and once early after
                // CONTINUOUS_SCAN_SILENCE_MS of hearing nothing, because the
                // platform silently turns a long unfiltered scan opportunistic
                // and isScanning would go on reading true over a deaf radio.
                // The gap is one stop followed by one start on the same tick.
                // A scan the platform dropped (onScanFailed clears the
                // callback) is re-armed on the next tick as before. Every
                // start passes the budget, so the restarts plus a cable being
                // flapped stay under the 5-in-30-s limit.
                while (true) {
                    val now = SystemClock.elapsedRealtime()
                    if (bluetooth.isScanning && policy.shouldRestart(now)) {
                        bluetooth.stop()
                    }
                    if (!bluetooth.isScanning) {
                        val started = gatedStart()
                        state.scanning = started
                        state.bluetoothFailed = !started
                    }
                    delay(Tuning.LOCATE_REARM_MS)
                }
            }
            while (true) {
                // THE REAL START RESULT. resolveListening has accepted a
                // bluetoothFailed flag since it was written, but nothing ever
                // passed it one - so a scan the platform refused outright
                // still read as a healthy "listening".
                val started = gatedStart()
                state.scanning = started
                state.bluetoothFailed = !started
                delay(Tuning.RADIO_SCAN_WINDOW_MS)
                bluetooth.stop()
                // Deliberately does NOT touch bluetoothFailed: this is the
                // rest phase, which is not a refusal and is still listening.
                state.scanning = false
                delay(Tuning.RADIO_SCAN_REST_MS)
            }
        } finally {
            // Cancellation lands here: leaving the tab, backgrounding the app
            // or pulling the cable must never leave a scan running - the next
            // effect starts its own, through the same budget.
            bluetooth.stop()
            state.scanning = false
            state.bluetoothContinuous = false
            state.bluetoothFailed = false
        }
    }

    // WiFi is paced separately from Bluetooth rather than sharing its window,
    // because the platform throttles startScan() hard (4 per 2 minutes on API
    // 29+) and asking faster simply gets refused.
    LaunchedEffect(running, state.wifiState, locating) {
        if (!running || state.wifiState != RadioAvailability.READY) {
            wifi.stop()
            state.wifiFailed = false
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
            //
            // The real start result again. A failure here means we are not
            // being told when scans complete, which is a genuine fault -
            // unlike a throttled requestScan(), which is routine and is
            // deliberately not treated as one.
            state.wifiFailed = !wifi.start(onDevice)
            while (true) {
                wifi.requestScan()
                delay(interval)
            }
        } finally {
            wifi.stop()
            state.wifiFailed = false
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

    // The listening pulse. A small file stamped every 30 s while the scan
    // runs, so if the process is killed with no exception and no platform
    // exit record (Android 10 and under), the next open can still say when
    // listening stopped. Nothing about what was heard is written - only a
    // clock reading.
    val crashRecords = remember { CrashRecords(context.applicationContext) }
    LaunchedEffect(running) {
        if (!running) return@LaunchedEffect
        while (true) {
            crashRecords.heartbeat()
            delay(CrashRecords.HEARTBEAT_MS)
        }
    }

    // Synthetic feed for emulator soak tests. Present only when a debug build
    // has had filesDir/debug-feed.json pushed in; a phone never has the file.
    // Goes through the same record/alert/sighting path as a real
    // advertisement so the whole pipeline is exercised, not a stub.
    val debugFeed = remember { DebugFeed.load(context.applicationContext) }
    LaunchedEffect(running, debugFeed) {
        val feed = debugFeed ?: return@LaunchedEffect
        if (!running) return@LaunchedEffect
        val onDevice: (DetectedDevice) -> Unit = { device ->
            smoother.offer(device, SystemClock.elapsedRealtime())
            currentSighting(device)
            if (store.record(device)) currentAlert(device)
        }
        var wifiAt = 0L
        val startedAt = SystemClock.elapsedRealtime()
        while (true) {
            val now = SystemClock.elapsedRealtime()
            if (feed.devices.isNotEmpty()) {
                // A drive asked for exact devices. The random crowd stays
                // silent, because a hundred synthetic neighbours make the
                // answer unreadable, but the path is identical.
                feed.scripted(now, now - startedAt).forEach(onDevice)
            } else {
                repeat(feed.bluetoothPerSecond) { onDevice(feed.nextBluetooth(now)) }
                if (now - wifiAt >= Tuning.WIFI_SCAN_INTERVAL_MS) {
                    wifiAt = now
                    feed.nextWifi(now).forEach(onDevice)
                }
            }
            delay(1_000L)
        }
    }

    // The memory log: one reading every 30 s while the app is in the
    // foreground, with the store's collection sizes alongside, so a climb in
    // native or graphics memory can be read against what the scan was
    // holding at the time. See MemoryLog.
    val memoryLog = remember { MemoryLog(context.applicationContext) }
    val memoryGuard = remember { MemoryGuard() }
    LaunchedEffect(foreground) {
        if (!foreground) return@LaunchedEffect
        var sinceSample = MemoryLog.INTERVAL_MS
        while (true) {
            if (sinceSample >= MemoryLog.INTERVAL_MS) {
                sinceSample = 0L
                val lists = store.sizes() + " flagged=" + state.flagged.size + " budget=" + startBudget.recentStarts(SystemClock.elapsedRealtime())
                val sample = memoryLog.sample(lists)
                memoryLog.append(sample)
                if (memoryGuard.evaluate(sample) == MemoryGuard.Action.RELEASE_MAP) {
                    state.memoryPressureNotice = MemoryGuard.notice(memoryGuard.lastReason ?: "memory high")
                }
            }
            sinceSample += DEBUG_POLL_MS
            // Test seam: a debug build with filesDir/debug-release-maps present
            // (run-as only; a phone never has it) fires one release and
            // deletes the file, so the release path can be proven on an
            // emulator without filling memory. Inert otherwise.
            if (BuildConfig.DEBUG) {
                val trigger = java.io.File(context.applicationContext.filesDir, DEBUG_RELEASE_TRIGGER)
                if (trigger.isFile && trigger.delete()) {
                    state.memoryPressureNotice = MemoryGuard.notice("test trigger")
                }
            }
            delay(DEBUG_POLL_MS)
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

/**
 * ## Why the radio state is checked BEFORE `hasResults`
 *
 * `hasResults` exists to beat the PERMISSION prediction: a radio that is
 * demonstrably producing devices must not sit under a "Permission needed - tap
 * to allow scanning" button while the list below it fills up.
 *
 * It was written above every other case, which quietly made it beat the
 * radio-off check too. Switching WiFi or Bluetooth off leaves the last
 * results on screen - they linger for RADIO_FORGET_MS, and the rows are not
 * cleared at all until the next prune - so the app went on reporting READY,
 * and therefore "listening", over a radio the user had just switched off. The
 * one state the user can act on instantly was the one it hid.
 *
 * Results prove a scan WAS working. Only the radio can say whether it still
 * is, so it is asked first.
 */
/**
 * The only two broadcast actions the radio-state receiver acts on.
 *
 * The receiver is registered RECEIVER_EXPORTED because Bluetooth state
 * broadcasts do not reliably come from the system UID (Android's own guidance),
 * and a NOT_EXPORTED registration can drop them. Both actions are protected
 * system broadcasts that no ordinary app is allowed to send, so exporting
 * cannot be used to feed us a fake radio state - but an exported receiver can
 * still be handed some other action, and anything that is not one of these two
 * must not move our state.
 */
internal fun isRadioStateAction(action: String?): Boolean =
    action == BluetoothAdapter.ACTION_STATE_CHANGED ||
        action == WifiManager.WIFI_STATE_CHANGED_ACTION

/** Debug-only file that fires one map release when present. See the memory loop. */
internal const val DEBUG_RELEASE_TRIGGER = "debug-release-maps"

/** Loop tick for the memory/trigger loop; samples still land every MemoryLog.INTERVAL_MS. */
internal const val DEBUG_POLL_MS = 5_000L

/** The only two broadcast actions the power receiver acts on. */
internal fun isPowerAction(action: String?): Boolean =
    action == Intent.ACTION_POWER_CONNECTED || action == Intent.ACTION_POWER_DISCONNECTED

/**
 * Whether the phone is on external power right now.
 *
 * Read from the sticky `ACTION_BATTERY_CHANGED` broadcast, which needs no
 * permission and no receiver of our own: registering with a null receiver
 * just returns the last sticky intent. `EXTRA_PLUGGED` is any non-zero source
 * (AC, USB, wireless, dock) - "plugged in" rather than `isCharging`, because
 * a full battery on a cable reports not-charging while the user's intent is
 * plainly to have the phone on power. Unknown reads as on battery, which
 * keeps today's duty cycle.
 */
internal fun readPluggedIn(context: Context): Boolean {
    val sticky = runCatching {
        context.applicationContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    }.getOrNull() ?: return false
    return isPluggedIn(sticky.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0))
}

/** Pure: any non-zero `EXTRA_PLUGGED` source is on power. */
internal fun isPluggedIn(plugged: Int): Boolean = plugged != 0

/**
 * Whether the Bluetooth scan should run continuously instead of on the
 * 8 s / 7 s duty cycle. Pure: Locate mode always; otherwise only on power.
 */
internal fun bluetoothScanContinuous(locating: Boolean, charging: Boolean): Boolean =
    locating || charging

/**
 * When a continuous Bluetooth scan is restarted.
 *
 * Two rules, both pure over elapsed-time longs:
 *
 * 1. **Age.** A scan older than [maxAgeMs] is restarted. Android downgrades
 *    a long unfiltered scan to opportunistic - it still looks active, sends
 *    no onScanFailed, and delivers nothing - after 10 min (Android 14+),
 *    30 min (earlier) or 5 min (some vendors). Two minutes clears all three.
 * 2. **Silence.** A scan that has delivered no result for [silenceMs] is
 *    restarted once, early. Once: after it, a still-silent scan waits for
 *    the age rule, so an empty car park costs one extra start and not one
 *    every minute. Hearing anything re-arms the early restart. Silence is
 *    never reported as a fault - nothing here touches `bluetoothFailed`.
 *
 * [onStarted] must be called for every successful start, [onResult] for
 * every delivered result.
 */
internal class ContinuousScanPolicy(
    private val maxAgeMs: Long = Tuning.CONTINUOUS_SCAN_MAX_AGE_MS,
    private val silenceMs: Long = Tuning.CONTINUOUS_SCAN_SILENCE_MS,
) {
    private var startedAt: Long? = null
    private var lastResultAt: Long? = null
    private var silenceRestartUsed = false

    /** Why the last [shouldRestart] said yes; for tests and nothing else. */
    var lastReason: Reason? = null
        private set

    enum class Reason { AGE, SILENCE }

    fun onStarted(now: Long) {
        startedAt = now
    }

    fun onResult(now: Long) {
        lastResultAt = now
        silenceRestartUsed = false
    }

    /** Age of the running scan, or null when none has started. */
    fun scanAge(now: Long): Long? = startedAt?.let { now - it }

    fun shouldRestart(now: Long): Boolean {
        val started = startedAt ?: return false
        if (now - started >= maxAgeMs) {
            lastReason = Reason.AGE
            return true
        }
        if (!silenceRestartUsed) {
            val heard = lastResultAt?.coerceAtLeast(started) ?: started
            if (now - heard >= silenceMs) {
                silenceRestartUsed = true
                lastReason = Reason.SILENCE
                return true
            }
        }
        return false
    }
}

/**
 * Keeps Bluetooth scan starts under the platform's limit.
 *
 * Android silently throttles an app that starts more than 5 LE scans in 30 s
 * (`SCAN_START_LIMIT` / `EXCESSIVE_SCANNING_PERIOD_MS` in the Bluetooth
 * stack): the start is accepted and no results arrive, which to this app
 * would read as a healthy scan hearing nothing. The duty cycle alone uses two
 * starts per 30 s; a mode switch adds one, a cable plugged and unplugged in
 * quick succession adds two more, and a fallback from extended to legacy
 * inside the scanner is a start this class does not see. So the allowance
 * here is [limit] = 4, leaving one in hand.
 *
 * Not a scheduler: it answers "how long until a start is allowed" and is
 * told when one happened. Pure over elapsed-time longs, so it is testable.
 */
internal class ScanStartBudget(
    private val limit: Int = 4,
    private val windowMs: Long = 30_000L,
) {
    private val starts = ArrayDeque<Long>()

    /** Milliseconds to wait before another start is within budget; 0 if now. */
    fun waitBeforeStart(now: Long): Long {
        prune(now)
        if (starts.size < limit) return 0L
        // The oldest start inside the window leaves it at oldest + windowMs.
        return (starts.first() + windowMs - now).coerceAtLeast(0L)
    }

    fun recordStart(now: Long) {
        prune(now)
        starts.addLast(now)
    }

    /** Starts in the trailing window, for tests and status. */
    fun recentStarts(now: Long): Int {
        prune(now)
        return starts.size
    }

    private fun prune(now: Long) {
        while (starts.isNotEmpty() && now - starts.first() >= windowMs) starts.removeFirst()
    }
}

private fun resolveWifiAvailability(
    context: Context,
    scanner: WifiRadioScanner,
    locationGranted: Boolean,
    hasResults: Boolean,
    @Suppress("UNUSED_PARAMETER") permissionTick: Int,
    /** Read only to re-run this on a radio on/off broadcast. */
    @Suppress("UNUSED_PARAMETER") radioStateTick: Int,
): RadioAvailability = resolveRadioAvailability(
    supported = scanner.isSupported,
    // Off is off, whatever is still in the list.
    enabled = scanner.isEnabled,
    // Access points in the list are proof the scan is working - which beats
    // the permission PREDICTION, and nothing else.
    hasResults = hasResults,
    permitted = RadioPermissions.wifiUsable(context, locationGranted),
)

/** See [resolveWifiAvailability] for why the radio state is checked first. */
private fun resolveBluetoothAvailability(
    context: Context,
    scanner: BluetoothRadioScanner,
    locationGranted: Boolean,
    hasResults: Boolean,
    @Suppress("UNUSED_PARAMETER") permissionTick: Int,
    /** Read only to re-run this on a radio on/off broadcast. */
    @Suppress("UNUSED_PARAMETER") radioStateTick: Int,
): RadioAvailability = resolveRadioAvailability(
    supported = scanner.isSupported,
    // Off is off. Body cameras are found over Bluetooth, so this is the one
    // that mattered most: the app claimed to be listening for them with the
    // radio dead.
    enabled = scanner.isEnabled,
    // Devices in the list are proof the scan is working, whatever the
    // permission check predicted.
    hasResults = hasResults,
    permitted = RadioPermissions.bluetoothUsable(context, locationGranted),
)
