package com.katydid.app

import kotlin.math.abs

/**
 * How the new map follows the user and turns the road ahead up. Pure, so
 * every branch is tested without a map.
 *
 * ## Following
 *
 * On by default when the map opens with a location. Each fresh fix eases the
 * camera to it, keeping the zoom. A drag, a tap on a camera or a bubble turns
 * following off; the + and - buttons do not (they zoom around the dot). The
 * location button turns it back on. A stale fix is never followed. The state
 * lives in the activity (not the map composable), so switching tabs or the
 * screen going off and on changes nothing.
 *
 * ## Heading up
 *
 * While following and moving, the map turns so the direction of travel is
 * up. The direction is the GPS course, never the compass: only above
 * [MIN_SPEED_MPS] (about 5 mph) with a bearing the fix vouches for. Below that
 * - a red light, a car park - the last heading is held, so the map never
 * spins while stopped. Changes under [WOBBLE_DEG] are ignored; larger ones
 * turn the short way round. North-up is one tap on the compass and a
 * setting; following is unaffected by it.
 */
internal object DriveCamera {

    /** Roughly 5 mph. */
    const val MIN_SPEED_MPS = 2.2f

    /** Heading changes smaller than this are noise, not a turn. */
    const val WOBBLE_DEG = 4.0

    /** How long one eased camera move takes; fixes come about every 2 s. */
    const val EASE_MS = 1500

    /**
     * How far down the screen the user's arrow sits while heading-up: the
     * top padding as a fraction of the map height. 0.40 puts the arrow at
     * 70% of the way down - the lower third - so most of the map is road
     * ahead.
     */
    const val HEADING_UP_TOP_PADDING = 0.40f

    data class Follow(
        /** The camera moves with each fresh fix. */
        val following: Boolean,
        /** The user dragged or tapped a camera; the next fix must not move the map. */
        val userDragged: Boolean,
    ) {
        companion object {
            /** How the map opens: following, nothing dragged yet. */
            val START = Follow(following = true, userDragged = false)
        }
    }

    /** A finger drag, or a tap on a camera / bubble: stop following. */
    fun onUserMoved(s: Follow): Follow = s.copy(following = false, userDragged = true)

    /** + / - : zoom around the dot, following unchanged. */
    fun onZoomButton(s: Follow): Follow = s

    /** The location button: follow again (and re-centre now). */
    fun onLocateTap(s: Follow): Follow = s.copy(following = true, userDragged = false)

    /**
     * May this fix move the camera? Only while following and only if the
     * fix is fresh. A late first fix after a drag never pulls the map away.
     */
    fun mayMove(s: Follow, fixAgeMs: Long, staleAfterMs: Long): Boolean =
        // A negative age is a fix newer than the age clock's last tick (the
        // clock ticks every 5 s): the freshest case there is, not a stale one.
        s.following && fixAgeMs <= staleAfterMs

    // ---- zoom ---------------------------------------------------------------
    //
    // The zoom the user MEANS, kept apart from whatever the camera happens
    // to read mid-animation. Reading map.cameraPosition.zoom for each move
    // froze the zoom part-way when a fix landed during the first 1.5 s ease
    // or during a +/- animation. The intended zoom is set by: the first
    // move (street zoom), the + and - buttons (one step each) and a pinch
    // (whatever the gesture ended at). Every follow move eases to it.

    /** The street zoom the first move and the location button go to, on the MapLibre scale. */
    fun firstZoom(density: Float): Double = MapZoomScale.libreFromOsm(Tuning.RECENTER_ZOOM, density)

    /** + / - : one whole step from the intended zoom, never from a half-animated camera. */
    fun zoomStep(intended: Double, inward: Boolean, min: Double = 0.0, max: Double = 22.0): Double =
        (intended + if (inward) 1.0 else -1.0).coerceIn(min, max)

    // ---- heading ------------------------------------------------------------

    data class Course(
        /** Metres per second from the fix; 0 when unknown. */
        val speedMps: Float,
        /** Degrees clockwise from north, or null when the fix carries none. */
        val bearingDeg: Float?,
        /** The fix says its bearing is usable (Location.hasBearing). */
        val hasBearing: Boolean,
    )

    /**
     * The bearing the map should show after this fix.
     *
     * @param headingUp the setting; false means north-up, always 0.
     * @param held the heading the map shows now (0 at first).
     * @return the new heading, in [0, 360).
     */
    fun headingFor(course: Course, headingUp: Boolean, held: Double): Double {
        if (!headingUp) return 0.0
        val bearing = course.bearingDeg ?: return held
        if (!course.hasBearing) return held
        if (course.speedMps < MIN_SPEED_MPS) return held   // slow or stopped: hold, never spin
        val target = normalize(bearing.toDouble())
        return if (abs(shortestDelta(held, target)) < WOBBLE_DEG) held else target
    }

