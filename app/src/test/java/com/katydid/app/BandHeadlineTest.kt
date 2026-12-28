package com.katydid.app

import com.katydid.app.design.Verdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * An alert headline always wins over a status message.
 *
 * ## The regression
 *
 * f42e4ba showed "Not listening" whenever both radios were down - and that
 * replaced "Something is following you". The single most important sentence in
 * the app was being hidden behind a status message, which was my own mistake
 * from the listening-signal change.
 *
 * It is exactly the wrong trade. A tracker that has followed you is a fact
 * about the world; a dead radio is a fact about the phone. The phone's problem
 * must never evict the world's.
 *
 * The fault is still reported - the chip reads "not listening" in red, and the
 * subline carries the reason - but it cannot take the headline.
 */
class BandHeadlineTest {

    private val listening = resolveListening(RadioAvailability.READY, RadioAvailability.READY)
    private val deaf = resolveListening(RadioAvailability.RADIO_OFF, RadioAvailability.RADIO_OFF)
    private val partial = resolveListening(RadioAvailability.RADIO_OFF, RadioAvailability.READY)

    @Test
    fun `a following alert survives both radios being down`() {
        val headline = bandHeadline(
            verdict = Verdict.ALERT,
            listening = deaf,
            flaggedCount = 0,
            followingCount = 1,
        )
        assertEquals("Something is following you", headline)
        assertFalse(headline, headline.contains("Not listening"))
    }

    @Test
    fun `a worth-a-look verdict also survives`() {
        val headline = bandHeadline(
            verdict = Verdict.WORTH_A_LOOK,
            listening = deaf,
            flaggedCount = 3,
            followingCount = 0,
        )
        assertTrue(headline, headline.contains("3"))
        assertFalse(headline, headline.contains("Not listening"))
    }

    @Test
    fun `only a resting screen may be taken over by the fault`() {
        assertEquals(
            "Not listening",
            bandHeadline(Verdict.CLEAR, deaf, flaggedCount = 0, followingCount = 0),
        )
    }

    @Test
    fun `a resting screen that IS listening keeps its own headline`() {
        assertEquals(
            "Nothing recognized so far",
            bandHeadline(Verdict.CLEAR, listening, flaggedCount = 0, followingCount = 0),
        )
    }

    @Test
    fun `a partly-working scan does not claim to be deaf`() {
        // PARTIAL still counts as listening, so the resting headline stands
        // and the missing radio is named in the subline instead.
        assertTrue(partial.listening)
        assertEquals(
            "Nothing recognized so far",
            bandHeadline(Verdict.CLEAR, partial, flaggedCount = 0, followingCount = 0),
        )
    }

    @Test
    fun `no listening state can ever suppress an alert headline`() {
        // Sweep: whatever the radios are doing, an ALERT keeps its headline.
        val states = listOf(
            RadioAvailability.READY,
            RadioAvailability.RADIO_OFF,
            RadioAvailability.NEEDS_PERMISSION,
            RadioAvailability.UNSUPPORTED,
        )
        for (bluetooth in states) {
            for (wifi in states) {
                val status = resolveListening(bluetooth, wifi)
                val headline = bandHeadline(Verdict.ALERT, status, 0, 2)
                assertFalse(
                    "$bluetooth/$wifi suppressed the alert: $headline",
                    headline.contains("Not listening"),
                )
            }
        }
    }
}
