package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * No match that can raise a warning may be missing its category.
 *
 * ## The invariant, and why it is not obvious
 *
 * `SignatureMatch.mayAlert` is:
 *
 *     surveillance && (category?.alerts ?: true)
 *
 * The `?: true` is the trap. A match with no category is treated as allowed to
 * alert, so a forgotten category makes a signature LOUDER, not quieter - and
 * then every screen that filters by category drops it, because null is in no
 * category. A separated Apple Find My tag shipped exactly like that: warned
 * about on the Map, filtered out of Scan's count, with "Nothing recognized so
 * far" printed above its own card.
 *
 * The category is not decoration. It decides whether the family may alert at
 * all, which of the user's toggles governs it, and which screens will show it.
 * A match that can alert without one is a warning the user cannot switch off
 * and a count that will not include it.
 *
 * ## Why the enumeration lives in the library
 *
 * The signature tables are private, and they should be. The enumeration is
 * built in [Signatures.allDeclaredMatches] from the same table references the
 * matcher reads, so adding an entry to an existing table is covered with no
 * second list to maintain. The size assertion below is the guard on the
 * enumeration itself: if a table stops being enumerated, the count falls and
 * this fails rather than quietly testing less than it claims to.
 */
class SignatureCoverageTest {

    private val all = Signatures.allDeclaredMatches()

    @Test
    fun `every match that can alert has a category`() {
        val offenders = all.filter { it.mayAlert && it.category == null }
        assertTrue(
            "these can alert with no category, so no toggle governs them and " +
                "every category-filtered screen drops them: " +
                offenders.joinToString { it.label },
            offenders.isEmpty(),
        )
    }

    @Test
    fun `every match that claims a tracker type has a category`() {
        // The precise shape of the reported bug: trackerType set, category not.
        // A tracker type makes a sighting eligible for the Following-me log, so
        // this one is followed, counted and warned about while belonging to no
        // family at all.
        val offenders = all.filter { it.trackerType != null && it.category == null }
        assertTrue(
            "trackerType without a category: " + offenders.joinToString { it.label },
            offenders.isEmpty(),
        )
    }

    @Test
    fun `every surveillance match has a category`() {
        // Wider than mayAlert: a match flagged as surveillance but in a silent
        // family is still listed and counted, and still needs to be governable.
        val offenders = all.filter { it.surveillance && it.category == null }
        assertTrue(
            "surveillance with no category: " + offenders.joinToString { it.label },
            offenders.isEmpty(),
        )
    }

    @Test
    fun `a match with no category is not flagged as surveillance`() {
        // The other half of the same rule, stated from the other end: null
        // category is reserved for things that are named and never flagged,
        // like an ordinary Apple handoff beacon.
        for (match in all.filter { it.category == null }) {
            assertFalse(
                "${match.label} has no category but is flagged",
                match.surveillance,
            )
            assertFalse("${match.label} has no category but may alert", match.mayAlert)
        }
    }

    @Test
    fun `the enumeration actually covers the library`() {
        // The guard on the guard. Every assertion in this file is vacuous if
        // allDeclaredMatches() returns little or nothing, so the count is
        // pinned: a table dropping out of the enumeration fails here.
        assertTrue("suspiciously few matches enumerated: ${all.size}", all.size >= 60)
        // And the families that must be represented, because these are the ones
        // whose absence would make the tests above pass for the wrong reason.
        val categories = all.mapNotNull { it.category }.toSet()
        for (required in listOf(
            SignatureCategory.TRACKER,
            SignatureCategory.BODY_CAMERA,
            SignatureCategory.HOME_CAMERA,
        )) {
            assertTrue("$required is not represented in the enumeration", required in categories)
        }
    }

    @Test
    fun `every status byte read as a separated Apple tracker is categorised`() {
        // The enumeration drives the Apple branch across all 256 status bytes,
        // and the evidence string quotes the byte, so these are 64 DIFFERENT
        // match objects describing one signature - not duplicates. What matters
        // is that every one of them is categorised, because the status byte is
        // attacker-adjacent input: whichever value arrives, the result must be
        // governable by the user's tracker toggle.
        val apple = all.filter { it.trackerType == TrackerType.APPLE_FIND_MY }
        assertTrue("the Apple separated branch is not enumerated", apple.isNotEmpty())
        for (match in apple) {
            assertEquals(
                "uncategorised for one status byte: ${match.evidence}",
                SignatureCategory.TRACKER,
                match.category,
            )
            assertTrue(match.bestEffort)
        }
        // One signature, one label, however many status bytes reach it.
        assertEquals(1, apple.map { it.label }.toSet().size)
    }

    @Test
    fun `best-effort is used, so a category is not a claim of certainty`() {
        // Giving the Apple branch a category must not be read as the app
        // becoming sure about it. bestEffort is what carries that, and it has
        // to still be in use somewhere or the distinction has been lost.
        assertTrue(
            "nothing is marked best-effort any more",
            all.any { it.bestEffort && it.category != null },
        )
    }
}
