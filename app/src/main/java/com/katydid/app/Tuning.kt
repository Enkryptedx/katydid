package com.katydid.app

import androidx.compose.ui.graphics.Color

/**
 * The single tuning block for Katydid's proximity behaviour.
 *
 * Every distance threshold, banner colour, Overpass budget and haptic pattern
 * lives here. Nothing elsewhere in the app should hard-code a metre value or a
 * colour — if you want to retune the alert, this is the only file to touch.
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

    // ---- Overpass budget: be a good citizen of a free, shared API ----
    /**
     * Tried strictly in order, falling through on any failure. The reference
     * instance (overpass-api.de) answers HTTP 502/504 under load, which is
     * enough to block all camera data on its own, so the mirrors are what
     * actually keep the feed alive.
     *
     * **Only ever add planet-wide instances here.** A regional instance is
     * worse than a dead one: it answers 200 with valid JSON and an empty
     * element list for anywhere outside its extract, which this app would read
     * as "no cameras near you" and show as a green Clear. Measured on
     * 2026-12-20, `overpass.osm.ch` returns `elements: []` for central London
     * while `maps.mail.ru` returns 509 for the same query — so osm.ch is
     * deliberately NOT in this list.
     */
    val OVERPASS_ENDPOINTS = listOf(
        "https://overpass-api.de/api/interpreter",
        "https://overpass.kumi.systems/api/interpreter",
        "https://overpass.private.coffee/api/interpreter",
    )

    /** Short pause before falling through to the next endpoint. */
    const val ENDPOINT_BACKOFF_MS = 400L

    const val SEARCH_RADIUS_METERS = 3000
    const val OVERPASS_TIMEOUT_SECONDS = 25

    /** Hard floor between two Overpass requests, however they were triggered. */
    const val MIN_FETCH_INTERVAL_MS = 30_000L

    /** A routine fix only re-queries once the user has moved this far. */
    const val REFETCH_AFTER_MOVE_METERS = 1000.0

    const val CONNECT_TIMEOUT_MS = 15_000
    const val READ_TIMEOUT_MS = 30_000

    // ---- Map motion and bounds ----
    const val RECENTER_ZOOM = 17.0
    const val INITIAL_ZOOM = 4.0

    /**
     * Floor the zoom so the viewport can never be wider than one world. Below
     * roughly this level osmdroid would otherwise show stacked copies of the
     * map, which is both confusing and makes camera dots appear to duplicate.
     */
    const val MIN_ZOOM = 3.0

    /** One animated move (pan + zoom together) rather than a snap then a pan. */
    const val RECENTER_ANIMATION_MS = 900L

    // ---- Haptics: fired only on escalation, never continuously ----
    /** Entering AMBER: one short pulse. */
    val AMBER_PATTERN = longArrayOf(0L, 60L)
    val AMBER_AMPLITUDES = intArrayOf(0, 110)

    /** Entering RED: a stronger double pulse. */
    val RED_PATTERN = longArrayOf(0L, 140L, 90L, 180L)
    val RED_AMPLITUDES = intArrayOf(0, 255, 0, 255)
}
