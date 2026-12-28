package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The radar rings, the row chips and the verdict count must agree.
 *
 * ## What happened
 *
 * Scan ringed two dots on the radar and printed "1 thing worth a look"
 * underneath them. Both came from the same device list, and they disagreed
 * because they asked it different questions: the ring and the "Worth a look"
 * chip tested `match.surveillance`, while the verdict count tested `mayAlert`.
 *
 * Those are different questions. `mayAlert` is
 * `surveillance && (category?.alerts ?: true)`, so every QUIET family - home
 * cameras, public-safety radios, mobile printers - is surveillance that
 * deliberately does not alert. A neighbour's doorbell was ringed like a threat
 * and then excluded from the count that was supposed to explain the rings, and
 * nothing on screen told the user which half to believe.
 *
 * The count was right. A ring is the loudest mark on the radar and belongs only
 * to what the app is actually warning about. A quiet family still gets said out
 * loud - a category missing from the screen reads as "nothing like that is out
 * there" - but with a calm "For info" chip rather than an amber warning.
 */
class ScanEmphasisTest {

    private fun match(
        category: SignatureCategory?,
        surveillance: Boolean = true,
    ) = SignatureMatch(
        label = "Something",
        evidence = "evidence",
        surveillance = surveillance,
        category = category,
    )

    // ---- the reported contradiction ---------------------------------------

    @Test
    fun `a quiet family is not ringed and does not say worth a look`() {
        // A neighbour's doorbell. Recognised, named, and nothing to act on.
        val quiet = SignatureCategory.entries.first { !it.alerts }
        val emphasis = ScanStatus.emphasis(match(quiet))
        assertEquals(ScanEmphasis.INFO, emphasis)
        assertEquals("For info", ScanStatus.chipLabel(emphasis))
    }

    @Test
    fun `an alerting family is ringed and says worth a look`() {
        val loud = SignatureCategory.entries.first { it.alerts }
        val emphasis = ScanStatus.emphasis(match(loud))
        assertEquals(ScanEmphasis.ALERT, emphasis)
        assertEquals("Worth a look", ScanStatus.chipLabel(emphasis))
    }

    @Test
    fun `the ring and the count ask the same question, for every family`() {
        // The invariant the bug violated. Whatever a family's settings, a
        // ringed dot must be a counted dot and vice versa.
        for (category in SignatureCategory.entries) {
            val m = match(category)
            val ringed = ScanStatus.emphasis(m) == ScanEmphasis.ALERT
            assertEquals(
                "ring and count disagree for $category",
                m.mayAlert,
                ringed,
            )
        }
    }

    @Test
    fun `the exact reported case - two recognised devices, one of them quiet`() {
        val loud = SignatureCategory.entries.first { it.alerts }
        val quiet = SignatureCategory.entries.first { !it.alerts }
        val devices = listOf(match(loud), match(quiet))

        val ringed = devices.count { ScanStatus.emphasis(it) == ScanEmphasis.ALERT }
        val counted = devices.count { it.mayAlert }

        assertEquals("two rings over a count of one is the bug", counted, ringed)
        assertEquals(1, ringed)
        // And the quiet one is still on screen, just calmly.
        assertEquals(
            "For info",
            ScanStatus.chipLabel(ScanStatus.emphasis(match(quiet))),
        )
    }

    // ---- the quiet family is still visible --------------------------------

    @Test
    fun `a quiet family is never silently dropped from the list`() {
        // "Calmer" must not become "absent". A category missing from the screen
        // reads as "nothing like that is out there", which is the opposite of
        // what was actually found.
        for (category in SignatureCategory.entries.filter { !it.alerts }) {
            val emphasis = ScanStatus.emphasis(match(category))
            assertEquals(ScanEmphasis.INFO, emphasis)
            assertNotNull(
                "$category would show no chip at all",
                ScanStatus.chipLabel(emphasis),
            )
        }
    }

    @Test
    fun `an unrecognised device gets no chip and no ring`() {
        assertEquals(ScanEmphasis.NONE, ScanStatus.emphasis(null))
        assertNull(ScanStatus.chipLabel(ScanEmphasis.NONE))
        // Recognised but not surveillance at all - an ordinary Apple handoff
        // beacon - is the same: named elsewhere, unremarkable here.
        val benign = match(category = null, surveillance = false)
        assertEquals(ScanEmphasis.NONE, ScanStatus.emphasis(benign))
    }

    @Test
    fun `every emphasis state has a decided chip`() {
        // An enum entry added later must fail here, in a test that names the
        // choice, rather than defaulting to silence on a live screen.
        for (emphasis in ScanEmphasis.entries) {
            val label = ScanStatus.chipLabel(emphasis)
            when (emphasis) {
                ScanEmphasis.ALERT -> assertEquals("Worth a look", label)
                ScanEmphasis.INFO -> assertEquals("For info", label)
                ScanEmphasis.NONE -> assertNull(label)
            }
        }
    }

    @Test
    fun `the quiet chip does not reuse the warning wording`() {
        // If "For info" ever became "Worth a look" again the ring would be the
        // only difference left, and the screen would be back to implying a
        // doorbell needs attention.
        val info = ScanStatus.chipLabel(ScanEmphasis.INFO)!!
        assertTrue("the calm chip must not read as a warning", !info.contains("look"))
    }

    @Test
    fun `at least one family is quiet, so this test file is not vacuous`() {
        assertTrue(
            "no quiet families exist, so none of the above proves anything",
            SignatureCategory.entries.any { !it.alerts },
        )
        assertTrue(SignatureCategory.entries.any { it.alerts })
    }
}
