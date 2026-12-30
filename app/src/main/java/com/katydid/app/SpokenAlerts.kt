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
