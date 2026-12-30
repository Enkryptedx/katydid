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
        label = "Card skimmer",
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

    /** One medium, one short. Two pulses, both shorter than the holster's. */
    RECORDING_GLASSES(
        label = "Recording glasses",
        timings = longArrayOf(0, 220, 130, 90),
        amplitudes = intArrayOf(0, 220, 0, 180),
        rank = 60,
    ),

    /** Four light taps: the most pulses, the lightest touch. */
    TRACKER(
        label = "Tracker following you",
        timings = longArrayOf(0, 70, 80, 70, 80, 70, 80, 70),
        amplitudes = intArrayOf(0, 170, 0, 170, 0, 170, 0, 170),
        rank = 50,
    ),

    /** A single short tap. The quietest thing that buzzes at all. */
    MAPPED_CAMERA(
        label = "Camera on the map",
        timings = longArrayOf(0, 120),
        amplitudes = intArrayOf(0, 150),
        rank = 10,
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

    /**
     * Which single pattern to play when more than one thing happens at once.
     * Only the most serious plays; the rest are on screen to be read.
     */
    fun mostSerious(patterns: List<BuzzPattern?>): BuzzPattern? =
        patterns.filterNotNull().maxByOrNull { it.rank }

    /** Every pattern, most serious first, for the Settings list. */
    val inOrder: List<BuzzPattern> get() = BuzzPattern.entries.sortedByDescending { it.rank }
}
