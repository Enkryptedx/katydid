package com.katydid.app

import android.location.Location
import androidx.compose.ui.graphics.Color
import kotlin.math.roundToInt

/** "45 s" / "3 min" / "2 h", for the stale-position banner. */
private fun describeFixAge(ageMs: Long): String {
    val seconds = ageMs / 1000L
    return when {
        seconds < 90L -> "${seconds}s"
        seconds < 5400L -> "${seconds / 60L} min"
        else -> "${seconds / 3600L} h"
    }
}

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
 * Decides what the top banner says, entirely from local state.
 *
 * Two rules matter more than the thresholds:
 *
 *  1. **Never falsely reassure.** Without a dataset on the device, or without
 *     a location fix, the banner is neutral grey — not green "Clear". Absence
 *     of evidence is not evidence of absence.
 *  2. **A stale dataset still counts as data.** An old local copy is reported
 *     with its age rather than thrown away, because last week's camera
 *     positions are far better than no information at all.
 */
fun resolveBanner(
    user: Location?,
    index: CameraIndex?,
    nearestMeters: Double?,
    downloading: Boolean,
    error: String?,
    ageDays: Long?,
    /**
     * Age of the position fix in milliseconds, or null when it is unknown.
     *
     * Defaulted so existing call sites keep compiling, but the map passes it:
     * a verdict computed from a position the phone stopped updating minutes
     * ago is exactly the false reassurance rule 1 forbids, and until this
     * existed nothing in the UI could tell the difference.
     */
    fixAgeMs: Long? = null,
    /** True while the camera list in use is the copy built into the APK. */
    usingBuiltIn: Boolean = false,
    /** The real date of that list, "2026-12-28". */
    dataDate: String? = null,
    /** The day a downloaded list arrived, when it carries no date of its own. */
    downloadedOn: String? = null
): BannerState {
    if (index == null) {
        val detail = when {
            downloading -> "Downloading the camera dataset\u2026"
            error != null -> error
            else -> "Tap the locate button to download"
        }
        return BannerState(
            level = AlertLevel.UNKNOWN,
            headline = "Camera data not downloaded yet",
            detail = detail,
            color = Tuning.UnknownBanner,
        )
    }

    // A built-in list is never "updated today", however fresh the build is.
    val age = DatasetWording.ageSuffix(ageDays, usingBuiltIn, dataDate, downloadedOn)
    val onDevice = "${"%,d".format(index.size)} ${if (index.size == 1) "camera" else "cameras"} on device$age"

    if (user == null) {
        return BannerState(
            level = AlertLevel.UNKNOWN,
            headline = "Waiting for a location fix",
            detail = onDevice,
            color = Tuning.UnknownBanner,
        )
    }

    // RULE 1 AGAIN, for position rather than for data: a fix this old is not
    // evidence about where the user is NOW, so no verdict may be drawn from
    // it - least of all a green "Clear". At 60 mph a minute is a mile.
    if (fixAgeMs != null && fixAgeMs > Tuning.FIX_STALE_AFTER_MS) {
        return BannerState(
            level = AlertLevel.UNKNOWN,
            headline = "Location is " + describeFixAge(fixAgeMs) + " old",
            detail = "$onDevice \u00b7 waiting for a fresh fix",
            color = Tuning.UnknownBanner,
        )
    }

    if (nearestMeters != null) {
        val near = Units.distance(nearestMeters)
        if (nearestMeters <= Tuning.RED_METERS) {
            return BannerState(
                level = AlertLevel.RED,
                headline = "Camera close \u2014 $near",
                detail = onDevice,
                color = Tuning.RedBanner,
            )
        }
        if (nearestMeters <= Tuning.AMBER_METERS) {
            return BannerState(
                level = AlertLevel.AMBER,
                headline = "Camera nearby \u2014 $near",
                detail = onDevice,
                color = Tuning.AmberBanner,
            )
        }
        return BannerState(
            level = AlertLevel.CLEAR,
            // NOT "Clear". That word is a verdict on the surroundings, and
            // this function only knows about the bundled camera list - which
            // covers mapped, publicly-recorded cameras and nothing else. A
            // green "Clear" beside a police car was the original complaint,
            // and it was accurate about the dataset while being completely
            // wrong about the street.
            headline = "No mapped cameras nearby",
            detail = "$onDevice \u00b7 nearest $near",
            // Neutral, not green. Green reads as reassurance; this is a
            // statement about coverage.
            color = Tuning.UnknownBanner,
        )
    }

    val radius = Units.radius(Tuning.NEAREST_SEARCH_METERS.toDouble())
    return BannerState(
        level = AlertLevel.CLEAR,
        headline = "No mapped cameras nearby",
        detail = "$onDevice \u00b7 none within $radius",
        color = Tuning.UnknownBanner,
    )
}
