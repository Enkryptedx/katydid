package com.katydid.app

import android.content.Intent
import android.os.BatteryManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Nonstop listening while charging, inside the platform's start budget.
 *
 * The 8 s on / 7 s off duty cycle spares the battery. On power there is
 * nothing to spare, so the Bluetooth scan runs continuously - but every start
 * on every path first passes [ScanStartBudget], because Android silently
 * throttles an app that starts more than 5 LE scans in 30 s, and a cable
 * plugged and unplugged a few times is exactly how that would happen.
 */
class ChargingScanTest {

    @Test
    fun `continuous on power or in Locate, duty cycle otherwise`() {
        assertFalse(bluetoothScanContinuous(locating = false, charging = false))
        assertTrue(bluetoothScanContinuous(locating = false, charging = true))
        assertTrue(bluetoothScanContinuous(locating = true, charging = false))
        assertTrue(bluetoothScanContinuous(locating = true, charging = true))
    }

    @Test
    fun `any power source counts as plugged in`() {
        assertFalse(isPluggedIn(0))
        assertTrue(isPluggedIn(BatteryManager.BATTERY_PLUGGED_AC))
        assertTrue(isPluggedIn(BatteryManager.BATTERY_PLUGGED_USB))
        assertTrue(isPluggedIn(BatteryManager.BATTERY_PLUGGED_WIRELESS))
    }

    @Test
    fun `the power receiver acts on exactly two actions`() {
        assertTrue(isPowerAction(Intent.ACTION_POWER_CONNECTED))
        assertTrue(isPowerAction(Intent.ACTION_POWER_DISCONNECTED))
        assertFalse(isPowerAction(Intent.ACTION_BATTERY_CHANGED))
        assertFalse(isPowerAction(null))
        assertFalse(isPowerAction("com.example.FAKE_POWER_CONNECTED"))
    }

    @Test
    fun `the duty cycle alone never waits`() {
        val budget = ScanStartBudget()
        var now = 0L
        // Two starts per 30 s, for five minutes.
        repeat(20) {
            assertEquals(0L, budget.waitBeforeStart(now))
            budget.recordStart(now)
            now += 15_000L
        }
    }

    @Test
    fun `the fifth start in 30 s waits for the oldest to age out`() {
        val budget = ScanStartBudget()
        for (t in listOf(0L, 1_000L, 2_000L, 3_000L)) {
            assertEquals(0L, budget.waitBeforeStart(t))
            budget.recordStart(t)
        }
        assertEquals(4, budget.recentStarts(3_000L))
        // Four spent inside 3 s. The next must wait until the first leaves
        // the window at 30 s.
        assertEquals(27_000L, budget.waitBeforeStart(3_000L))
        assertEquals(1L, budget.waitBeforeStart(29_999L))
        assertEquals(0L, budget.waitBeforeStart(30_000L))
        budget.recordStart(30_000L)
        // Now the second (at 1 s) is the oldest.
        assertEquals(1_000L, budget.waitBeforeStart(30_000L))
    }

    @Test
    fun `plugging and unplugging repeatedly cannot exceed the budget`() {
        val budget = ScanStartBudget()
        var now = 0L
        val startTimes = mutableListOf<Long>()
        // A cable flapped ten times in a row: each flap is a stop and a start.
        repeat(10) {
            now += budget.waitBeforeStart(now)
            budget.recordStart(now)
            startTimes += now
            now += 500L
        }
        // In any 30 s window, no more than 4 starts were recorded.
        for (t in startTimes) {
            val inWindow = startTimes.count { it > t - 30_000L && it <= t }
            assertTrue("$inWindow starts in the 30 s ending at $t", inWindow <= 4)
        }
    }

    @Test
    fun `the allowance leaves one start in hand under the platform limit`() {
        // Android's limit is 5 in 30 s; one is kept back for the scanner's own
        // extended-to-legacy fallback, which this budget cannot see.
        val budget = ScanStartBudget()
        for (t in 0L until 4L) budget.recordStart(t)
        assertTrue(budget.waitBeforeStart(4L) > 0L)
    }
}
