package com.katydid.app

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Find direction (sweep) — honest RF direction-finding from a body-shielded turn.
 *
 * ## Why this is allowed to exist next to a screen that refuses to point
 *
 * [LocateDevice] states the constraint this app lives under: a phone's radio
 * measures how *strongly* a broadcast arrives and carries no bearing
 * information at all. One omnidirectional antenna cannot tell you where a
 * signal came from. That has not changed, and nothing in this file reads a
 * bearing out of the radio.
 *
 * What this file does instead is use the one directional instrument the phone
 * genuinely has — its compass — plus the one directional effect that is real
 * and large: **the user's own body**. A human torso is mostly water, and water
 * absorbs 2.4 GHz. Held flat against the chest, the phone has several dB more
 * path loss to anything behind the user than to anything in front of them. So
 * if the user turns a full circle and we record smoothed signal strength
 * against compass heading, the heading at which the signal peaked is roughly
 * the heading at which their body was *not* in the way — which points roughly
 * at the device.
 *
 * The antenna still has no bearing. The *measurement geometry* does, because
 * the user rotated it. That is the entire trick, and it is why this is a
 * general direction rather than a bearing:
 *
 * - the effect is a handful of dB against a signal that swings 10-20 dB from
 *   multipath alone, which is why every sample here is the output of
 *   [ProximitySmoother] rather than a raw RSSI;
 * - a wall, a filing cabinet or a parked car reflects the signal and produces
 *   a peak pointing at the *reflection*, not the device;
 * - a tag that advertises slowly gives few samples per heading bucket, so the
 *   bucket means smear together.
 *
 * Hence the refusals below. This returns one of eight compass words or it
 * returns "cannot tell", and it never returns degrees — see [SweepVerdict].
 *
 * ## Retention
 *
 * Zero, like the rest of the radio code. The bins are doubles in an object
 * owned by the Locate view's composition, they are wiped on every retarget,
 * and nothing here touches a file, a database, SharedPreferences or the log.
 */

/**
 * The eight words this feature is allowed to say.
 *
 * Eight and not sixteen on purpose: a 45-degree sector is about the resolution
 * body-shielding can actually support, and "north-northwest" would dress up
 * the same data as three times more precise than it is.
 */
enum class CompassPoint(val label: String, val spoken: String, val centerDeg: Float) {
    NORTH("N", "north", 0f),
    NORTHEAST("NE", "northeast", 45f),
    EAST("E", "east", 90f),
    SOUTHEAST("SE", "southeast", 135f),
    SOUTH("S", "south", 180f),
    SOUTHWEST("SW", "southwest", 225f),
    WEST("W", "west", 270f),
    NORTHWEST("NW", "northwest", 315f),
}

/** Nearest of the eight points to a bearing in degrees. */
fun compassPointFor(bearingDeg: Float): CompassPoint {
    val normalized = normalizeDeg(bearingDeg)
    // +22.5 so each point owns the 45 degrees centred on it, not the 45
    // degrees starting at it.
    val index = (((normalized + 22.5f) / 45f).toInt()) % 8
    return CompassPoint.entries[index]
}

/** Wraps any angle into 0..360. */
fun normalizeDeg(deg: Float): Float {
    var d = deg % 360f
    if (d < 0f) d += 360f
    return d
}

/** Shortest signed turn from [from] to [to], in -180..180. */
fun shortestTurnDeg(from: Float, to: Float): Float {
    var delta = normalizeDeg(to) - normalizeDeg(from)
    if (delta > 180f) delta -= 360f
    if (delta < -180f) delta += 360f
    return delta
}

/**
 * Compass heading the *screen* is facing, from a sensor rotation matrix.
 *
 * Derived explicitly rather than through [android.hardware.SensorManager.getOrientation]
 * and a remap, because the remap constants encode an assumption about which
 * way the phone is held and getting that assumption wrong is a silent
 * 90-or-180-degree error — the worst possible failure for this feature, since
 * it still produces a confident-looking arrow.
 *
 * [r] is the row-major device-to-world matrix the platform fills in, mapping
 * device coordinates to East/North/Up. Its third column is therefore where the
 * device's +Z axis — the normal pointing out of the screen — lands in world
 * coordinates. With the phone held against the chest, screen facing outward,
 * that axis is the direction the user is facing.
 *
 * Returns null when the phone is too close to flat for the answer to mean
 * anything: as the screen turns to face the sky, its normal turns vertical and
 * its horizontal projection collapses to noise. A null here is what drives the
 * "hold the phone upright" prompt rather than a wrong heading.
 */
