package com.katydid.app

/**
 * The Map's warning for a radio match that is allowed to alert.
 *
 * ## Why this exists
 *
 * A police car sat beside the owner at a light with the Map open and nothing
 * showed. The detection worked - the device was matched, flagged and buzzed -
 * but the buzz was the entire output. The Map, which is the screen you look at
 * while driving, said nothing at all.
 *
 * ## The wording rule
 *
 * "Possible body camera nearby", never "police nearby". The app matched an
 * IEEE registration on a radio advertisement; it did not see a police officer.
 * An Axon camera can sit in a locker, a pawn shop, or a film crew's kit bag,
 * and telling someone the police are beside them on that evidence is both
 * wrong and the kind of wrong that gets people to behave strangely at a
 * traffic stop.
 *
 * Everything here is pure so each rule is reachable in a unit test.
 */
data class RadioAlertBanner(
    val headline: String,
    val detail: String,
    /** The device key, so a tap can open the right row on Scan. */
    val deviceKey: String,
    /** True for the Test alert button's synthetic advertisement. */
    val isTest: Boolean = false,
)

/**
 * How long the banner stays up after the alert fires.
 *
 * At least 30 s, because the alert that prompted it may have happened while
 * the phone was in a cup holder. A banner that vanishes before the driver
 * looks down is the same as no banner.
 */
const val RADIO_ALERT_HOLD_MS: Long = 30_000L

/** Whether an alert raised at [raisedAtElapsed] should still be shown. */
fun radioAlertVisible(
    raisedAtElapsed: Long?,
    nowElapsed: Long,
    holdMs: Long = RADIO_ALERT_HOLD_MS,
): Boolean {
    if (raisedAtElapsed == null) return false
    return nowElapsed - raisedAtElapsed < holdMs
}

/**
 * What to call this match on the Map.
 *
 * Deliberately hedged - "Possible", and the family rather than the operator.
 */
internal fun radioAlertHeadline(match: SignatureMatch?): String = when (match?.category) {
    SignatureCategory.BODY_CAMERA -> "Possible body camera nearby"
    SignatureCategory.RECORDING_GLASSES -> "Possible recording glasses nearby"
    SignatureCategory.CARD_SKIMMER -> "Possible card skimmer nearby"
    SignatureCategory.TRACKER -> "Possible tracker nearby"
    // Any other alerting family, named from its own label rather than guessed.
    else -> match?.label?.let { "Possible $it nearby" } ?: "Possible surveillance device nearby"
}

/** "Strong signal · 4s ago", the two facts a driver can act on. */
internal fun radioAlertDetail(rssi: Int, ageMs: Long): String =
    "${signalWord(rssi)} signal \u00b7 ${agoWord(ageMs)}"

private fun signalWord(rssi: Int): String = when (Closeness.fromRssi(rssi)) {
    Closeness.NEAR -> "Strong"
    Closeness.MEDIUM -> "Medium"
    Closeness.FAR -> "Weak"
}

private fun agoWord(ageMs: Long): String {
    val seconds = (ageMs / 1000L).coerceAtLeast(0L)
    return when {
        seconds < 5L -> "just now"
        seconds < 60L -> "${seconds}s ago"
        else -> "${seconds / 60L} min ago"
    }
}

/**
 * Builds the banner for an alerting device, or null when there is nothing to
 * show.
 *
 * Returns null for a device whose match is not allowed to alert, so an
 * informational family - a shop's label printer, a neighbour's doorbell -
 * can never reach the Map. That decision already lives in
 * [SignatureCategory.alerts] and is not re-litigated here.
 */
fun buildRadioAlertBanner(
    device: DetectedDevice?,
    raisedAtElapsed: Long?,
    nowElapsed: Long,
): RadioAlertBanner? {
    val subject = device ?: return null
    if (subject.match?.mayAlert != true) return null
    if (!radioAlertVisible(raisedAtElapsed, nowElapsed)) return null
    val headline = radioAlertHeadline(subject.match)
    return RadioAlertBanner(
        // A synthetic alert must never be mistaken for a real one. It took
        // the real matcher, the real store and the real buzz to get here, so
        // the ONLY thing distinguishing it on screen is this label.
        headline = if (subject.isTest) "$headline (test)" else headline,
        detail = radioAlertDetail(subject.rssi, nowElapsed - (raisedAtElapsed ?: nowElapsed)),
        deviceKey = subject.key,
        isTest = subject.isTest,
    )
}
