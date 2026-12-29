package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The memory log keeps two hours of numbers and nothing else, and the crash
 * card only fires for a foreground close.
 */
class MemoryLogTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun sample(i: Int, totalMb: Int, nativeMb: Int = 100) = MemoryLog.Sample(
        wallMs = 1_700_000_000_000L + i * 30_000L,
        javaKb = 40 * 1024, nativeKb = nativeMb * 1024, graphicsKb = 60 * 1024, codeKb = 30 * 1024, stackKb = 1024,
        totalPssKb = totalMb * 1024, threads = 40, openFds = 120, lists = "devices=12 alerted=1 lastHeard=12",
    )

    @Test
    fun `keeps exactly two hours of readings`() {
        val log = MemoryLog(tmp.newFolder("crash"))
        for (i in 0 until 300) log.append(sample(i, 200 + i))
        val all = log.readAll()
        assertEquals(MemoryLog.KEEP, all.size)
        assertEquals(240, MemoryLog.KEEP)
        assertEquals(30_000L, MemoryLog.INTERVAL_MS)
        // Oldest kept is reading 60; newest is 299.
        assertEquals(200 + 60, all.first().totalPssKb / 1024)
        assertEquals(200 + 299, all.last().totalPssKb / 1024)
    }

    @Test
    fun `csv round-trips, including a lists field with commas`() {
        val s = sample(3, 333).copy(lists = "devices=1, alerted=2")
        val back = MemoryLog.Sample.fromCsv(s.csv())!!
        assertEquals(s.wallMs, back.wallMs)
        assertEquals(s.totalPssKb, back.totalPssKb)
        assertEquals("devices=1; alerted=2", back.lists)
        assertNull(MemoryLog.Sample.fromCsv("garbage"))
    }

    @Test
    fun `the line reads in MB by category`() {
        val line = sample(0, 512, nativeMb = 300).line()
        assertTrue(line, "total=512MB" in line)
        assertTrue(line, "native=300MB" in line)
        assertTrue(line, "graphics=60MB" in line)
        assertTrue(line, "threads=40" in line)
        assertTrue(line, "fds=120" in line)
    }

    @Test
    fun `the trend names the slope and which category moved`() {
        val samples = (0 until 121).map { sample(it, 200 + it * 2, nativeMb = 100 + it * 2) } // 1 h, +240 MB
        val t = MemoryLog.trend(samples)!!
        assertTrue(t, "total +240 MB over 1.0 h (+240 MB/h)" in t)
        assertTrue(t, "native +240 MB" in t)
        assertTrue(t, "graphics +0 MB" in t)
        assertNull(MemoryLog.trend(samples.take(1)))
    }

    @Test
    fun `recent text is bounded and carries the trend`() {
        val log = MemoryLog(tmp.newFolder("crash"))
        assertEquals("memory log: no readings yet", log.recentText())
        for (i in 0 until 50) log.append(sample(i, 300))
        val text = log.recentText(max = 10)
        assertEquals(1 + 10 + 1, text.trimEnd().lines().size)
        assertTrue(text.startsWith("memory log (last 10 of 50 readings"))
        assertTrue(text.contains("trend:"))
    }

    @Test
    fun `the log holds numbers only`() {
        val line = sample(0, 300).line()
        assertFalse(Regex("""([0-9A-Fa-f]{2}:){5}""").containsMatchIn(line))
        assertFalse(Regex("""\d{1,3}\.\d{4,}""").containsMatchIn(line))
    }

    // ---- foreground rule ------------------------------------------------------

    private fun exit(reason: Int, importance: Int, ts: Long = 1_000L) =
        ExitReasons.ExitRecord(reason, ExitReasons.label(reason), "", ts, 0, 4_208L * 1024, importance, 0, null)

    @Test
    fun `a background kill is never a crash card`() {
        assertTrue(ExitReasons.wasForeground(100))
        assertTrue(ExitReasons.wasForeground(125))
        assertFalse(ExitReasons.wasForeground(200))
        assertFalse(ExitReasons.wasForeground(400))
        assertFalse(ExitReasons.wasForeground(0))
        // Charlie's Pixel: LOW_MEMORY in the foreground at importance 100.
        assertTrue(exit(3, 100).unexpected)
        // The same reason while cached: Android housekeeping, no card.
        assertFalse(exit(3, 400).unexpected)
        assertNull(UnexpectedClose.resolve(null, listOf(exit(3, 400)), 0L, null, 10L))
        assertTrue(UnexpectedClose.resolve(null, listOf(exit(3, 100)), 0L, null, 10L) != null)
    }

    @Test
    fun `details list every recent close, not just the newest`() {
        val exits = listOf(exit(3, 100, ts = 9_000L), exit(3, 400, ts = 5_000L), exit(10, 100, ts = 2_000L))
        val c = UnexpectedClose.resolve(null, exits, 0L, null, 20_000L, allCrashes = emptyList(), memoryText = "memory log: no readings yet")!!
        assertTrue(c.details, "recent closes:" in c.details)
        assertTrue(c.details, "low memory (foreground, importance 100) rss 4208 MB" in c.details)
        assertTrue(c.details, "low memory (background, importance 400)" in c.details)
        assertTrue(c.details, "user requested (foreground" in c.details)
        assertTrue(c.details, "memory log" in c.details)
        // Newest first.
        val i1 = c.details.indexOf("importance 100) rss"); val i2 = c.details.indexOf("background, importance 400")
        assertTrue(i1 < i2)
    }
}