    /**
     * The course from a fix, using the fix's own bearing when it vouches for
     * one, else the direction from the previous fix to this one - still the
     * GPS track, never the compass. Some chips (and the emulator) report
     * speed without a bearing; two positions a couple of seconds apart give
     * the same answer. Needs at least [MIN_TRACK_METRES] of travel so GPS
     * jitter while parked cannot invent a direction.
     */
    fun courseFrom(
        prevLat: Double?, prevLon: Double?, prevTimeMs: Long?,
        lat: Double, lon: Double, timeMs: Long,
        speedMps: Float, bearingDeg: Float?, hasBearing: Boolean,
        /** Location.bearingAccuracyDegrees when the fix gives one, else null. */
        bearingAccuracyDeg: Float? = null,
    ): Course {
        // A bearing the fix vouches for: present, and not flagged as wide.
        // (The emulator reports hasBearing with 0 degrees and a 30-degree
        // accuracy; a phone driving at speed reports a few degrees.)
        val trusted = hasBearing && bearingDeg != null && (bearingAccuracyDeg == null || bearingAccuracyDeg <= TRUST_BEARING_ACCURACY_DEG)
        if (trusted) return Course(speedMps, bearingDeg, true)
        if (prevLat == null || prevLon == null || prevTimeMs == null) return Course(speedMps, null, false)
        val dt = (timeMs - prevTimeMs) / 1000.0
        if (dt <= 0.0) return Course(speedMps, null, false)
        val dist = metersBetween(prevLat, prevLon, lat, lon)
        if (dist < MIN_TRACK_METRES) return Course(speedMps, null, false)
        val speed = if (speedMps > 0f) speedMps else (dist / dt).toFloat()
        return Course(speed, bearingBetween(prevLat, prevLon, lat, lon).toFloat(), true)
    }

    /** Below this much movement between fixes, no direction is read from them. */
    const val MIN_TRACK_METRES = 8.0

    /** A fix bearing with a wider reported accuracy than this is not trusted; the track is used instead. */
    const val TRUST_BEARING_ACCURACY_DEG = 25f

    /** Initial bearing from one point to another, degrees clockwise from north. */
    fun bearingBetween(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val f1 = Math.toRadians(lat1); val f2 = Math.toRadians(lat2); val dl = Math.toRadians(lon2 - lon1)
        val y = Math.sin(dl) * Math.cos(f2)
        val x = Math.cos(f1) * Math.sin(f2) - Math.sin(f1) * Math.cos(f2) * Math.cos(dl)
        return normalize(Math.toDegrees(Math.atan2(y, x)))
    }

    /** Signed degrees from [from] to [to] the short way round, in (-180, 180]. */
    fun shortestDelta(from: Double, to: Double): Double {
        var d = normalize(to) - normalize(from)
        if (d > 180.0) d -= 360.0
        if (d <= -180.0) d += 360.0
        return d
    }

    fun normalize(deg: Double): Double {
        var d = deg % 360.0
        if (d < 0) d += 360.0
        return d
    }

    /**
     * The bearing value to hand MapLibre so the eased turn goes the short
     * way: MapLibre interpolates numerically, so 350 -> 10 must be given
     * as 350 -> 370. The map normalises on arrival.
     */
    fun easeTargetBearing(current: Double, wanted: Double): Double = current + shortestDelta(current, wanted)

    /** The compass button is shown only while the map is turned. */
    fun compassVisible(heading: Double): Boolean = normalize(heading) != 0.0

    /** The arrow replaces the dot only while heading-up and actually moving. */
    fun showArrow(headingUp: Boolean, following: Boolean, course: Course?): Boolean =
        headingUp && following && course != null && course.hasBearing && course.speedMps >= MIN_SPEED_MPS
}

/**
 * Whether a point is truly on screen when the map is turned.
 *
 * MapLibre's visibleRegion.latLngBounds is the axis-aligned box AROUND the
 * rotated screen - at 45 degrees it is twice the screen's area, so
 * "cameras in view" would count cameras off the corners. The four corners
 * of the real screen make a convex quadrilateral; a point is in view if it
 * is on the same side of all four edges. Degrees are treated as a plane,
 * which is exact enough for a few kilometres on screen.
 */
class ViewQuad(
    private val lats: DoubleArray,
    private val lons: DoubleArray,
) {
    init { require(lats.size == 4 && lons.size == 4) }

    fun contains(lat: Double, lon: Double): Boolean {
        var sign = 0
        for (i in 0 until 4) {
            val j = (i + 1) % 4
            val cross = (lons[j] - lons[i]) * (lat - lats[i]) - (lats[j] - lats[i]) * (lon - lons[i])
            val s = if (cross > 0) 1 else if (cross < 0) -1 else 0
            if (s == 0) continue
            if (sign == 0) sign = s else if (s != sign) return false
        }
        return true
    }

    companion object {
        /** Corners in order around the screen: far-left, far-right, near-right, near-left. */
        fun of(farLeft: Pair<Double, Double>, farRight: Pair<Double, Double>, nearRight: Pair<Double, Double>, nearLeft: Pair<Double, Double>) =
            ViewQuad(
                doubleArrayOf(farLeft.first, farRight.first, nearRight.first, nearLeft.first),
                doubleArrayOf(farLeft.second, farRight.second, nearRight.second, nearLeft.second),
            )
    }
}
