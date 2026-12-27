package com.katydid.app

import android.os.SystemClock

/**
 * "Which of these identical signals is mine?"
 *
 * A crowded room produces a list of a dozen rows all reading
 * "Apple Find My tag", and nothing in any advertisement distinguishes the one
 * in your own pocket. Labels cannot answer it, because every one of those
 * devices is honestly reporting the same thing.
 *
 * Movement can. The user holds their device against the phone, then carries it
 * away, and the signal that *follows the move* is the device. This class does
 * that correlation and nothing else.
 *
 * ## Why this is best-effort, stated up front
 *
 * RSSI swings 10-20 dB from multipath, body blocking and orientation alone, so
 * a single device's signal is noisy enough to fake a small move. The guards
 * against reading that noise as an answer are:
 *
 * - a device must get genuinely strong while held ([Tuning.IDENTIFY_HOLD_MIN_DBM]),
 * - it must then fall by more than the wobble ([Tuning.IDENTIFY_MIN_DROP_DB]),
 * - and it must beat the runner-up by a clear margin ([Tuning.IDENTIFY_MARGIN_DB]),
 * - with enough advertisements in **both** phases to have a trend at all
 *   ([Tuning.IDENTIFY_MIN_SAMPLES]).
 *
 * When those are not all satisfied the answer is [IdentifyOutcome.Ambiguous].
 * **It never picks the best of a bad field.** Two devices that both faded a
 * similar amount are not distinguishable by this method, and saying so is the
 * only honest output - a coin flip presented as an identification is exactly
 * the failure that would make the whole feature untrustworthy.
 *
 * ## Bluetooth only
 *
 * Android throttles WiFi scans to roughly one per 30 seconds in the
 * foreground, so a WiFi device cannot produce two samples inside a phase, let
 * alone a trend across two. Offering it would be a control that silently never
 * works, so WiFi sightings are refused here and the UI says why.
 */
class IdentifyCorrelator {

    /** Per-device smoothing, reusing the Locate meter's own smoother. */
    private val smoothers = HashMap<String, ProximitySmoother>()

    /** Smoothed dBm at the end of the hold phase, per device. */
    private val holdRssi = HashMap<String, Int>()

    /** Advertisement counts per phase, so a device heard twice is not judged. */
    private val holdSamples = HashMap<String, Int>()
    private val awaySamples = HashMap<String, Int>()

    /** Last label seen for a device, for the result card. */
    private val labels = HashMap<String, String>()
    private val devices = HashMap<String, DetectedDevice>()

    private var phase: IdentifyPhase = IdentifyPhase.IDLE

    /** Devices heard in the current phase, for the live "heard N" counter. */
    val heardInPhase: Int
        get() = when (phase) {
            IdentifyPhase.HOLD -> holdSamples.size
            IdentifyPhase.AWAY -> awaySamples.size
            else -> 0
        }

    fun reset() {
        smoothers.clear()
        holdRssi.clear()
        holdSamples.clear()
        awaySamples.clear()
        labels.clear()
        devices.clear()
        phase = IdentifyPhase.IDLE
    }

    fun beginHold() {
        reset()
        phase = IdentifyPhase.HOLD
    }

    /**
     * Ends phase 1 and snapshots each device's smoothed level.
     *
     * The smoothers are deliberately NOT reset: the away phase measures a fall
     * from this point, and restarting the averages would throw away the very
     * baseline being compared against.
     */
    fun beginAway(nowElapsed: Long = SystemClock.elapsedRealtime()) {
        for ((key, smoother) in smoothers) {
            smoother.read(nowElapsed)?.let { holdRssi[key] = it.smoothedRssi }
        }
        phase = IdentifyPhase.AWAY
    }

    /**
     * Folds in one sighting.
     *
     * WiFi is refused rather than silently averaged - see the class note.
     */
    fun offer(device: DetectedDevice, nowElapsed: Long = SystemClock.elapsedRealtime()) {
        if (device.kind != RadioKind.BLUETOOTH) return
        if (phase != IdentifyPhase.HOLD && phase != IdentifyPhase.AWAY) return

        val smoother = smoothers.getOrPut(device.key) {
            ProximitySmoother().apply { retarget(device.key) }
        }
        smoother.offer(device, nowElapsed)

        when (phase) {
            IdentifyPhase.HOLD -> holdSamples[device.key] = (holdSamples[device.key] ?: 0) + 1
            IdentifyPhase.AWAY -> awaySamples[device.key] = (awaySamples[device.key] ?: 0) + 1
            else -> Unit
        }
        device.match?.label?.let { labels[device.key] = it }
        devices[device.key] = device
    }

