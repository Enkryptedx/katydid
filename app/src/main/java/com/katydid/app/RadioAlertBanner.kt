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
    /**
     * How many OTHER alerts are active behind this one.
     *
     * Shown as "+1 more" so a second device is never silently hidden. One
     * slot used to hold one device, which meant a passing tracker could
     * replace a body camera outright - the louder warning evicted by the
     * quieter one, with nothing on screen to say it had happened.
     */
    val othersCount: Int = 0,
)

/**
 * How long the banner stays up after the device was LAST HEARD.
 *
 * Measured from the last advertisement, not from the first alert. Measuring
 * from the first alert meant the warning expired 30 s later even with the
 * device still sitting beside you transmitting - which is precisely the
 * situation the banner exists for. A police car at a long light outlasts 30
 * seconds easily.
 *
 * 30 s of grace after it goes quiet, because the alert may have fired while
 * the phone was in a cup holder: a banner that vanishes before the driver
 * looks down is the same as no banner.
 *
 * It also absorbs the duty cycle. The scan rests for 7 s in every 15, and no
 * advertisements arrive during the rest - so anything shorter than that gap
 * would make the banner flicker in time with the scan window.
 */
const val RADIO_ALERT_HOLD_MS: Long = 30_000L

/**
 * Whether a device last heard at [lastHeardElapsed] should still be warned
 * about.
 *
 * While the device keeps advertising, [lastHeardElapsed] keeps advancing and
 * this keeps returning true - so the banner stays up for as long as the thing
 * is actually there.
 */
fun radioAlertVisible(
    lastHeardElapsed: Long?,
    nowElapsed: Long,
    holdMs: Long = RADIO_ALERT_HOLD_MS,
): Boolean {
    if (lastHeardElapsed == null) return false
    return nowElapsed - lastHeardElapsed < holdMs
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

/** "Strong signal · heard just now", the two facts a driver can act on. */
internal fun radioAlertDetail(rssi: Int, ageMs: Long): String =
    "${signalWord(rssi)} signal \u00b7 heard ${agoWord(ageMs)}"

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
 * Picks which active alert the Map shows, and counts the rest.
 *
 * ## Order
 *
 * REAL BEFORE TEST, first and absolutely. The Test alert button's synthetic
 * advertisement is built at a fixed -55 dBm, which is a stronger reading than
 * most genuine detections ever produce - so while signal strength was the
 * tie-break within a family, a tapped test could and did outrank a real body
 * camera across the room and take the banner off it. A synthetic alert the
 * user caused themselves must never displace a fact about the world.
 *
 * Then body cameras - a body camera beside you is the thing this app exists to
 * tell you about, and it must not be pushed aside by a louder tile tracker in
 * someone's bag. Within a family, the strongest signal wins, because that is
 * the nearest one.
 *
 * ## Why a list at all
 *
 * The Map used to hold a single device. The second alert simply overwrote the
 * first, so a tracker arriving after a body camera replaced it and the more
 * serious warning vanished without trace.
 */
/**
 * Picks the devices that may take part as clues, from EVERY matched device
 * on both radios.
 *
 * This is a plain function on purpose. The first hookup passed the alert
 * list, which holds only devices whose match may alert - and every anchor a
 * valid combination needs (vehicle router, public-safety radio, speed radar,
 * ELSAG) has alerts = false. No anchor could ever reach the rules, so the
 * banner could never appear, and no rules test could have caught it.
 *
 * Left out: test advertisements, anything claimed as the user's own or
 * snoozed, and any family switched off in the filters - a family the user has
 * turned off is not a clue.
 */
internal fun policeVehicleCandidates(
    bluetooth: List<DetectedDevice>,
    wifi: List<DetectedDevice>,
    enabledCategories: Set<SignatureCategory>,
    suppressed: (String) -> Boolean,
): List<PoliceVehicleClues.Clue> = (bluetooth + wifi)
    .distinctBy { it.key }
    .mapNotNull { device ->
        val match = device.match ?: return@mapNotNull null
        val category = match.category ?: return@mapNotNull null
        if (device.isTest) return@mapNotNull null
        if (suppressed(device.key)) return@mapNotNull null
        if (category !in enabledCategories) return@mapNotNull null
        PoliceVehicleClues.Clue(
            deviceKey = device.key,
            maker = match.maker,
            category = category,
            label = match.label,
            seenAtMs = device.lastSeenElapsed,
            weak = !category.alerts || match.tier == ConfidenceTier.WEAK,
        )
    }

fun selectRadioAlert(
    devices: List<DetectedDevice>,
    nowElapsed: Long,
): RadioAlertBanner? {
    val active = devices.filter { candidate ->
        candidate.match?.mayAlert == true &&
            radioAlertVisible(candidate.lastSeenElapsed, nowElapsed)
    }
    if (active.isEmpty()) return null
    val chosen = active.sortedWith(
        // Real first, then body cameras, then the strongest.
        compareByDescending<DetectedDevice> { !it.isTest }
            .thenByDescending { it.match?.category == SignatureCategory.BODY_CAMERA }
            .thenByDescending { it.rssi },
    ).first()
    val banner = buildRadioAlertBanner(chosen, nowElapsed) ?: return null
    // "+N more" counts REAL devices only, and never the one on screen.
    //
    // A test must not inflate that number: "+1 more" is read as another thing
    // out there in the street, and sending someone looking for a device that
    // exists only because they pressed a button is the same lie as the banner
    // itself being fake. Counted by identity rather than by subtracting one,
    // so whichever device was chosen it is excluded exactly once.
    val others = active.count { !it.isTest && it.key != chosen.key }
    return banner.copy(othersCount = others)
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
    nowElapsed: Long,
): RadioAlertBanner? {
    val subject = device ?: return null
    if (subject.match?.mayAlert != true) return null
    // Measured from the LAST sighting, so a device still in range keeps the
    // warning up instead of having it time out from under the driver.
    if (!radioAlertVisible(subject.lastSeenElapsed, nowElapsed)) return null
    val headline = radioAlertHeadline(subject.match)
    return RadioAlertBanner(
        // A synthetic alert must never be mistaken for a real one. It took
        // the real matcher, the real store and the real buzz to get here, so
        // the ONLY thing distinguishing it on screen is this label.
        // One rule for the suffix, shared with Scan's card and summary. The
        // Map used to be the ONLY screen that said "(test)", which is how a
        // synthetic Axon sighting came to sit on Scan looking exactly like a
        // real body camera.
        headline = TestDevicePolicy.label(headline, subject.isTest),
        // Both facts come from the LIVE record, so the signal and the age
        // move as the device is re-heard rather than freezing at the moment
        // the alert fired.
        detail = radioAlertDetail(subject.rssi, nowElapsed - subject.lastSeenElapsed),
        deviceKey = subject.key,
        isTest = subject.isTest,
    )
}

/** The detail line with the "+N more" suffix, when there are others. */
fun RadioAlertBanner.detailWithOthers(): String = when {
    othersCount <= 0 -> detail
    othersCount == 1 -> "$detail \u00b7 +1 more"
    else -> "$detail \u00b7 +$othersCount more"
}
