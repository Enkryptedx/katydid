package com.katydid.app

import kotlin.math.exp
import kotlin.math.roundToInt

/**
 * Home-in Locate mode — the model behind the hot/cold meter.
 *
 * ## The honest constraint, stated once, in code
 *
 * A phone's Bluetooth and WiFi radios can measure how *strong* a broadcast
 * arrives (RSSI). They cannot measure where it arrived *from*. A single
 * omnidirectional antenna has no bearing information to give, and nothing in
 * this file — or anywhere else in the app — attempts to invent one.
 *
 * So this is a "getting warmer / getting colder" tool. It answers "am I closer
 * than I was a moment ago?" and nothing else. There is deliberately:
 *
 * - no compass, no bearing, no arrow pointing anywhere;
 * - no conversion of RSSI to metres;
 * - no plotting of the device at a point on the map.
 *
 * ## Why the smoothing exists
 *
 * Raw RSSI is extremely noisy. Consecutive advertisements from a stationary
 * device, read by a stationary phone, routinely differ by 5-10 dB from
 * nothing but multipath. A meter driven by raw samples jitters so hard that
 * the one thing that matters — the direction of travel — is invisible.
 *
 * Two exponential moving averages run over the same sample stream:
 *
 * - a **fast** one (~1s) is the meter. Stable enough to read while walking,
 *   quick enough to answer a step forward.
 * - a **slow** one (~4.5s) is the baseline the trend compares against.
 *
 * Warmer / colder is then the gap between them. When the fast average has
 * pulled above the slow one, recent samples are stronger than the recent past
 * — the user is closing in. That comparison is far more robust than
 * differencing raw samples, and it degrades honestly: when the two sit within
 * the noise band of each other, the answer is "holding", not a coin flip.
 *
 * ## Retention
 *
 * Zero, exactly as the rest of the radio code. These averages are plain
 * doubles in an object owned by the Locate view's composition. Nothing here
 * is written to a file, a database, SharedPreferences or the log, and the
 * whole thing is reset the moment the view closes.
 */

/** Which way the signal has moved, over the last few seconds. */
enum class ProximityTrend(val label: String, val glyph: String) {
    /** The fast average has pulled above the baseline: closing in. */
    WARMER("Warmer", "▲"),

    /** The fast average has fallen below it: moving away. */
    COLDER("Colder", "▼"),

    /** Inside the noise band — a real answer, not a failure to decide. */
    HOLDING("Holding steady", "■"),

    /** Not enough readings yet to claim a direction of travel. */
    SETTLING("Settling…", "·"),
}

/**
 * The device the user asked to find.
 *
 * Captured once, when Locate opens, and never revised. Holding the identity
 * separately from the live reading is what lets the screen keep saying *what*
 * it is looking for after the signal drops out — a blank screen at the moment
 * the device goes quiet would be the least useful possible behaviour.
 *
 * [key] is the same in-memory address key the scanners use. It is never
 * written anywhere and never shown in full; [shortId] is what the UI renders.
 */
data class LocateTarget(
    val key: String,
    val kind: RadioKind,
    val label: String,
    val name: String?,
    val shortId: String,
    val flagged: Boolean,
    val matchEvidence: String?,
    val bestEffort: Boolean,
) {
    val radioLabel: String get() = when (kind) {
        RadioKind.BLUETOOTH -> "Bluetooth"
        RadioKind.WIFI -> "WiFi"
    }

    companion object {
        fun of(device: DetectedDevice): LocateTarget = LocateTarget(
            key = device.key,
            kind = device.kind,
            label = device.match?.label ?: unknownLabelFor(device.kind),
            name = device.name,
            shortId = device.shortId,
            flagged = device.match?.surveillance == true,
            matchEvidence = device.match?.evidence,
            bestEffort = device.match?.bestEffort == true,
        )
    }
}

/**
 * One published reading of the meter.
 *
 * [level] is the only number the UI draws, and it is a *fill fraction*, not a
 * measurement: 0f at the floor of the usable range, 1f at the ceiling. It is
 * deliberately not a percentage of anything, because there is nothing it could
 * honestly be a percentage of.
 */
data class LocateReading(
    val key: String,
    /** Smoothed RSSI in dBm, for the details line. Still not a distance. */
    val smoothedRssi: Int,
    /** 0f (cold) to 1f (hot) meter fill. */
    val level: Float,
    /** Near / Medium / Far, taken from the smoothed value rather than a raw one. */
    val closeness: Closeness,
    val trend: ProximityTrend,
    /** How long since a real advertisement arrived. */
    val sinceLastSeenMs: Long,
    /** Sightings folded in so far. */
    val samples: Int,
) {
    /**
     * True once the reading is too old to stand behind.
     *
     * The meter is frozen rather than zeroed when this trips: dropping the
     * bar to the floor would read as "the device moved far away", when what
     * actually happened is that we stopped hearing it.
     */
    val stale: Boolean get() = sinceLastSeenMs > Tuning.LOCATE_STALE_MS

    /**
     * Staleness judged against the radio that produced the reading.
     *
     * The flat [stale] above is a BLE assumption. A WiFi target is scanned on
     * the platform's own throttle - roughly every
     * [Tuning.LOCATE_WIFI_SCAN_INTERVAL_MS] - so measuring it against a
     * six-second timeout reports "signal lost" for almost the whole gap
     * between two perfectly good scans. Callers that know the radio should
     * use this instead.
     */
    fun staleFor(kind: RadioKind): Boolean = sinceLastSeenMs > when (kind) {
        RadioKind.WIFI -> Tuning.LOCATE_STALE_WIFI_MS
        RadioKind.BLUETOOTH -> Tuning.LOCATE_STALE_MS
    }
}

