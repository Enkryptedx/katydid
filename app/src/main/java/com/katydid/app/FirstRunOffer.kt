package com.katydid.app

/**
 * The one offer a brand new install makes: the street map for the state the
 * phone is in.
 *
 * Asked **once**. "Not now" is an answer, not a postponement - the question
 * is marked as asked the moment it is shown, so a decline is never
 * re-litigated on the next start. Everything the offer needs is worked out
 * on the phone, from the outlines in the APK; nothing is asked of anything.
 */
object FirstRunOffer {

    /**
     * @param alreadyAsked the stored answer to "have we ever asked?"
     * @param anyStateInstalled a phone that already has a state map needs no offer
     * @param stateCode where the phone believes it is, or null before a fix
     * @param statePublished whether Katydid publishes a map for that state
     */
    fun shouldOffer(
        alreadyAsked: Boolean,
        anyStateInstalled: Boolean,
        stateCode: String?,
        statePublished: Boolean,
    ): Boolean = !alreadyAsked && !anyStateInstalled && stateCode != null && statePublished

    /** "Get the Indiana map (137.7 MB)?" - the size is in the question, not behind it. */
    fun title(stateName: String, sizeBytes: Long): String =
        "Get the $stateName map (${StateMapCatalog.sizeLabel(sizeBytes)})?"

    const val BODY =
        "Katydid can show every street in your state with no internet at all. " +
            "You can get other states later in Settings."
}
