package com.katydid.app

/**
 * A different buzz for each kind of thing, so the phone can be understood
 * from a pocket.
 *
 * Three levels of attention:
 *
 *  * **Strong** - a body camera, a holster sensor, a skimmer, recording
 *    glasses, a tracker following you: buzz, and the red banner.
 *  * **Several clues** - its own buzz and its own banner, because it is not
 *    one strong thing but a few weak ones agreeing.
 *  * **Weak** - listed, silent. No buzz at all.
 *
 * The patterns differ in **shape**, not only in strength: a count a person
 * can feel, and a rhythm they can tell apart without looking. Three equal
 * taps is not the same as long-short-short, even though both are three.
 * Every one finishes well inside [LONGEST_MS], because a buzz that outlasts
 * the glance it prompts is just noise.
 */
enum class BuzzPattern(
    /** Shown beside its Play button in Settings. */
    val label: String,
    /** Waveform timings: wait, buzz, wait, buzz... in milliseconds. */
    val timings: LongArray,
    /** Strength per step, matching [timings]. */
    val amplitudes: IntArray,
    /**
     * How serious this is. When two alerts land together only the higher one
     * plays: two buzzes at once are one confusing buzz.
     */
    val rank: Int,
) {
    /** Three firm, even taps. The most serious thing Katydid can hear. */
    BODY_CAMERA(
        label = "Body camera",
        timings = longArrayOf(0, 130, 90, 130, 90, 130),
        amplitudes = intArrayOf(0, 255, 0, 255, 0, 255),
        rank = 100,
    ),

    /** Two long pulses: fewer, but each one longer than a body camera's. */
    HOLSTER_SENSOR(
        label = "Gun holster sensor",
        timings = longArrayOf(0, 320, 140, 320),
        amplitudes = intArrayOf(0, 255, 0, 255),
        rank = 90,
    ),

    /**
     * Five quick taps - a stutter nothing else has.
     *
     * Short-short-long was the first idea and it was wrong: three pulses
     * 110ms from the body camera's three, which a pocket cannot tell apart.
     */
    CARD_SKIMMER(
        // Named for where it can actually come from. The live LE scan cannot
        // hear a Classic serial module at all, so this buzz only ever arrives
        // from a Deep scan, and the list should not imply otherwise.
        label = "Card skimmer (Deep scan)",
        timings = longArrayOf(0, 70, 60, 70, 60, 70, 60, 70, 60, 70),
        amplitudes = intArrayOf(0, 230, 0, 230, 0, 230, 0, 230, 0, 230),
        rank = 80,
    ),

    /** Long, short, short - the mirror of the skimmer, and softer. */
    SEVERAL_CLUES(
        label = "Several clues together",
        timings = longArrayOf(0, 320, 110, 100, 90, 100),
        amplitudes = intArrayOf(0, 200, 0, 160, 0, 160),
        rank = 70,
    ),

    /**
     * Two even medium pulses, sitting between the real red camera alert
     * (410 ms) and the holster sensor (780 ms) with room either side.
     *
     * The first attempt was 440 ms, which is 30 ms from the red pattern the
     * map alert actually fires - indistinguishable in a pocket.
     */
    RECORDING_GLASSES(
        label = "Recording glasses",
        timings = longArrayOf(0, 230, 130, 230),
        amplitudes = intArrayOf(0, 220, 0, 220),
        rank = 60,
    ),

    /**
     * Four light taps: the most pulses, the lightest touch.
     *
     * Labelled "nearby", not "following you": a match is any tag within
     * range, and whether it is travelling with you is a separate judgement
     * that Following makes over time.
     */
    TRACKER(
        label = "Tracker nearby",
        timings = longArrayOf(0, 70, 80, 70, 80, 70, 80, 70),
        amplitudes = intArrayOf(0, 170, 0, 170, 0, 170, 0, 170),
        rank = 50,
    ),

    /**
     * The map's own amber alert - a camera ahead.
     *
     * These two are not invented: they are the exact waveforms
     * [Haptics.pulseFor] fires for AlertLevel.AMBER and AlertLevel.RED, so
     * "Feel each one" plays what really happens rather than an impression
     * of it. A test asserts they stay equal to Tuning.
     */
    CAMERA_AHEAD(
        label = "Camera ahead",
        timings = Tuning.AMBER_PATTERN,
        amplitudes = Tuning.AMBER_AMPLITUDES,
        rank = 20,
    ),

    /** The map's own red alert - a camera close by. */
    CAMERA_CLOSE(
        label = "Camera close",
        timings = Tuning.RED_PATTERN,
        amplitudes = Tuning.RED_AMPLITUDES,
        rank = 30,
    ),
    ;

    /** How long the whole pattern takes, waits included. */
    val durationMs: Long get() = timings.sum()

    /** How many times it actually buzzes. */
    val pulseCount: Int get() = timings.indices.count { it % 2 == 1 }
}

object BuzzPatterns {

    /** No pattern may outlast the glance it prompts. */
    const val LONGEST_MS = 1_500L

    const val FEEL_TITLE = "Feel each one"
    const val FEEL_SUBTITLE =
        "Play each buzz so you can tell them apart from your pocket."

    /**
     * The pattern for a signature family, or null when that family is listed
     * silently. A weak family never buzzes, whatever is heard.
     */
    fun forCategory(category: SignatureCategory?): BuzzPattern? = when (category) {
        SignatureCategory.BODY_CAMERA -> BuzzPattern.BODY_CAMERA
        SignatureCategory.HOLSTER_SENSOR -> BuzzPattern.HOLSTER_SENSOR
        SignatureCategory.CARD_SKIMMER -> BuzzPattern.CARD_SKIMMER
        SignatureCategory.RECORDING_GLASSES -> BuzzPattern.RECORDING_GLASSES
        SignatureCategory.TRACKER -> BuzzPattern.TRACKER
        else -> null
    }

    /** Things heard further apart than this did not land together. */
    const val TOGETHER_MS = 2_000L

    /**
     * Which single pattern to play when more than one thing happens at once.
     * Only the most serious plays; the rest are on screen to be read.
     */
    fun mostSerious(patterns: List<BuzzPattern?>): BuzzPattern? =
        patterns.filterNotNull().maxByOrNull { it.rank }

    /**
     * What to play for something just found.
     *
     * Only things heard within [TOGETHER_MS] of it count as landing with it.
     * Reading every held alert meant a body camera found half a minute ago
     * kept playing its pattern over whatever was found since - so a skimmer
     * twenty seconds later announced itself as a body camera.
     *
     * @param others pattern and the moment it was heard, for everything else
     *   currently held.
     */
    fun playFor(
        justFound: BuzzPattern?,
        others: List<Pair<BuzzPattern, Long>>,
        justFoundAtMs: Long,
    ): BuzzPattern? {
        val together = others
            .filter { (_, seenAt) -> kotlin.math.abs(seenAt - justFoundAtMs) <= TOGETHER_MS }
            .map { (pattern, _) -> pattern }
        return mostSerious(together + justFound)
    }

    /** Every pattern, most serious first, for the Settings list. */
    val inOrder: List<BuzzPattern> get() = BuzzPattern.entries.sortedByDescending { it.rank }
}
