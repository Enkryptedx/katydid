package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The safety net releases the map once per climb, never touches scanning,
 * and says what it did.
 */
class MemoryGuardTest {

    private fun s(totalMb: Int, nativeMb: Int = totalMb / 2) = MemoryLog.Sample(
        wallMs = 0L, javaKb = 50 * 1024, nativeKb = nativeMb * 1024, graphicsKb = 0, codeKb = 0, stackKb = 0,
        totalPssKb = totalMb * 1024, threads = 40, openFds = 100, lists = "",
    )

    @Test
    fun `healthy readings do nothing`() {
        val g = MemoryGuard()
        assertEquals(MemoryGuard.Action.NONE, g.evaluate(s(120)))
        assertEquals(MemoryGuard.Action.NONE, g.evaluate(s(560, nativeMb = 470))) // new map, all cameras
        assertEquals(MemoryGuard.Action.NONE, g.evaluate(s(1_400, nativeMb = 1_100)))
    }

    @Test
    fun `crossing the total line releases the map, once`() {
        val g = MemoryGuard()
        assertEquals(MemoryGuard.Action.RELEASE_MAP, g.evaluate(s(1_500)))
        assertEquals("memory reached 1500 MB", g.lastReason)
        // Still high: no second release until it falls back.
        assertEquals(MemoryGuard.Action.NONE, g.evaluate(s(1_600)))
        assertEquals(MemoryGuard.Action.NONE, g.evaluate(s(1_000)))
        // Back under the re-arm line, then over again: fires again.
        assertEquals(MemoryGuard.Action.NONE, g.evaluate(s(800)))
        assertEquals(MemoryGuard.Action.RELEASE_MAP, g.evaluate(s(1_500)))
    }

    @Test
    fun `native alone can trip it`() {
        val g = MemoryGuard()
        assertEquals(MemoryGuard.Action.RELEASE_MAP, g.evaluate(s(1_300, nativeMb = 1_200)))
        assertEquals("native memory reached 1200 MB", g.lastReason)
    }

    @Test
    fun `thresholds are far from the kill line and far from healthy`() {
        assertTrue(MemoryGuard.RELEASE_MAP_AT_KB / 1024 in 1_000..2_500)
        assertTrue(MemoryGuard.REARM_BELOW_KB < MemoryGuard.RELEASE_NATIVE_AT_KB)
        assertTrue(MemoryGuard.RELEASE_NATIVE_AT_KB < MemoryGuard.RELEASE_MAP_AT_KB)
    }

    @Test
    fun `the notice says scanning is unaffected and how to get the map back`() {
        val n = MemoryGuard.notice("memory reached 1500 MB")
        assertTrue(n, "Scanning is unaffected" in n)
        assertTrue(n, "maps were released" in n)
        assertTrue(n, "rebuilds where you left it" in n)
    }
}