/**
 * The two-average smoother, fed by every advertisement as it arrives.
 *
 * Deliberately fed from the scan callback rather than from the throttled UI
 * list: the list publishes the *latest* sighting a few times a second, which
 * throws away most of a BLE device's advertisements. The averages want every
 * sample they can get — that is what makes them stable.
 *
 * Not thread-safe by design: every caller hops to the main thread first (the
 * Bluetooth scanner posts there, the WiFi receiver already runs there), which
 * is cheaper and easier to reason about than a lock on a hot path.
 */
class ProximitySmoother {

    private var fast = 0.0
    private var slow = 0.0
    private var samples = 0
    private var lastSampleElapsed = 0L
    private var key: String? = null

    /** Points the smoother at a device, discarding everything it held. */
    fun retarget(newKey: String?) {
        key = newKey
        fast = 0.0
        slow = 0.0
        samples = 0
        lastSampleElapsed = 0L
    }

    /**
     * Folds in a sighting, if it is the device being located.
     *
     * Ignoring everything else here rather than at the call site keeps the
     * scan loops from needing to know anything about Locate mode.
     */
    fun offer(device: DetectedDevice, nowElapsed: Long) {
        if (device.key != key) return
        if (samples == 0) {
            fast = device.rssi.toDouble()
            slow = fast
        } else {
            // A sample is weighted by how long it has been since the last one,
            // so the averages behave the same whether advertisements arrive ten
            // times a second or once. The cap is what keeps the trend usable on
            // a slow radio: past it, two samples 30 seconds apart are treated
            // as two consecutive observations rather than as one long gap that
            // would snap both averages to the same new value and leave nothing
            // to compare. Without it, WiFi could only ever report "holding".
            val gap = (nowElapsed - lastSampleElapsed)
                .coerceAtLeast(1L)
                .toDouble()
                .coerceAtMost(Tuning.LOCATE_ALPHA_CAP_MS)
            fast += (device.rssi - fast) * alphaFor(gap, Tuning.LOCATE_FAST_TAU_MS)
            slow += (device.rssi - slow) * alphaFor(gap, Tuning.LOCATE_SLOW_TAU_MS)
        }
        samples++
        lastSampleElapsed = nowElapsed
    }

    /** The current reading, or null before the first sighting. */
    fun read(nowElapsed: Long): LocateReading? {
        val target = key ?: return null
        if (samples == 0) return null
        val age = nowElapsed - lastSampleElapsed
        val smoothed = fast.roundToInt()
        return LocateReading(
            key = target,
            smoothedRssi = smoothed,
            level = meterLevel(fast),
            closeness = Closeness.fromRssi(smoothed),
            trend = trendOf(age),
            sinceLastSeenMs = age,
            samples = samples,
        )
    }

    /**
     * Warmer / colder from the gap between the two averages.
     *
     * A stale reading reports [ProximityTrend.SETTLING] rather than the last
     * trend it saw: once the device has gone quiet, "warmer" would be a claim
     * about the present made from the past.
     */
    private fun trendOf(ageMs: Long): ProximityTrend {
        if (samples < Tuning.LOCATE_TREND_MIN_SAMPLES) return ProximityTrend.SETTLING
        if (ageMs > Tuning.LOCATE_STALE_MS) return ProximityTrend.SETTLING
        val delta = fast - slow
        return when {
            delta >= Tuning.LOCATE_TREND_DB -> ProximityTrend.WARMER
            delta <= -Tuning.LOCATE_TREND_DB -> ProximityTrend.COLDER
            else -> ProximityTrend.HOLDING
        }
    }

    private companion object {
        /**
         * Standard discrete-time EMA weight for a given gap and time constant.
         * Expressed this way rather than as a fixed per-sample alpha so the
         * averages mean the same thing at any sample rate.
         */
        fun alphaFor(gapMs: Double, tauMs: Double): Double = 1.0 - exp(-gapMs / tauMs)
    }
}

/**
 * Smoothed RSSI to a 0f..1f fill.
 *
 * Linear in dBm between a floor and a ceiling, clamped at both ends. Linear
 * is the right choice *because* it is not trying to be distance: a log-law
 * conversion would look more scientific while being just as wrong, since the
 * path loss exponent indoors is unknown and the transmit power is unknown too.
 */
fun meterLevel(smoothedRssi: Double): Float {
    val floor = Tuning.LOCATE_METER_FLOOR_DBM.toDouble()
    val ceiling = Tuning.LOCATE_METER_CEILING_DBM.toDouble()
    val span = (ceiling - floor).coerceAtLeast(1.0)
    return ((smoothedRssi - floor) / span).coerceIn(0.0, 1.0).toFloat()
}

/**
 * Haptic pacing: faster pulses as the signal gets stronger.
 *
 * The hot/cold game, so the user can home in with the phone in a pocket or at
 * their side instead of walking into traffic reading a meter.
 */
fun locateTickIntervalMs(level: Float): Long {
    val slowest = Tuning.LOCATE_HAPTIC_SLOWEST_MS.toDouble()
    val fastest = Tuning.LOCATE_HAPTIC_FASTEST_MS.toDouble()
    val clamped = level.coerceIn(0f, 1f).toDouble()
    val paced = (slowest - (slowest - fastest) * clamped).roundToInt().toLong()
    // Hard floor the pacing curve cannot undercut. At close range the curve
    // alone runs into a continuous rattle, which stops being information and
    // becomes something the user silences by pocketing the phone.
    return paced.coerceAtLeast(Tuning.LOCATE_HAPTIC_MIN_GAP_MS)
}