    /**
     * Decides, at the end of phase 2.
     *
     * Returns [IdentifyOutcome.Ambiguous] rather than a best guess whenever any
     * guard fails.
     */
    fun conclude(nowElapsed: Long = SystemClock.elapsedRealtime()): IdentifyOutcome {
        phase = IdentifyPhase.IDLE

        if (smoothers.isEmpty()) {
            return IdentifyOutcome.Ambiguous(
                "No Bluetooth devices were heard at all. Check Bluetooth is on, " +
                    "then try again.",
            )
        }

        // Score every device that was heard enough in both phases.
        val scored = ArrayList<IdentifyCandidate>()
        for ((key, smoother) in smoothers) {
            val held = holdRssi[key] ?: continue
            val now = smoother.read(nowElapsed)?.smoothedRssi ?: continue
            val holdCount = holdSamples[key] ?: 0
            val awayCount = awaySamples[key] ?: 0
            if (holdCount < Tuning.IDENTIFY_MIN_SAMPLES) continue
            if (awayCount < Tuning.IDENTIFY_MIN_SAMPLES) continue
            scored += IdentifyCandidate(
                key = key,
                label = labels[key] ?: "Unrecognised device",
                device = devices[key],
                holdRssi = held,
                awayRssi = now,
                dropDb = held - now,
            )
        }

        if (scored.isEmpty()) {
            return IdentifyOutcome.Ambiguous(
                "Nothing was heard consistently enough in both steps to judge. " +
                    "Try again and keep the device still against the phone for the " +
                    "first step.",
            )
        }

        // Must have been genuinely close in phase 1. This is what stops a
        // distant device winning on a lucky fade.
        val wasClose = scored.filter { it.holdRssi >= Tuning.IDENTIFY_HOLD_MIN_DBM }
        if (wasClose.isEmpty()) {
            return IdentifyOutcome.Ambiguous(
                "Nothing got strong enough while held against the phone. Hold your " +
                    "device touching the back of the phone and try again.",
            )
        }

        // Must have actually fallen.
        val dropped = wasClose.filter { it.dropDb >= Tuning.IDENTIFY_MIN_DROP_DB }
            .sortedByDescending { it.dropDb }
        if (dropped.isEmpty()) {
            return IdentifyOutcome.Ambiguous(
                "No signal dropped clearly when you moved away. Try again and carry " +
                    "the device further - across the room, or around a corner.",
            )
        }

        // And must beat the runner-up. THE anti-guess rule.
        val best = dropped[0]
        val runnerUp = dropped.getOrNull(1)
        val margin = runnerUp?.let { best.dropDb - it.dropDb }
        if (runnerUp != null && margin != null && margin < Tuning.IDENTIFY_MARGIN_DB) {
            return IdentifyOutcome.Ambiguous(
                "Couldn't single one out - ${dropped.size} signals faded by a similar " +
                    "amount, so picking one would be a guess. Try again, move it " +
                    "further, or step somewhere with fewer signals.",
            )
        }

        return IdentifyOutcome.Identified(
            candidate = best,
            marginDb = margin,
            consideredCount = scored.size,
        )
    }
}

/** Which step the wizard is on. */
enum class IdentifyPhase { IDLE, HOLD, AWAY, RESULT }

/** One device's behaviour across the two phases. */
data class IdentifyCandidate(
    val key: String,
    val label: String,
    /** Null if the device stopped being heard before the end. */
    val device: DetectedDevice?,
    val holdRssi: Int,
    val awayRssi: Int,
    val dropDb: Int,
)

/** The result of one run. */
sealed interface IdentifyOutcome {
    /**
     * One device correlated with the move, by a clear margin.
     *
     * [marginDb] is null when it was the only candidate that qualified, which
     * is a stronger result than a narrow win, not a weaker one.
     */
    data class Identified(
        val candidate: IdentifyCandidate,
        val marginDb: Int?,
        val consideredCount: Int,
    ) : IdentifyOutcome

    /** Could not single one out. Carries the reason, which the UI shows. */
    data class Ambiguous(val reason: String) : IdentifyOutcome
}

/**
 * The caveat shown on every successful identification.
 *
 * Find My and most modern trackers rotate their advertised address, so the
 * thing just identified is an *address*, not a permanent identity. Once it
 * rotates, the match - and any name attached to it - stops pointing at the
 * device. Saying this once, plainly, on the result is the difference between a
 * useful tool and one that quietly lies a few hours later.
 */
const val IDENTIFY_ROTATION_NOTE: String =
    "Heads up: many trackers rotate their Bluetooth address every few minutes " +
        "to hours. This identification \u2014 and any name you give it \u2014 is tied to " +
        "the current address, so it can detach later and the device will " +
        "reappear as a new unrecognised row."
