package com.katydid.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

/**
 * Whether a newly arrived fix should replace the one we are holding.
 *
 * ## Why the previous rule was wrong
 *
 * v49 compared wall-clock `time` and, inside a 30-second window, kept whichever
 * fix was *more accurate*. GPS accuracy jitters constantly - 4 m, then 11 m,
 * then 6 m, for a phone sitting still, never mind one in a car. So a single
 * tight fix could win and hold the screen for the entire 30 seconds while
 * every newer fix was discarded for being a metre looser. At 60 mph that is
 * half a mile travelled on a position the app refuses to update, and because
 * the same gate also governed the old map's `onLocation`, it applied whichever
 * map was showing.
 *
 * ## The rule now
 *
 * - **Always accept a newer GPS fix.** Precision is not worth a stale
 *   position; the user has actually moved.
 * - **A network fix may only replace a GPS fix once that GPS fix is over
 *   [GPS_GRACE_MS] old.** Coarse cell/wifi positions must not stomp a fresh
 *   satellite one.
 * - **Never accept an older fix**, whatever its provider or accuracy.
 *
 * ## Why elapsedRealtimeNanos
 *
 * `Location.time` is wall-clock and can jump backwards: NTP corrections, the
 * user changing the clock, timezone-driven resets. A backwards jump with the
 * old rule meant the newest fix looked older than the one being held and was
 * rejected indefinitely. `elapsedRealtimeNanos` is monotonic since boot and is
 * what Android's own documentation recommends for exactly this comparison.
 */
object LocationPolicy {

    /**
     * How stale a GPS fix must be before a coarse network fix may replace it.
     */
    const val GPS_GRACE_MS = 10_000L

    private const val NANOS_PER_MS = 1_000_000L

    fun isGps(fix: Location): Boolean = fix.provider == LocationManager.GPS_PROVIDER

    fun isBetter(candidate: Location?, current: Location?): Boolean {
        if (candidate == null) return false
        if (current == null) return true

        // Monotonic, so a wall-clock correction cannot freeze the position.
        val deltaNanos = candidate.elapsedRealtimeNanos - current.elapsedRealtimeNanos

        // Older, or the same instant: never a replacement.
        if (deltaNanos <= 0L) return false

        // A newer GPS fix always wins. No accuracy comparison at all - that
        // comparison is what froze the map.
        if (isGps(candidate)) return true

        // Candidate is a coarse fix. Replacing another coarse fix is fine.
        if (!isGps(current)) return true

        // Coarse replacing GPS: only once the GPS fix has gone stale.
        return deltaNanos >= GPS_GRACE_MS * NANOS_PER_MS
    }

    /** Age of a fix in milliseconds, measured on the monotonic clock. */
    fun ageMs(fix: Location?, nowNanos: Long = SystemClock.elapsedRealtimeNanos()): Long? {
        if (fix == null) return null
        return (nowNanos - fix.elapsedRealtimeNanos) / NANOS_PER_MS
    }
}

/**
 * The user's position, owned by the screen rather than by a map.
 *
 * Location is read here, above both maps, so neither map owns it and switching
 * between them cannot freeze the position.
 *
 * ## Background behaviour
 *
 * Updates stop when the app goes to the background **unless Following is
 * running**, which is the one feature that legitimately needs a position while
 * the screen is off.
 *
 * Worth being plain about what this replaces: **before this change nothing
 * stopped them.** The old map's `LocationDotOverlay` was only disabled in
 * `onDispose` - the lifecycle observer forwarded `ON_RESUME`/`ON_PAUSE` to the
 * MapView alone, and osmdroid's `MapView.onPause()` does not touch
 * `MyLocationNewOverlay`. The shared feed I added in v49 had no lifecycle
 * awareness either. So both the old map and the new one kept the GPS running
 * while the app sat in the background, for the whole life of the composition.
 * That is a battery and a privacy cost nobody asked for.
 *
 * ## Permissions
 *
 * ACCESS_FINE_LOCATION / ACCESS_COARSE_LOCATION only, both already declared
 * and already requested. No Play Services, no LocationComponent.
 */
@SuppressLint("MissingPermission")
@Composable
fun rememberSharedUserLocation(
    granted: Boolean,
    requestKey: Int,
    keepAliveInBackground: Boolean,
): MutableState<Location?> {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val state = remember { mutableStateOf<Location?>(null) }
    // Bumped when the platform reports a provider turning on or off, which
    // re-runs the effect below and re-subscribes.
    val providerGeneration = remember { mutableStateOf(0) }

    // GPS switched on AFTER the app started used to go unnoticed forever: the
    // subscription was built once, behind an isProviderEnabled() check that
    // was evaluated exactly once. The platform broadcasts this; listen to it.
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent?.action == LocationManager.PROVIDERS_CHANGED_ACTION) {
                    providerGeneration.value += 1
                }
            }
        }
        val filter = IntentFilter(LocationManager.PROVIDERS_CHANGED_ACTION)
        ContextCompat.registerReceiver(
            context,
            receiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }

    DisposableEffect(granted, requestKey, keepAliveInBackground, providerGeneration.value) {
        if (!granted || !hasLocationPermission(context)) {
            return@DisposableEffect onDispose { }
        }
        val manager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            ?: return@DisposableEffect onDispose { }

        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                if (LocationPolicy.isBetter(location, state.value)) state.value = location
            }

            // Required on API 26; the platform throws AbstractMethodError
            // without them on older levels.
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
            override fun onProviderEnabled(provider: String) = Unit
            override fun onProviderDisabled(provider: String) = Unit
        }

        var subscribed = false

        fun subscribe() {
            if (subscribed) return
            subscribed = true
            for (provider in PROVIDERS) {
                // Deliberately NOT gated on isProviderEnabled(): a disabled
                // provider is a legal subscription that simply starts
                // delivering when the user switches it on, and gating here is
                // how "turn GPS on later" was missed.
                runCatching {
                    manager.requestLocationUpdates(
                        provider,
                        Tuning.LOCATION_MIN_INTERVAL_MS,
                        Tuning.LOCATION_MIN_DISTANCE_M,
                        listener,
                    )
                }
            }
            // Seed from last known so the banner is not blank for the first
            // few seconds. Still goes through the policy.
            for (provider in PROVIDERS) {
                runCatching {
                    val last = manager.getLastKnownLocation(provider)
                    if (LocationPolicy.isBetter(last, state.value)) state.value = last
                }
            }
        }

        fun unsubscribe() {
            if (!subscribed) return
            subscribed = false
            runCatching { manager.removeUpdates(listener) }
        }

        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> subscribe()
                Lifecycle.Event.ON_STOP -> if (!keepAliveInBackground) unsubscribe()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        // Already started when this effect runs (the usual case on a
        // configuration change or a permission grant).
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            subscribe()
        }

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            unsubscribe()
        }
    }

    return state
}

private val PROVIDERS = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)

private fun hasLocationPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED
