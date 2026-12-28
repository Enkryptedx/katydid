package com.katydid.app

import com.katydid.app.design.ChipTone
import com.katydid.app.design.StatusChipSpec
import com.katydid.app.design.Verdict

/**
 * What the Scan screen says about its own state: the chips, and the colour of
 * the big verdict band.
 *
 * ## Why this is not inside the composable
 *
 * Both of the bugs it exists for were decisions - which chips to show, which
 * colour the band takes - made inline in a `@Composable`, where the only way to
 * check them is to run the UI and look at it. Looking at it is what shipped
 * them. Pulled out here they are two pure functions over an enum, and the test
 * suite can enumerate every state that exists.
 *
 * ## The two bugs
 *
 * 1. **Night mode hid "not listening".** The night chip REPLACED the listening
 *    chip, on the reasoning that it was the louder fact about the screen. It is
 *    not. "Not listening" is the only thing on this screen that means the app
 *    is not doing the job it is open for, and turning the screen red hid it.
 *    The two facts are independent - the screen can be dark AND deaf - so they
 *    get a chip each.
 *
 * 2. **A green box over a half-deaf scan.** With Bluetooth off and Wi-Fi still
 *    on, the status is PARTIAL: the chip went amber, and the band - the largest
 *    thing on the screen - stayed green and said everything was clear. The
 *    element people actually read contradicted the small one beside it.
 */
/**
 * How loudly one device's row is drawn on Scan.
 *
 * Three states, because there are three kinds of thing in the list and only two
 * were being distinguished.
 */
enum class ScanEmphasis {
    /** Alerting family: ringed on the radar, amber chip, counted in the verdict. */
    ALERT,

    /**
     * Recognised surveillance in a family that does not alert - a neighbour's
     * doorbell, a shop's label printer. Named, listed, and deliberately quiet.
     */
    INFO,

    /** Nothing recognised, or nothing worth remarking on. */
    NONE,
}

object ScanStatus {

    /**
     * Which of the three [ScanEmphasis] states a match deserves.
     *
     * ## The bug this fixes
     *
     * Scan ringed two dots on the radar and said "1 thing worth a look"
     * underneath them. Both statements came from the same device list and
     * disagreed because they asked different questions of it: the ring and the
     * "Worth a look" chip tested `match.surveillance`, while the verdict count
     * tested `mayAlert`.
     *
     * Those are not the same question. `mayAlert` is
     * `surveillance && (category?.alerts ?: true)`, so every quiet family -
     * home cameras, public-safety radios, mobile printers - is surveillance
     * that deliberately does NOT alert. A neighbour's doorbell was therefore
     * ringed like a threat and then excluded from the count that explains the
     * rings, leaving the screen contradicting itself with no way for the user
     * to tell which half was right.
     *
     * The count was right. A ring is the loudest mark on the radar and belongs
     * only to what the app is actually warning about; a quiet family still gets
     * said out loud, in the list, with a calmer badge.
     */
    fun emphasis(match: SignatureMatch?): ScanEmphasis = when {
        match == null -> ScanEmphasis.NONE
        // Exactly what the verdict count uses, so the ring and the number can
        // no longer come apart.
        match.mayAlert -> ScanEmphasis.ALERT
        // Recognised, named, and not alarming. "For info" rather than silence:
        // a category missing from the screen reads as "nothing like that is
        // out there", which is the opposite of what was found.
        match.surveillance -> ScanEmphasis.INFO
        else -> ScanEmphasis.NONE
    }

    /** The chip on a device row, or null when there is nothing to say. */
    fun chipLabel(emphasis: ScanEmphasis): String? = when (emphasis) {
        ScanEmphasis.ALERT -> "Worth a look"
        ScanEmphasis.INFO -> "For info"
        ScanEmphasis.NONE -> null
    }

    /**
     * The verdict the band is drawn in.
     *
     * [verdict] is what the detections say. This only ever makes it LOUDER, and
     * only from [Verdict.CLEAR]: a real alert outranks a radio being switched
     * off, so ALERT and WORTH_A_LOOK come back untouched. "A real alert still
     * wins" is a property of this function, not a convention.
     */
    fun bandVerdict(verdict: Verdict, kind: ListeningKind): Verdict =
        if (verdict == Verdict.CLEAR && needsAttention(kind)) {
            Verdict.WORTH_A_LOOK
        } else {
            verdict
        }

    /**
     * True when the user has to switch something back on.
     *
     * PARTIAL counts: half the radios off is half a scan, and the screen must
     * not call that clear. PAUSED does not - a deep scan holding the radio ends
     * by itself and the Deep scan card already says so, and telling someone to
     * act when there is nothing to do is how a warning stops being believed.
     */
    fun needsAttention(kind: ListeningKind): Boolean = when (kind) {
        ListeningKind.NOT_LISTENING -> true
        ListeningKind.PARTIAL -> true
        ListeningKind.LISTENING -> false
        ListeningKind.PAUSED -> false
    }

    /**
     * The clause appended to the verdict summary when the test probe is one of
     * the things being counted.
     *
     * ## Why the summary needs it too
     *
     * The card got "(test)" and that is most of the fix, but the summary is the
     * sentence that tells the user what the screen MEANS - "A device in range
     * matches a known surveillance signature" - and that sentence was simply
     * false after tapping Test alert. Marking the card and leaving the summary
     * claiming a real match would still have the app asserting something it
     * knows is not true, just in smaller type.
     *
     * ## It does NOT carry the "(test)" suffix
     *
     * The first version read "This is the test alert (test) - not a real
     * device", which says the same thing twice in one sentence. The suffix
     * belongs on the CARD TITLE, where it labels a thing - "Body camera (Axon)
     * (test)" distinguishes that row from a real body camera. Here the sentence
     * already IS the statement, so the parenthetical adds nothing but noise.
     *
     * [TestDevicePolicy.SUFFIX] is therefore still the single source of the
     * marker, and still used by the card and the Map banner; this sentence
     * simply is not one of the places that needs it.
     *
     * Returns null when there is nothing to say, so the caller appends nothing
     * rather than an empty separator.
     */
    fun testClause(flaggedCount: Int, testCount: Int): String? = when {
        testCount <= 0 -> null
        // Everything being counted is synthetic. Say so plainly rather than
        // qualifying a claim that has no real subject left.
        testCount >= flaggedCount ->
            "This is the test alert - not a real device."
        testCount == 1 ->
            "One of these is the test alert."
        else ->
            "$testCount of these are the test alert."
    }

    /**
     * The status chips, in order.
     *
     * The listening chip is always first and is never replaced by anything.
     */
    fun chips(
        listening: ListeningStatus,
        night: Boolean,
        locationFix: Boolean,
    ): List<StatusChipSpec> = buildList {
        add(listeningChip(listening))
        // Named "night" to match the "Night on" switch in the bottom bar. The
        // app used to call this "stealth" in one place and nothing in the
        // other; two words for one setting is one too many.
        if (night) add(StatusChipSpec("night", ChipTone.RED))
        add(
            if (locationFix) {
                StatusChipSpec("GPS lock", ChipTone.NEUTRAL)
            } else {
                StatusChipSpec("no GPS", ChipTone.NEUTRAL)
            },
        )
    }
}
