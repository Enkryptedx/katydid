package com.katydid.app

import android.location.Location
import androidx.compose.ui.graphics.Color
import kotlin.math.roundToInt

/**
 * Ordered by severity — the ordinal is what the haptics use to tell an
 * escalation from a de-escalation.
 */
enum class AlertLevel { UNKNOWN, CLEAR, AMBER, RED }

data class BannerState(
    val level: AlertLevel,
    val headline: String,
    val detail: String,
    val color: Color,
)

/**
 * Decides what the top banner says.
 *
 * Two rules matter more than the thresholds:
 *
 *  1. **Never falsely reassure.** With no fix, no camera data yet, or a failed
 *     refresh, the banner is neutral grey "Camera data unavailable" — not green
 *     "Clear". Absence of evidence is not evidence of absence.
 *  2. **Never silently downgrade a real warning.** If the last good data still
 *     puts a camera inside the AMBER or RED ring, a failed refresh keeps the
 *     alert up rather than hiding it behind the grey state.
 */
fun resolveBanner(
    user: Location?,
    cameras: List<SurveillanceCamera>?,
    fetchFailed: Boolean,
    fetching: Boolean,
    error: String?,
): BannerState {
    if (user == null) return unavailable("Waiting for a location fix")
    if (cameras == null) {
        return if (fetchFailed) {
            // The client already names every endpoint it tried and what each
            // one did; pass that through rather than flattening it.
            unavailable(error ?: "OpenStreetMap lookup failed")
        } else {
            unavailable(if (fetching) "Checking OpenStreetMap\u2026" else "No camera data yet")
        }
    }

    val nearest = cameras.minOfOrNull {
        metersBetween(user.latitude, user.longitude, it.latitude, it.longitude)
    }
    val mapped = "${cameras.size} mapped within ${Tuning.SEARCH_RADIUS_METERS / 1000} km"
    val staleness = if (fetchFailed) " \u00b7 last refresh failed" else ""

    if (nearest != null) {
        val metres = nearest.roundToInt()
        if (nearest <= Tuning.RED_METERS) {
            return BannerState(
                level = AlertLevel.RED,
                headline = "Camera close \u2014 $metres m",
                detail = mapped + staleness,
                color = Tuning.RedBanner,
            )
        }
        if (nearest <= Tuning.AMBER_METERS) {
            return BannerState(
                level = AlertLevel.AMBER,
                headline = "Camera nearby \u2014 $metres m",
                detail = mapped + staleness,
                color = Tuning.AmberBanner,
            )
        }
    }

    // Nothing within the rings. Only say "Clear" if the data behind that claim
    // is actually current.
    if (fetchFailed) {
        return unavailable(error ?: "OpenStreetMap lookup failed")
    }
    val detail = when {
        nearest == null -> "No mapped cameras within ${Tuning.SEARCH_RADIUS_METERS / 1000} km"
        else -> "$mapped \u00b7 nearest ${nearest.roundToInt()} m"
    }
    return BannerState(AlertLevel.CLEAR, "Clear", detail, Tuning.GreenBanner)
}

private fun unavailable(detail: String) = BannerState(
    level = AlertLevel.UNKNOWN,
    headline = "Camera data unavailable",
    detail = detail,
    color = Tuning.UnknownBanner,
)
