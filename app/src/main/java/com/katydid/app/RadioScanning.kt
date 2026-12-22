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
import androidx.lifecycle.compose.LocalLifecycleOwner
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

    /** True only inside a scan window, so the UI can say "scanning…" honestly. */
    var scanning by mutableStateOf(false)
        internal set
}

/**
 * Runs the radio duty cycle while [active] is true, and stops the moment it is
 * not.
 *
 * Foreground only, by construction:
 *
 * - [active] is wired to the Nearby tab being open, so the radios are idle
 *   whenever the user is looking at the map;
 * - the loop additionally stops on `ON_PAUSE` and resumes on `ON_RESUME`, so
 *   backgrounding the app ends scanning even with the tab open;
 * - there is no service, no `WorkManager` job and no wake lock anywhere in
 *   this app, so there is no path by which a scan could run while the app is
 *   away.
 *
 * Scanning is windowed rather than continuous: a window, then a rest, then the
 * stale entries are dropped.
 */
@Composable
fun rememberRadioScan(
    active: Boolean,
    locationGranted: Boolean,
    permissionTick: Int,
    onSurveillanceDetected: () -> Unit,
): RadioScanState {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val state = remember { RadioScanState() }
    val store = remember { RadioDeviceStore() }
    val bluetooth = remember { BluetoothRadioScanner(context.applicationContext) }
    val wifi = remember { WifiRadioScanner(context.applicationContext) }
    val currentAlert by rememberUpdatedState(onSurveillanceDetected)

    // Paused in the background even if the tab is still selected.
    var resumed by remember { mutableStateOf(true) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> resumed = true
                Lifecycle.Event.ON_PAUSE -> resumed = false
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Re-evaluated on every grant change so the UI stops asking once allowed.
    state.bluetoothState = resolveBluetoothAvailability(context, bluetooth, locationGranted, permissionTick)
    state.wifiState = resolveWifiAvailability(context, wifi, locationGranted, permissionTick)

    val running = active && resumed

    LaunchedEffect(running, state.bluetoothState) {
        if (!running || state.bluetoothState != RadioAvailability.READY) {
            bluetooth.stop()
            state.scanning = false
            return@LaunchedEffect
        }

        val onDevice: (DetectedDevice) -> Unit = { device ->
            // record() returns true only for a newly seen signature match.
            if (store.record(device)) currentAlert()
            state.bluetooth = store.snapshot(RadioKind.BLUETOOTH)
        }

        try {
            while (true) {
                state.scanning = bluetooth.start(onDevice)
                delay(Tuning.RADIO_SCAN_WINDOW_MS)
                bluetooth.stop()
                state.scanning = false
                store.prune()
                state.bluetooth = store.snapshot(RadioKind.BLUETOOTH)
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

        val onDevice: (DetectedDevice) -> Unit = { device ->
            if (store.record(device)) currentAlert()
            state.wifi = store.snapshot(RadioKind.WIFI)
        }

        try {
            // Registers the scan-complete receiver and reads the cached list
            // immediately, so a throttled refresh still shows something.
            wifi.start(onDevice)
            while (true) {
                wifi.requestScan()
                delay(Tuning.WIFI_SCAN_INTERVAL_MS)
                store.prune()
                state.wifi = store.snapshot(RadioKind.WIFI)
            }
        } finally {
            wifi.stop()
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
    @Suppress("UNUSED_PARAMETER") permissionTick: Int,
): RadioAvailability = when {
    !scanner.isSupported -> RadioAvailability.UNSUPPORTED
    !RadioPermissions.wifiUsable(context, locationGranted) -> RadioAvailability.NEEDS_PERMISSION
    !scanner.isEnabled -> RadioAvailability.RADIO_OFF
    else -> RadioAvailability.READY
}

private fun resolveBluetoothAvailability(
    context: Context,
    scanner: BluetoothRadioScanner,
    locationGranted: Boolean,
    @Suppress("UNUSED_PARAMETER") permissionTick: Int,
): RadioAvailability = when {
    !scanner.isSupported -> RadioAvailability.UNSUPPORTED
    !RadioPermissions.bluetoothUsable(context, locationGranted) -> RadioAvailability.NEEDS_PERMISSION
    !scanner.isEnabled -> RadioAvailability.RADIO_OFF
    else -> RadioAvailability.READY
}
