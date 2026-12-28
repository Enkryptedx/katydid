package com.katydid.app

/**
 * Which flagged devices the user has asked to be told about.
 *
 * ## Why this exists at all
 *
 * Scan and the Map were filtering the same list in two different places, with
 * two different sets of rules, and nothing anywhere said they had to agree.
 *
 * Scan dropped anything outside the user's enabled categories, anything they
 * had claimed with "This one's mine", and anything they had snoozed. The Map
 * banner read `radio.flagged` directly and applied none of that. The result
 * was a screen-by-screen lottery:
 *
 * - A separated Apple tag, whose match had no category at all, was dropped by
 *   Scan's category filter and warned about by the Map. That is the reported
 *   bug, and the missing category is fixed in [Signatures] - but the fact that
 *   ONE field could make two screens disagree this badly is the real defect.
 * - Turning a family off still left its banner on the Map.
 * - Marking a device as your own, or snoozing it, silenced Scan and the
 *   Following verdict and left the Map warning about your own earbuds.
 *
 * So the decision lives here, once, as a pure function, and both screens call
 * it. Two screens cannot disagree about a question only one function answers.
 *
 * ## What this is NOT
 *
 * It is not the detection, and it is not a cover-up. The radio engine's own
 * flagging is untouched: [RadioScanState.flagged] still says exactly what it
 * always said, the device is still in the full device list, still has its card,
 * and a tracker is still counted in the Following screen's own evidence. This
 * only answers "should the user be warned about this right now", which is a
 * question about what they asked for, not about what the radio heard.
 */
object AlertVisibility {

    /**
     * True when [device] should be surfaced as a current warning.
     *
     * [suppressed] is the "mine or snoozed" test - [MyDevices.isSuppressed] -
     * passed in rather than reached for, so this stays pure and the test suite
     * can drive it without a store.
     *
     * A match with no category is NOT visible. That is deliberate and it is the
     * conservative direction: a category is what the user's toggles act on, so a
     * match that belongs to no family cannot be governed by them, and surfacing
     * it anyway would mean shipping a warning the user has no way to turn off.
     * The right fix for one of those is to give it its category - see the Apple
     * Find My separated branch in [Signatures] - and [SignatureCoverageTest]
     * fails if any match that can alert is missing one.
     */
    fun isVisible(
        device: DetectedDevice,
        enabledCategories: Set<SignatureCategory>,
        suppressed: (String) -> Boolean,
    ): Boolean {
        val category = device.match?.category ?: return false
        if (category !in enabledCategories) return false
        return !suppressed(device.key)
    }

    /** [isVisible] over a list, order preserved. */
    fun visible(
        devices: List<DetectedDevice>,
        enabledCategories: Set<SignatureCategory>,
        suppressed: (String) -> Boolean,
    ): List<DetectedDevice> = devices.filter { isVisible(it, enabledCategories, suppressed) }
}
