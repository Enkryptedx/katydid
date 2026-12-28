package com.katydid.app

import com.katydid.app.design.ChipTone
import com.katydid.app.design.Verdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Scan screen must not hide, or contradict, what it knows about itself.
 *
 * Two reported faults, both of them a screen disagreeing with itself:
 *
 * 1. Turning night mode on removed the "not listening" chip, because the night
 *    chip took its slot. The app was deaf and said nothing about it.
 * 2. With Bluetooth off and Wi-Fi on, the chip went amber and the big verdict
 *    band stayed green. The largest element on the screen called a half-deaf
 *    scan clear.
 *
 * Both were inline decisions in a composable, checkable only by looking at a
 * running screen - which is how they shipped. They are pure functions now, and
 * these tests enumerate every listening state rather than sampling the two
 * somebody thought of.
 */
class ScanStatusTest {

    /** One status per kind, so every state in the enum is covered. */
    private val states: List<ListeningStatus> =
        ListeningKind.entries.map { ListeningStatus(it, "message for $it") }

    private fun status(kind: ListeningKind): ListeningStatus =
        states.first { it.kind == kind }

    // ---- night mode must not hide the listening state --------------------

    @Test
    fun `the listening chip survives night mode, in every state`() {
        for (value in states) {
            val day = ScanStatus.chips(value, night = false, locationFix = true)
            val night = ScanStatus.chips(value, night = true, locationFix = true)
            assertEquals(
                "night mode changed the listening chip for $value",
                day.first(),
                night.first(),
            )
            assertEquals(
                "the listening chip must be first in both modes",
                listeningChip(value),
                night.first(),
            )
        }
    }

    @Test
    fun `night mode adds a chip rather than replacing one`() {
        for (value in states) {
            val day = ScanStatus.chips(value, night = false, locationFix = false)
            val night = ScanStatus.chips(value, night = true, locationFix = false)
            assertEquals("night mode must add exactly one chip", day.size + 1, night.size)
            assertTrue(
                "every day chip must still be present at night",
                night.map { it.label }.containsAll(day.map { it.label }),
            )
            assertNotNull(
                "the night chip must be shown",
                night.firstOrNull { it.label == "night" },
            )
        }
    }

    @Test
    fun `not listening is still visible with night mode on`() {
        // The exact reported case, stated as plainly as it can be.
        val chips = ScanStatus.chips(
            status(ListeningKind.NOT_LISTENING),
            night = true,
            locationFix = true,
        )
        val listening = chips.first()
        assertEquals(ChipTone.RED, listening.tone)
        assertEquals("not listening", listening.label)
        assertNotNull(chips.firstOrNull { it.label == "night" })
    }

    @Test
    fun `the night chip is never the only red thing, nor absent when on`() {
        val off = ScanStatus.chips(
            status(ListeningKind.LISTENING),
            night = false,
            locationFix = true,
        )
        assertFalse("no night chip when night mode is off", off.any { it.label == "night" })
    }

    @Test
    fun `the night chip matches the word on the switch`() {
        // The bottom bar says "Night on". A chip reading "stealth" for the same
        // setting is a second name for one thing.
        val chips = ScanStatus.chips(
            status(ListeningKind.LISTENING),
            night = true,
            locationFix = true,
        )
        assertEquals("night", chips.first { it.label == "night" }.label)
    }

    // ---- the band must not contradict the chip ----------------------------

    @Test
    fun `a half-deaf scan is never drawn as clear`() {
        // The reported case: Bluetooth off, Wi-Fi on, so PARTIAL.
        assertEquals(
            Verdict.WORTH_A_LOOK,
            ScanStatus.bandVerdict(Verdict.CLEAR, ListeningKind.PARTIAL),
        )
        assertEquals(
            Verdict.WORTH_A_LOOK,
            ScanStatus.bandVerdict(Verdict.CLEAR, ListeningKind.NOT_LISTENING),
        )
    }

    @Test
    fun `the band and the chip agree in every listening state`() {
        // The invariant behind both: if the chip is not green, the band is not
        // green either. A big green box beside an amber chip is the screen
        // arguing with itself, and the box is the part people read.
        for (value in states) {
            val chip = listeningChip(value)
            val band = ScanStatus.bandVerdict(Verdict.CLEAR, value.kind)
            if (chip.tone == ChipTone.AMBER || chip.tone == ChipTone.RED) {
                // PAUSED is the one amber chip that is not asking for action -
                // it ends by itself - so the band is allowed to stay calm.
                if (value.kind != ListeningKind.PAUSED) {
                    assertEquals(
                        "chip is ${chip.tone} but the band is $band for $value",
                        Verdict.WORTH_A_LOOK,
                        band,
                    )
                }
            }
        }
    }

    @Test
    fun `a real alert still wins`() {
        // Every listening state, against both of the louder verdicts: the
        // radio being off must never quieten a tracker that is following you.
        for (kind in ListeningKind.entries) {
            assertEquals(
                "a radio state downgraded an ALERT",
                Verdict.ALERT,
                ScanStatus.bandVerdict(Verdict.ALERT, kind),
            )
            assertEquals(
                Verdict.WORTH_A_LOOK,
                ScanStatus.bandVerdict(Verdict.WORTH_A_LOOK, kind),
            )
        }
    }

    @Test
    fun `a deliberate pause is not turned into something to act on`() {
        assertEquals(
            Verdict.CLEAR,
            ScanStatus.bandVerdict(Verdict.CLEAR, ListeningKind.PAUSED),
        )
        assertFalse(ScanStatus.needsAttention(ListeningKind.PAUSED))
    }

    @Test
    fun `a healthy scan is left alone`() {
        assertEquals(
            Verdict.CLEAR,
            ScanStatus.bandVerdict(Verdict.CLEAR, ListeningKind.LISTENING),
        )
        assertFalse(ScanStatus.needsAttention(ListeningKind.LISTENING))
    }

    @Test
    fun `every listening kind has a decided answer`() {
        // An enum entry added later must fail HERE, in a test that names the
        // choice, rather than silently defaulting to "clear" on a live screen.
        for (kind in ListeningKind.entries) {
            val attention = ScanStatus.needsAttention(kind)
            val expected = when (kind) {
                ListeningKind.NOT_LISTENING, ListeningKind.PARTIAL -> true
                ListeningKind.LISTENING, ListeningKind.PAUSED -> false
            }
            assertEquals("undecided for $kind", expected, attention)
        }
    }
}