fun headingFromRotationMatrix(r: FloatArray): Float? {
    if (r.size < 9) return null
    val east = r[2]
    val north = r[5]
    val up = r[8]
    // How far the screen normal is from horizontal. |up| == 1 is screen
    // straight at the sky or the ground, where there is no heading to read.
    if (abs(up) > SWEEP_FLAT_COS) return null
    if (sqrt(east * east + north * north) < 1e-4f) return null
    return normalizeDeg(Math.toDegrees(atan2(east, north).toDouble()).toFloat())
}

/**
 * Cosine of the tilt past which a heading is refused.
 *
 * 0.906 is cos(25 degrees): the screen normal must sit within 25 degrees of
 * horizontal, which a phone held flat against a chest comfortably satisfies
 * and a phone held flat in a palm does not.
 */
private const val SWEEP_FLAT_COS = 0.906f

/** Where a sweep is in its lifecycle. Drives which card the screen shows. */
enum class SweepPhase {
    /** Not started. The screen shows the "Sweep for direction" button. */
    IDLE,

    /** Instruction card up, waiting for the user to say they are ready. */
    INSTRUCTIONS,

    /** Recording heading/strength pairs while the user turns. */
    SWEEPING,

    /** Finished, with a direction or an honest refusal. */
    RESULT,
}

/**
 * What a finished sweep concluded.
 *
 * Four of the five are refusals, which is the correct ratio for this feature:
 * body-shielding is a few dB of effect on a signal that routinely swings
 * three times that from multipath, so "cannot tell" is the common honest
 * answer and must never be dressed up as a direction.
 */
enum class SweepVerdict {
    /** A heading bucket stood out far enough to name a general direction. */
    DIRECTION,

    /** Signal too weak at every heading for shielding to show up. Get closer. */
    TOO_WEAK,

    /** Signal was about equally strong all the way round. No peak to report. */
    TOO_FLAT,

    /** The user did not turn far enough to have covered the circle. */
    NOT_ENOUGH_TURN,

    /** Nothing was heard at all during the sweep. */
    NO_SIGNAL,
}

/**
 * The outcome of one sweep.
 *
 * [bearingDeg] is kept for drawing the arrow — which must rotate against the
 * live heading so it keeps pointing the same way in the room as the user turns
 * — and is deliberately never formatted into the UI as a number. [point] is
 * what the screen is allowed to say.
 */
data class SweepResult(
    val verdict: SweepVerdict,
    /** Centre of the winning bucket. For the arrow only, never for display. */
    val bearingDeg: Float?,
    val point: CompassPoint?,
    /** How far the peak stood above the typical heading, in dB. */
    val contrastDb: Double,
    /** Smoothed strength at the peak heading. Still not a distance. */
    val peakRssi: Int?,
    val samples: Int,
    /** Fraction of the circle that got at least one reading, 0f..1f. */
    val coverage: Float,
) {
    val hasDirection: Boolean get() = verdict == SweepVerdict.DIRECTION && point != null
}

/**
 * One heading bucket's running mean.
 *
 * A mean rather than a max: the peak of a noisy series is a sample of the
 * noise, and taking it would reliably pick whichever heading happened to
 * catch the biggest multipath spike.
 */
private class SweepBin {
    var sum = 0.0
    var count = 0
    fun add(value: Double) { sum += value; count++ }
    val mean: Double get() = if (count == 0) 0.0 else sum / count
}

/**
 * Accumulates (heading, smoothed strength) pairs through one turn.
 *
 * Fed from the Locate screen's published reading rather than from the scan
 * callback, because the value this wants is specifically the *smoothed* one:
 * raw advertisements are too noisy for a few dB of body shielding to survive
 * bucketing, and [ProximitySmoother] has already done exactly that work.
 *
 * Not thread-safe by design, like the smoother: every caller is on the main
 * thread.
 */
class SweepRecorder(private val binCount: Int = Tuning.SWEEP_BINS) {

    private val bins = Array(binCount) { SweepBin() }
    private var totalSamples = 0
    private var startedElapsed = 0L
    private var lastHeading: Float? = null
    /** Unsigned turn accumulated, for the "keep going" progress hint only. */
    private var turnedDeg = 0f

