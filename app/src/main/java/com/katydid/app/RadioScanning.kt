package com.katydid.app

import android.content.Context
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

    /** True only inside a scan window, so the UI can say "scanning…" honestly. */
    var scanning by mutableStateOf(false)
        internal set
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
 */
@Composable
fun rememberRadioScan(
    locationGranted: Boolean,
    permissionTick: Int,
    onSurveillanceDetected: () -> Unit,
): RadioScanState {
    val context = LocalContext.current
    val state = remember { RadioScanState() }
    val store = remember { RadioDeviceStore() }
    val bluetooth = remember { BluetoothRadioScanner(context.applicationContext) }
    val wifi = remember { WifiRadioScanner(context.applicationContext) }
    val currentAlert by rememberUpdatedState(onSurveillanceDetected)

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

    val running = foreground

    // Going to the background drops the whole in-memory table, so nothing is
    // held while the app is away. Coming back is a fresh look at the area, and
    // a device still present counts as newly detected again.
    LaunchedEffect(foreground) {
        if (!foreground) {
            store.clear()
            state.bluetooth = emptyList()
            state.wifi = emptyList()
            state.flagged = emptyList()
        }
    }

    LaunchedEffect(running, state.bluetoothState) {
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
            // record() returns true only for a newly seen signature match.
            if (store.record(device)) currentAlert()
        }

        try {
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
    LaunchedEffect(running, state.wifiState) {
        if (!running || state.wifiState != RadioAvailability.READY) {
            wifi.stop()
            return@LaunchedEffect
        }

        // Record only; the throttled tick publishes. See the Bluetooth note.
        val onDevice: (DetectedDevice) -> Unit = { device ->
            if (store.record(device)) currentAlert()
        }

        try {
            // Registers the scan-complete receiver and reads the cached list
            // immediately, so a throttled refresh still shows something.
            wifi.start(onDevice)
            while (true) {
                wifi.requestScan()
                delay(Tuning.WIFI_SCAN_INTERVAL_MS)
            }
        } finally {
            wifi.stop()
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
