package com.katydid.app

import androidx.compose.ui.graphics.Color

/**
 * The single tuning block for Katydid's proximity behaviour.
 *
 * Every distance threshold, banner colour, network setting and haptic pattern
 * lives here. Nothing elsewhere in the app should hard-code a metre value or a
 * colour — if you want to retune the alert, this is the only file to touch.
 *
 * Note what is deliberately NOT here any more: Overpass. As of Stage 4 the app
 * performs no per-location query of any kind. The only URL it knows is
 * [DATASET_URL], which is byte-identical for every user and carries nothing
 * about where they are. Overpass now lives exclusively in the build-time
 * harvester at `tools/build-camera-dataset/`.
 */
object Tuning {

    // ---- Proximity thresholds (metres to the NEAREST mapped camera) ----
    /** At or inside this distance the banner goes RED. */
    const val RED_METERS = 50.0

    /** At or inside this distance (but outside RED) the banner goes AMBER. */
    const val AMBER_METERS = 200.0

    // ---- Banner colours ----
    val RedBanner = Color(0xFFC62828)
    val AmberBanner = Color(0xFFE08A00)
    val GreenBanner = Color(0xFF1B8E3C)

    /** Neutral grey: used when we genuinely do not know. Never reassuring. */
    val UnknownBanner = Color(0xFF5B6166)
    val BannerText = Color.White

    // ---- Camera marker, drawn deliberately unlike the blue "you" marker ----
    val MarkerHalo = Color(0xFFFFFFFF)
    val MarkerBody = Color(0xFF0F172A)
    val MarkerLens = Color(0xFF22D3EE)
    const val MARKER_HALO_DP = 7.0f
    const val MARKER_BODY_DP = 5.0f
    const val MARKER_LENS_DP = 2.2f

    // ---- On-device dataset ----
    /**
     * The static camera dataset. The same URL for every install, requested
     * with no parameters, no body and no identifying header — so the request
     * reveals nothing beyond "somebody fetched the public dataset".
     *
     * TODO after merge: repoint the branch segment at the repository's default
     * branch once this stage lands, so the URL stops tracking a feature branch.
     */
    const val DATASET_URL =
        "https://raw.githubusercontent.com/Enkryptedx/katydid/stage4-ondevice-data/data/cameras-us.json"

    /** Cached inside app-private storage (`filesDir`), never external storage. */
    const val DATASET_FILENAME = "cameras-us.json"

    /** Re-download once the cached copy is older than this. */
    const val DATASET_MAX_AGE_MS = 7L * 24L * 60L * 60L * 1000L

    /** Refuse an implausibly small body rather than caching an error page. */
    const val DATASET_MIN_BYTES = 2048L

    // ---- Local matching ----
    /**
     * How far out the nearest-camera search looks. Anything beyond this is
     * reported as "no camera nearby" rather than a precise large distance,
     * which keeps the bounding-box prefilter small.
     */
    const val NEAREST_SEARCH_METERS = 5000.0

    /** Cameras drawn on the map around the user. */
    const val MARKER_RADIUS_METERS = 3000.0

    /** Hard cap on markers handed to the overlay, to bound a dense downtown. */
    const val MARKER_LIMIT = 3000

    /** Re-run the local match only after the user has moved this far. */
    const val REMATCH_AFTER_MOVE_METERS = 25.0

    // ---- Network (dataset download only) ----
    const val CONNECT_TIMEOUT_MS = 15_000
    const val READ_TIMEOUT_MS = 60_000

    // ---- Map motion and bounds ----
    const val RECENTER_ZOOM = 17.0
    const val INITIAL_ZOOM = 4.0

    /**
     * One animated move (pan + zoom together) rather than a snap then a pan.
     */
    const val RECENTER_ANIMATION_MS = 900L

    /**
     * Floor the zoom so the viewport can never be wider than one world. Below
     * roughly this level osmdroid would otherwise show stacked copies of the
     * map, which is both confusing and makes camera dots appear to duplicate.
     */
    const val MIN_ZOOM = 3.0

    // ---- Haptics: fired only on escalation, never continuously ----
    /** Entering AMBER: one short pulse. */
    val AMBER_PATTERN = longArrayOf(0L, 60L)
    val AMBER_AMPLITUDES = intArrayOf(0, 110)

    /** Entering RED: a stronger double pulse. */
    val RED_PATTERN = longArrayOf(0L, 140L, 90L, 180L)
    val RED_AMPLITUDES = intArrayOf(0, 255, 0, 255)
}
