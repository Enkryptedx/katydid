package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A continuous Bluetooth scan never goes deaf.
 *
 * Android downgrades a long unfiltered scan to opportunistic: it still looks
 * active, sends no onScanFailed, and delivers nothing (10 min on Android 14+,
 * 30 before, 5 on some phones). The first continuous scan was never
 * restarted because isScanning stayed true, so the app would have said
 * "listening" over a deaf radio for as long as it stayed plugged in.
 *
 * The simulation below drives [ContinuousScanPolicy] and [ScanStartBudget]
 * exactly as the loop in RadioScanning does - a tick every
 * [Tuning.LOCATE_REARM_MS], stop-then-start on the same tick - for a
 * 30-minute plugged-in run, then an unplug back onto the duty cycle.
 */
class ContinuousScanTest {

    private val tick = Tuning.LOCATE_REARM_MS
    private val limit = 30_000L

    /** One run of the loop as RadioScanning writes it, over a fake clock. */
    private class Harness(deliverEveryMs: Long?) {
        val policy = ContinuousScanPolicy()
        val budget = ScanStartBudget()
        val starts = mutableListOf<Long>()
        val reasons = mutableListOf<ContinuousScanPolicy.Reason>()
        var scanning = false
        var maxAge = 0L
        private val deliverEvery = deliverEveryMs
        private var lastDelivery = 0L

        fun tick(now: Long) {
            if (scanning && policy.shouldRestart(now)) {
                reasons += policy.lastReason!!
                scanning = false
            }
            if (!scanning) {
                // The real loop suspends here; the test asserts it never has to.
                assertEquals("start at $now had to wait", 0L, budget.waitBeforeStart(now))
                budget.recordStart(now)
                starts += now
                policy.onStarted(now)
                scanning = true
            }
            policy.scanAge(now)?.let { if (it > maxAge) maxAge = it }
            if (deliverEvery != null && now - lastDelivery >= deliverEvery) {
                policy.onResult(now)
                lastDelivery = now
            }
        }
    }

    private fun assertWithinStartLimit(starts: List<Long>) {
        for (t in starts) {
            val inWindow = starts.count { it > t - limit && it <= t }
            assertTrue("$inWindow starts in the 30 s ending at $t", inWindow <= 4)
        }
    }

    @Test
    fun `thirty minutes plugged in with a busy radio - no scan older than two minutes`() {
        val h = Harness(deliverEveryMs = 5_000L)
        var now = 0L
        while (now <= 30 * 60_000L) {
            h.tick(now)
            now += tick
        }
        assertTrue("oldest scan was ${h.maxAge} ms", h.maxAge <= Tuning.CONTINUOUS_SCAN_MAX_AGE_MS + tick)
        // One start at t=0, then one every two minutes: 16 in 30 minutes.
        assertEquals(16, h.starts.size)
        assertTrue(h.reasons.all { it == ContinuousScanPolicy.Reason.AGE })
        assertWithinStartLimit(h.starts)
    }

    @Test
    fun `thirty minutes plugged in with a deaf radio - restarted early once, then by age`() {
        val h = Harness(deliverEveryMs = null)
        var now = 0L
        while (now <= 30 * 60_000L) {
            h.tick(now)
            now += tick
        }
        assertTrue(h.maxAge <= Tuning.CONTINUOUS_SCAN_MAX_AGE_MS + tick)
        // Silence restart at 60 s, then the age rule every 120 s after that.
        assertEquals(ContinuousScanPolicy.Reason.SILENCE, h.reasons.first())
        assertEquals(60_000L, h.starts[1])
        assertEquals(180_000L, h.starts[2])
        assertEquals(1, h.reasons.count { it == ContinuousScanPolicy.Reason.SILENCE })
        assertWithinStartLimit(h.starts)
    }

    @Test
    fun `hearing something re-arms the early restart`() {
        val policy = ContinuousScanPolicy()
        policy.onStarted(0L)
        assertFalse(policy.shouldRestart(59_000L))
        assertTrue(policy.shouldRestart(60_000L))
        assertEquals(ContinuousScanPolicy.Reason.SILENCE, policy.lastReason)
        // Restarted; still silent; must now wait for the age rule, not another minute.
        policy.onStarted(60_000L)
        assertFalse(policy.shouldRestart(120_000L))
        assertFalse(policy.shouldRestart(179_000L))
        assertTrue(policy.shouldRestart(180_000L))
        assertEquals(ContinuousScanPolicy.Reason.AGE, policy.lastReason)
        // A result arrives: the early restart is available again.
        policy.onStarted(180_000L)
        policy.onResult(190_000L)
        assertFalse(policy.shouldRestart(249_000L))
        assertTrue(policy.shouldRestart(250_000L))
        assertEquals(ContinuousScanPolicy.Reason.SILENCE, policy.lastReason)
    }

    @Test
    fun `silence is measured from the last result, not the start`() {
        val policy = ContinuousScanPolicy()
        policy.onStarted(0L)
        policy.onResult(50_000L)
        assertFalse(policy.shouldRestart(100_000L))
        assertTrue(policy.shouldRestart(110_000L))
    }

    @Test
    fun `nothing to restart before the first start`() {
        val policy = ContinuousScanPolicy()
        assertFalse(policy.shouldRestart(10 * 60_000L))
        assertNull(policy.scanAge(0L))
    }

    @Test
    fun `unplugging mid-scan goes back to the duty cycle inside the budget`() {
        // Twenty minutes on power first, so the budget carries real history.
        val h = Harness(deliverEveryMs = 5_000L)
        var now = 0L
        while (now < 20 * 60_000L) {
            h.tick(now)
            now += tick
        }
        // Cable out. The continuous effect is cancelled: its finally block
        // stops the scan, and the duty-cycle effect starts its own through
        // the same budget.
        h.scanning = false
        val dutyStarts = mutableListOf<Long>()
        repeat(8) {
            now += h.budget.waitBeforeStart(now)
            h.budget.recordStart(now)
            dutyStarts += now
            now += Tuning.RADIO_SCAN_WINDOW_MS + Tuning.RADIO_SCAN_REST_MS
        }
        // The duty cycle's first start was not delayed by the plugged-in run...
        assertEquals(20 * 60_000L, dutyStarts.first())
        // ...and it settles at one start per 15 s, two per 30 s window.
        for (i in 1 until dutyStarts.size) {
            assertEquals(15_000L, dutyStarts[i] - dutyStarts[i - 1])
        }
        assertWithinStartLimit(h.starts + dutyStarts)
    }

    @Test
    fun `the tick is short enough to honour both deadlines`() {
        // The loop can overshoot a deadline by at most one tick.
        assertTrue(Tuning.LOCATE_REARM_MS <= 2_000L)
        assertEquals(120_000L, Tuning.CONTINUOUS_SCAN_MAX_AGE_MS)
        assertEquals(60_000L, Tuning.CONTINUOUS_SCAN_SILENCE_MS)
    }
}
