package com.katydid.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.core.content.ContextCompat

/**
 * Whether a newly arrived fix should replace the one we are holding.
 *
 * Pure logic, deliberately separated from the plumbing so it can be tested
 * without a map, a GPS or an Activity - which is the whole point of this file.
 */
object LocationPolicy {

    /**
     * A fix older than this is treated as not worth keeping over a new one
     * even when the new one is less accurate: position beats precision once
     * the user has actually moved.
     */
    const val STALE_AFTER_MS = 30_000L

    fun isBetter(candidate: Location?, current: Location?): Boolean {
        if (candidate == null) return false
        if (current == null) return true

        val newer = candidate.time - current.time
        if (newer > STALE_AFTER_MS) return true
        if (newer < -STALE_AFTER_MS) return false

        // Comparable in age: prefer the more accurate one. accuracy == 0f
        // means "unknown" on Android, so it must not win by being smallest.
        val candidateAccuracy = if (candidate.hasAccuracy()) candidate.accuracy else Float.MAX_VALUE
        val currentAccuracy = if (current.hasAccuracy()) current.accuracy else Float.MAX_VALUE
        if (candidateAccuracy < currentAccuracy) return true
        if (candidateAccuracy > currentAccuracy) return false

        // Same accuracy: the newer one, if it is newer at all.
        return newer > 0
    }
}

/**
 * The user's position, owned by the screen rather than by a map.
 *
 * ## Why this exists
 *
 * In Stage 2A the only thing feeding `userLocation` was `OsmMap`'s
 * `LocationDotOverlay`. Switching on the new map removed the old map from the
 * composition, so the fixes stopped arriving and `userLocation` froze at
 * whatever it last held. Nothing said so: the alert banner kept showing a
 * verdict computed from a stale position, and Following and Locate inherited
 * the same frozen point.
 *
 * A stale position presented as current is worse than no position at all in
 * this app - it is the "never falsely reassure" rule broken by plumbing rather
 * than by logic.
 *
 * So location is read here, above both maps, and neither map owns it.
 *
 * ## Permissions
 *
 * Uses only ACCESS_FINE_LOCATION / ACCESS_COARSE_LOCATION, both already
 * declared and already requested by the existing flow. No new permission, no
 * Play Services, no LocationComponent - the fused provider would pull in
 * Google Play Services, which this app does not ship.
 */
@SuppressLint("MissingPermission")
@Composable
fun rememberSharedUserLocation(
    granted: Boolean,
    requestKey: Int,
): MutableState<Location?> {
    val context = androidx.compose.ui.platform.LocalContext.current
    val state = remember { mutableStateOf<Location?>(null) }

    DisposableEffect(granted, requestKey) {
        if (!granted || !hasLocationPermission(context)) {
            return@DisposableEffect onDispose { }
        }
        val manager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            ?: return@DisposableEffect onDispose { }

        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                if (LocationPolicy.isBetter(location, state.value)) state.value = location
            }

            // Required on older API levels; the no-op overrides keep this
            // working on API 26 without the platform throwing AbstractMethodError.
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
            override fun onProviderEnabled(provider: String) = Unit
            override fun onProviderDisabled(provider: String) = Unit
        }

        // Seed from the last known fix so the banner is not blank for the
        // first few seconds, then let live updates correct it.
        for (provider in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
            runCatching {
                if (manager.isProviderEnabled(provider)) {
                    val last = manager.getLastKnownLocation(provider)
                    if (LocationPolicy.isBetter(last, state.value)) state.value = last
                }
            }
        }

        val registered = mutableListOf<LocationListener>()
        for (provider in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
            runCatching {
                if (manager.isProviderEnabled(provider)) {
                    manager.requestLocationUpdates(
                        provider,
                        Tuning.LOCATION_MIN_INTERVAL_MS,
                        Tuning.LOCATION_MIN_DISTANCE_M,
                        listener,
                    )
                    registered += listener
                }
            }
        }

        onDispose {
            if (registered.isNotEmpty()) {
                runCatching { manager.removeUpdates(listener) }
            }
        }
    }

    return state
}

private fun hasLocationPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED
