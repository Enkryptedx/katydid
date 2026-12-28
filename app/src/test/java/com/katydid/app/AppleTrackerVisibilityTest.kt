package com.katydid.app

import com.katydid.app.design.Verdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A real separated Apple tag must appear on BOTH screens, and the two screens
 * must not disagree about anything else either.
 *
 * ## What happened
 *
 * Charlie's phone heard a genuine separated Apple Find My tag. The Map warned
 * about it. Scan printed "Nothing recognized so far" - directly above the
 * tracker's own card, which was sitting there in the device list.
 *
 * The cause was one missing field. [Signatures.matchAppleOfflineFinding] set
 * `trackerType` on the separated-tracker branch and left `category` null. That
 * is the only match in the library that did. Two consequences:
 *
 * - `mayAlert` is `surveillance && (category?.alerts ?: true)`, so a null
 *   category reads as "may alert". The Map, which filters on `mayAlert`, warned
 *   correctly.
 * - Scan filters by the user's enabled CATEGORIES, and null is in no category,
 *   so the device was removed from the count that drives the verdict band.
 *
 * The app was simultaneously certain enough to warn and not sure enough to
 * count it, about the same device, from the same match.
 *
 * ## Why a category test is not enough on its own
 *
 * The missing category was the bug; two screens filtering the same list by
 * different rules was the DEFECT. Scan dropped claimed and snoozed devices, the
 * Map did not, so marking your own earbuds silenced them everywhere except the
 * screen you were looking at. Both now go through [AlertVisibility].
 */
class AppleTrackerVisibilityTest {

    /**
     * The real match, taken from the library rather than written out here.
     *
     * Hand-writing the expected match would test this file against itself - the
     * bug was IN the library's match, so the library is what has to be asked.
     */
    private val appleSeparated: SignatureMatch =
        Signatures.allDeclaredMatches()
            .first { it.trackerType == TrackerType.APPLE_FIND_MY }

    private fun device(
        key: String = "bt:apple-tag",
        match: SignatureMatch? = appleSeparated,
        rssi: Int = -61,
        lastSeenElapsed: Long = 0L,
    ) = DetectedDevice(
        key = key,
        kind = RadioKind.BLUETOOTH,
        shortId = "A1B2",
        name = null,
        rssi = rssi,
        channel = null,
        match = match,
        lastSeenElapsed = lastSeenElapsed,
        isTest = false,
    )

    private val allCategories = SignatureCategory.entries.toSet()

    // ---- the reported bug, end to end -------------------------------------

    @Test
    fun `a separated Apple tag is worth a look on Scan and a tracker on the Map`() {
        val heard = listOf(device())

        // SCAN. The count that drives the verdict band is the filtered list,
        // which is where the tag used to vanish.
        val onScan = AlertVisibility.visible(heard, allCategories) { false }
        assertEquals("the tag must survive Scan's filters", 1, onScan.size)
        val headline = bandHeadline(
            verdict = Verdict.WORTH_A_LOOK,
            listening = resolveListening(RadioAvailability.READY, RadioAvailability.READY),
            flaggedCount = onScan.size,
            followingCount = 0,
        )
        assertEquals("1 thing worth a look", headline)
        assertFalse(headline, headline.contains("Nothing recognized"))

        // THE MAP. Same device, same match, same moment.
        val banner = selectRadioAlert(devices = onScan, nowElapsed = 0L)
        assertNotNull("the Map must still warn", banner)
        assertEquals("Possible tracker nearby", banner!!.headline)
    }

    @Test
    fun `the separated Apple branch carries the tracker category`() {
        assertEquals(SignatureCategory.TRACKER, appleSeparated.category)
        // bestEffort stays TRUE. Naming the family is not the same as being
        // sure about intent, and a separated tag is as likely to be somebody's
        // lost keys as anything aimed at the person carrying the phone.
        assertTrue("bestEffort must be kept", appleSeparated.bestEffort)
        assertTrue(appleSeparated.surveillance)
        assertTrue(appleSeparated.mayAlert)
    }

    @Test
    fun `an owner-connected Apple beacon is still not a tracker`() {
        // The fix must not go the other way. Almost every Apple device ever
        // sold takes part in Find My; flagging the short form would turn a room
        // of iPhones back into a room of trackers.
        val quiet = Signatures.allDeclaredMatches()
            .filter { it.label.startsWith("Apple") && it.trackerType == null }
        assertTrue("expected unflagged Apple beacons", quiet.isNotEmpty())
        for (match in quiet) {
            assertFalse("${match.label} must not be flagged", match.surveillance)
            assertFalse("${match.label} must not alert", match.mayAlert)
        }
    }

    // ---- the two screens cannot disagree ----------------------------------

    @Test
    fun `turning the tracker family off silences BOTH screens`() {
        val heard = listOf(device())
        val without = allCategories - SignatureCategory.TRACKER
        val onScan = AlertVisibility.visible(heard, without) { false }
        assertTrue("Scan must drop it", onScan.isEmpty())
        assertEquals(
            "the Map must drop it too",
            null,
            selectRadioAlert(devices = onScan, nowElapsed = 0L),
        )
    }

    @Test
    fun `claiming a device as your own silences BOTH screens`() {
        val heard = listOf(device(key = "bt:mine"))
        val visible = AlertVisibility.visible(heard, allCategories) { it == "bt:mine" }
        assertTrue("a claimed device must not be surfaced", visible.isEmpty())
        assertEquals(null, selectRadioAlert(devices = visible, nowElapsed = 0L))
    }

    @Test
    fun `snoozing a device silences BOTH screens`() {
        // Snooze and "this one's mine" are the same question to this filter -
        // MyDevices.isSuppressed is the union - so one predicate covers both and
        // neither screen can honour one without the other.
        val heard = listOf(device(key = "bt:snoozed"))
        val visible = AlertVisibility.visible(heard, allCategories) { it == "bt:snoozed" }
        assertTrue(visible.isEmpty())
    }

    @Test
    fun `a match with no category at all is not surfaced`() {
        // The conservative direction, and the reason the library fix matters: a
        // match belonging to no family cannot be governed by the user's
        // toggles, so surfacing it would mean a warning with no off switch.
        val orphan = SignatureMatch(
            label = "Unknown",
            evidence = "no category",
            surveillance = true,
        )
        assertTrue("an uncategorised match would alert", orphan.mayAlert)
        val visible = AlertVisibility.visible(listOf(device(match = orphan)), allCategories) { false }
        assertTrue("but it must not be surfaced", visible.isEmpty())
    }

    @Test
    fun `filtering preserves order and does not invent devices`() {
        val heard = listOf(
            device(key = "a", rssi = -50),
            device(key = "b", rssi = -80),
            device(key = "c", rssi = -65),
        )
        val visible = AlertVisibility.visible(heard, allCategories) { it == "b" }
        assertEquals(listOf("a", "c"), visible.map { it.key })
    }

    @Test
    fun `a device with no match is never surfaced`() {
        val visible = AlertVisibility.visible(listOf(device(match = null)), allCategories) { false }
        assertTrue(visible.isEmpty())
    }
}
