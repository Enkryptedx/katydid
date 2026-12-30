package com.katydid.app

/**
 * What Katydid says out loud, and when it is allowed to.
 *
 * Off until asked for. A phone that speaks without being told to is a phone
 * that tells the room what you are doing, which is the opposite of the point.
 *
 * The rules, all here so they are tested without a voice engine:
 *
 *  * **Off by default.** One switch in Settings, and a button to hear it.
 *  * **Only voices already on the phone.** Nothing is fetched, so nothing
 *    leaves. Where the phone has no offline voice, Settings says so rather
 *    than offering a switch that does nothing.
 *  * **Silent means silent.** Ringer off or Do Not Disturb on, and Katydid
 *    says nothing - the buzz already carries it.
 *  * **Never during Locate.** Same as every other alert.
 *  * **Never more often than the buzz.** Speech is gated on the same decision
 *    that buzzed, so it cannot outpace it, with a floor underneath as a
 *    backstop.
 */
object SpokenAlerts {

    const val TITLE = "Speak alerts"

    const val EXPLANATION =
        "Katydid can say what it found, using a voice already on this phone. " +
            "Nothing is sent anywhere. Off unless you turn it on."

    /** Shown instead of the switch where the phone has no offline voice. */
    const val NO_VOICE =
        "This phone has no offline voice installed, so Katydid cannot speak alerts. " +
            "Installing a voice in Android settings would fix it."

    const val TEST_BUTTON = "Hear it"

    /** Shown while the engine is still starting up. */
    const val CHECKING = "Checking for a voice\u2026"

    /** Said under the switch, so the limits are known before it is turned on. */
    const val QUIET_WHEN =
        "Stays quiet when the phone is on silent, vibrate or Do Not Disturb."

    /** Never speak twice inside this, whatever else happens. */
    const val FLOOR_BETWEEN_MS = 10_000L

    /**
     * The line for each buzz, matching what the banner says. Short on
     * purpose: a sentence read aloud in a hurry is a sentence nobody hears
     * the end of.
     */
    fun lineFor(pattern: BuzzPattern?): String? = when (pattern) {
        BuzzPattern.BODY_CAMERA -> "Possible body camera nearby"
        BuzzPattern.HOLSTER_SENSOR -> "Possible gun holster sensor nearby"
        BuzzPattern.CARD_SKIMMER -> "Possible card skimmer nearby"
        BuzzPattern.SEVERAL_CLUES -> "Possible police vehicle nearby"
        BuzzPattern.RECORDING_GLASSES -> "Possible recording glasses nearby"
        // A match is any tag within range. Whether it is travelling with
        // you is a judgement Following makes over time, not something one
        // advertisement can say.
        BuzzPattern.TRACKER -> "Possible tracker nearby"
        // Map cameras are spoken only on the red alert - the amber one fires
        // often enough that speaking it would be chatter.
        BuzzPattern.CAMERA_CLOSE -> "Camera close by"
        BuzzPattern.CAMERA_AHEAD -> null
        null -> null
    }

    /** What the test button says, so a person knows what to expect. */
    val testLine: String get() = lineFor(BuzzPattern.BODY_CAMERA)!!

    /**
     * What the platform knows about one installed voice, reduced to the
     * three things that decide whether Katydid may use it.
     */
    data class VoiceChoice(
        val name: String,
        /** The voice's language tag, such as "en" or "en-US". */
        val language: String,
        /** True when speaking it would reach the network. */
        val networkRequired: Boolean,
        /** True when the platform lists it but has not downloaded it. */
        val notInstalled: Boolean,
    )

    /**
     * Picks a voice that can speak with no network at all.
     *
     * Knowing an offline voice exists is not the same as using one: the
     * engine's default may well be a network voice, so one has to be chosen
     * and set explicitly. Preference order is the user's exact language, then
     * the same language in another region, then any offline voice at all -
     * a voice in the wrong accent is better than silence.
     *
     * Returns null when every candidate needs the network or has not been
     * downloaded, which is the case Settings reports rather than hides.
     */
    fun chooseVoice(candidates: List<VoiceChoice>, language: String): VoiceChoice? {
        // The lines are written in English, so the voice has to be English.
        // A French voice reading "Possible body camera nearby" is worse than
        // saying nothing at all.
        val usable = candidates
            .filter { !it.networkRequired && !it.notInstalled }
            .filter { it.language.lowercase().startsWith(ENGLISH) }
        if (usable.isEmpty()) return null
        val wanted = language.lowercase()
        return usable.firstOrNull { it.language.lowercase() == wanted }
            ?: usable.firstOrNull { it.language.lowercase().startsWith(US_ENGLISH) }
            ?: usable.first()
    }

    private const val ENGLISH = "en"
    private const val US_ENGLISH = "en-us"

    /**
     * @param buzzed whether this same event buzzed. Speech follows the buzz
     *   and never leads it.
     * @param lastSpokenMs when Katydid last spoke, or null.
     */
    fun maySpeak(
        enabled: Boolean,
        hasOfflineVoice: Boolean,
        silentOrDoNotDisturb: Boolean,
        locateOpen: Boolean,
        buzzed: Boolean,
        nowMs: Long,
        lastSpokenMs: Long?,
    ): Boolean = when {
        !enabled -> false
        !hasOfflineVoice -> false
        silentOrDoNotDisturb -> false
        locateOpen -> false
        !buzzed -> false
        lastSpokenMs != null && nowMs - lastSpokenMs < FLOOR_BETWEEN_MS -> false
        else -> true
    }
}