    /** Clears everything. Called when a sweep starts and when Locate closes. */
    fun reset(nowElapsed: Long = 0L) {
        for (bin in bins) { bin.sum = 0.0; bin.count = 0 }
        totalSamples = 0
        startedElapsed = nowElapsed
        lastHeading = null
        turnedDeg = 0f
    }

    /**
     * Folds in one reading at one heading.
     *
     * [smoothedRssi] must be the smoother's output. A stale reading must not
     * be offered at all — the caller drops those, because binning a value
     * from before the user turned would credit the strength of one heading to
     * another.
     */
    fun offer(headingDeg: Float, smoothedRssi: Double) {
        val heading = normalizeDeg(headingDeg)
        val index = binIndexFor(heading, binCount)
        bins[index].add(smoothedRssi)
        totalSamples++
        lastHeading?.let { previous -> turnedDeg += abs(shortestTurnDeg(previous, heading)) }
        lastHeading = heading
    }

    /** Buckets that have at least one reading, over the total. */
    val coverage: Float
        get() = bins.count { it.count > 0 }.toFloat() / binCount.toFloat()

    /**
     * How far round the user has got, 0f..1f, for the progress ring.
     *
     * Driven by [coverage] rather than by degrees turned, because covering
     * the circle is what the maths actually needs: a user who rocks 90
     * degrees back and forth accumulates plenty of rotation and no new
     * information, and a progress bar fed from that rotation would fill up
     * and then produce a refusal, which reads as the feature breaking.
     */
    val progress: Float get() = coverage.coerceIn(0f, 1f)

    val samples: Int get() = totalSamples

    /** Degrees of turn seen so far, for the hint line only. */
    val turned: Float get() = turnedDeg

    /**
     * True once there is enough of a circle to be worth evaluating.
     *
     * Both halves are required. Coverage alone passes a user who whipped round
     * in two seconds, touching every bucket but leaving one reading in each,
     * where a "bucket mean" is a mean of nothing; the sample floor alone passes
     * someone who stood still and collected two hundred readings on one
     * heading. Neither contains a front-to-back contrast.
     */
    fun sweptEnough(): Boolean =
        coverage >= Tuning.SWEEP_MIN_COVERAGE && totalSamples >= Tuning.SWEEP_MIN_SAMPLES

    /**
     * Reads a direction out of the bins, or refuses.
     *
     * The order of the gates is the order of honesty: nothing heard beats
     * nothing covered beats nothing strong enough beats nothing standing out.
     */
    fun evaluate(): SweepResult {
        val covered = bins.filter { it.count > 0 }
        if (totalSamples == 0 || covered.isEmpty()) {
            return SweepResult(
                verdict = SweepVerdict.NO_SIGNAL,
                bearingDeg = null,
                point = null,
                contrastDb = 0.0,
                peakRssi = null,
                samples = totalSamples,
                coverage = coverage,
            )
        }

        // Smooth across neighbouring buckets before picking a winner. A single
        // hot bucket flanked by two cold ones is noise; a real shielding lobe
        // is wide, because the body blocks a whole rear arc rather than one
        // 22-degree slice. The 1-2-1 kernel wraps around the circle, since
        // bucket 0 and bucket n-1 are neighbours in the room.
        val smoothed = DoubleArray(binCount) { index ->
            val self = bins[index]
            if (self.count == 0) return@DoubleArray Double.NEGATIVE_INFINITY
            val before = bins[(index - 1 + binCount) % binCount]
            val after = bins[(index + 1) % binCount]
            var weight = 2.0
            var total = self.mean * 2.0
            if (before.count > 0) { total += before.mean; weight += 1.0 }
            if (after.count > 0) { total += after.mean; weight += 1.0 }
            total / weight
        }

        var peakIndex = -1
        var peakValue = Double.NEGATIVE_INFINITY
        for (index in 0 until binCount) {
            if (smoothed[index] > peakValue) { peakValue = smoothed[index]; peakIndex = index }
        }
        val usable = smoothed.filter { it != Double.NEGATIVE_INFINITY }.sorted()
        // Contrast against the median rather than the minimum: the weakest
        // bucket of a noisy set is itself a noise sample, so peak-minus-min
        // would clear any threshold on pure jitter and this feature would
        // always claim a direction.
        val median = if (usable.isEmpty()) 0.0 else usable[usable.size / 2]
        val contrast = peakValue - median
        val peakRssi = peakValue.roundToInt()

        // Not enough of the circle seen. Checked after the peak maths so the
        // numbers are still reported, but before any direction is claimed.
        if (!sweptEnough()) {
            return SweepResult(
                verdict = SweepVerdict.NOT_ENOUGH_TURN,
                bearingDeg = null,
                point = null,
                contrastDb = contrast,
                peakRssi = peakRssi,
                samples = totalSamples,
                coverage = coverage,
            )
        }

        // Too weak for shielding to be the thing being measured. Down here the
        // few dB a torso removes is indistinguishable from the radio's own
        // noise floor, and any peak is a coin flip with a compass attached.
        if (peakValue < Tuning.SWEEP_MIN_PEAK_DBM) {
            return SweepResult(
                verdict = SweepVerdict.TOO_WEAK,
                bearingDeg = null,
                point = null,
                contrastDb = contrast,
                peakRssi = peakRssi,
                samples = totalSamples,
                coverage = coverage,
            )
        }

        // Equally strong all the way round: either the device is very close
        // (near field, no shadow), or reflections have filled the room evenly.
        // Both are real situations and neither contains a direction.
        if (contrast < Tuning.SWEEP_MIN_CONTRAST_DB) {
            return SweepResult(
                verdict = SweepVerdict.TOO_FLAT,
                bearingDeg = null,
                point = null,
                contrastDb = contrast,
                peakRssi = peakRssi,
                samples = totalSamples,
                coverage = coverage,
            )
        }

        val bearing = binCenterDeg(peakIndex, binCount)
        return SweepResult(
            verdict = SweepVerdict.DIRECTION,
            bearingDeg = bearing,
            point = compassPointFor(bearing),
            contrastDb = contrast,
            peakRssi = peakRssi,
            samples = totalSamples,
            coverage = coverage,
        )
    }
}

/** Which bucket a heading falls in. */
fun binIndexFor(headingDeg: Float, binCount: Int): Int {
    val width = 360f / binCount
    return ((normalizeDeg(headingDeg) / width).toInt()).coerceIn(0, binCount - 1)
}

/** Centre heading of a bucket, which is the only bearing a sweep ever reports. */
fun binCenterDeg(index: Int, binCount: Int): Float {
    val width = 360f / binCount
    return normalizeDeg(index * width + width / 2f)
}

/**
 * The sentence the result card leads with.
 *
 * Written here rather than in the composable so the wording for every verdict
 * sits in one place and can be read against [SweepVerdict] in a single pass —
 * a refusal that accidentally reads like a direction is the specific failure
 * this feature has to avoid.
 */
fun sweepHeadline(result: SweepResult?): String = when (result?.verdict) {
    null -> "No sweep yet"
    SweepVerdict.DIRECTION -> "Strongest toward the ${result.point?.spoken ?: "—"}"
    SweepVerdict.TOO_WEAK -> "Can't tell a direction yet"
    SweepVerdict.TOO_FLAT -> "Can't tell a direction yet"
    SweepVerdict.NOT_ENOUGH_TURN -> "Didn't get all the way round"
    SweepVerdict.NO_SIGNAL -> "Nothing heard during that turn"
}

/** The explanation under the headline. Says what to do next, every time. */
fun sweepDetail(result: SweepResult?): String = when (result?.verdict) {
    null -> ""
    SweepVerdict.DIRECTION ->
        "Try walking that way and watch the meter. If it cools, sweep again from " +
            "the new spot — a reflection can point you at a wall rather than the device."
    SweepVerdict.TOO_WEAK ->
        "The signal was too weak at every heading for your body to shade it. " +
            "Get closer using the hot/cold meter, then sweep again."
    SweepVerdict.TOO_FLAT ->
        "The signal was about as strong whichever way you faced. That happens when " +
            "the device is very close, or when reflections fill the room evenly. " +
            "Move a few steps and sweep again."
    SweepVerdict.NOT_ENOUGH_TURN ->
        "Only part of the circle got readings. Turn slowly through a full circle, " +
            "keeping the phone flat against your chest."
    SweepVerdict.NO_SIGNAL ->
        "The device didn't advertise at all while you were turning. Wait for the " +
            "meter to pick it up again, then sweep."
}
