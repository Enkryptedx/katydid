package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.TimeZone

/**
 * What Katydid writes down when it closes by itself - and, more importantly,
 * what it never writes: location, device addresses, network names, tracker
 * data. Plus the sentences the notice shows.
 */
@RunWith(RobolectricTestRunner::class)
class CrashRecordsTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val ny: TimeZone = TimeZone.getTimeZone("America/New_York")

    // ---- scrubbing -------------------------------------------------------------

    @Test
    fun `addresses, device keys, coordinates, names and quoted text are redacted`() {
        val dirty = "record failed for bt:AA:BB:CC:DD:EE:FF at 38.252100,-85.758400 " +
            "ssid=HomeNet-5G name=\"Charlie's Pixel\" from 00:25:DF:00:00:01 via 192.168.1.20 " +
            "serial:1581F5BKD23890100A4 wifi:test:12345"
        val clean = Scrub.text(dirty)
        for (secret in listOf("AA:BB:CC", "00:25:DF", "38.2521", "85.7584", "HomeNet", "Charlie", "192.168", "1581F5BKD", "wifi:test:12345")) {
            assertFalse("$secret leaked in: $clean", secret in clean)
        }
        assertTrue(clean, "[device]" in clean)
        assertTrue(clean, "[coord]" in clean)
        assertTrue(clean, "ssid=[redacted]" in clean)
        assertTrue(clean, "[ip]" in clean)
    }

    @Test
    fun `stack frames are kept whole while messages are scrubbed`() {
        val e = IllegalStateException("store hit for wifi:AA:BB:CC:DD:EE:FF named \"Cafe WiFi\"", RuntimeException("cause at 40.7128,-74.0060"))
        val text = Scrub.stackTrace(e)
        assertTrue(text, "IllegalStateException" in text)
        assertTrue(text, "at com.katydid.app.CrashRecordsTest" in text)
        assertTrue(text, "Caused by: java.lang.RuntimeException" in text)
        assertFalse(text, "AA:BB:CC" in text)
        assertFalse(text, "Cafe WiFi" in text)
        assertFalse(text, "40.7128" in text)
        // Line numbers survive: they are what makes a trace useful.
        assertTrue(text, Regex("""\(CrashRecordsTest\.kt:\d+\)""").containsMatchIn(text))
    }

    // ---- records ---------------------------------------------------------------

    @Test
    fun `a record is written, newest first, and only the last ten are kept`() {
        val records = CrashRecords(tmp.newFolder("crash"))
        for (i in 1..13) {
            assertNotNull(records.record(Thread.currentThread(), RuntimeException("boom $i"), nowMs = 1_000L * i))
        }
        val all = records.list()
        assertEquals(CrashRecords.KEEP, all.size)
        assertEquals(13_000L, all.first().timestampMs)
        assertEquals(4_000L, all.last().timestampMs)
        assertTrue(all.first().text.startsWith("Katydid closed unexpectedly"))
        assertTrue(all.first().text.contains("RuntimeException: boom 13"))
    }

    @Test
    fun `the record carries no location, address or network even when the message does`() {
        val records = CrashRecords(tmp.newFolder("crash"))
        val file = records.record(
            Thread("scan wifi:11:22:33:44:55:66"),
            RuntimeException("drone 1581F5BKD23890100A4 at 38.2527,-85.7585 on \"Louisville Free WiFi\" bssid=AA:BB:CC:DD:EE:FF"),
            nowMs = 5_000L,
        )
        val text = file!!.readText()
        for (secret in listOf("11:22:33", "1581F5BKD", "38.2527", "85.7585", "Louisville", "AA:BB:CC")) {
            assertFalse("$secret leaked", secret in text)
        }
    }

    @Test
    fun `seen marker and heartbeat round-trip`() {
        val records = CrashRecords(tmp.newFolder("crash"))
        assertEquals(0L, records.seenUpTo())
        assertNull(records.lastAlive())
        records.markSeen(77_000L)
        records.heartbeat(88_000L)
        assertEquals(77_000L, records.seenUpTo())
        assertEquals(88_000L, records.lastAlive())
    }

    @Test
    fun `the records directory is under no-backup`() {
        assertEquals("crash", CrashRecords.DIR_NAME)
    }

    // ---- exit reasons ------------------------------------------------------------

    @Test
    fun `user-driven exits are not unexpected, everything else is`() {
        for (r in listOf(10, 11, 1, 8, 15, 16)) assertFalse(ExitReasons.label(r), ExitReasons.isUnexpected(r))
        for (r in listOf(3, 4, 5, 6, 9, 12, 13, 14, 0, 2)) assertTrue(ExitReasons.label(r), ExitReasons.isUnexpected(r))
        assertEquals("low memory", ExitReasons.label(3))
        assertEquals("not responding (ANR)", ExitReasons.label(6))
        assertEquals("excessive resource usage", ExitReasons.label(9))
    }

    @Test
    fun `an exit record reads as text with memory in MB`() {
        val r = ExitReasons.ExitRecord(3, "low memory", "", 1_000L, pssKb = 412_000L, rssKb = 520_000L, importance = 100, status = 0, traceExcerpt = null)
        val text = r.asText()
        assertTrue(text, "reason: low memory (3)" in text)
        assertTrue(text, "pss 402 MB, rss 507 MB" in text)
    }

    // ---- resolve + sentences -------------------------------------------------------

    private fun crash(ts: Long) = CrashRecords.Record(ts, "Katydid closed unexpectedly\ntime: x\n", tmp.root)
    private fun exit(ts: Long, reason: Int) =
        ExitReasons.ExitRecord(reason, ExitReasons.label(reason), "", ts, 0, 0, 100, 0, null)

    @Test
    fun `nothing new means no notice`() {
        assertNull(UnexpectedClose.resolve(null, emptyList(), 0L, null, 10L))
        // Already seen.
        assertNull(UnexpectedClose.resolve(crash(5L), listOf(exit(5L, 4)), seenUpTo = 6L, lastAlive = null, nowMs = 10L))
        // Only a user-requested exit.
        assertNull(UnexpectedClose.resolve(null, listOf(exit(5L, 10)), 0L, null, 10L))
    }

    @Test
    fun `our own crash wins and the platform record is attached`() {
        val c = UnexpectedClose.resolve(crash(9_000L), listOf(exit(9_500L, 4)), 0L, null, 20_000L)!!
        assertEquals(9_000L, c.closedAtMs)
        assertEquals("Katydid closed unexpectedly", c.headline)
        assertTrue(c.details.contains("Android closed Katydid"))
        assertTrue(c.details.contains("crash (Java)"))
    }

    @Test
    fun `a platform kill with no exception of ours is reported from the exit record`() {
        val c = UnexpectedClose.resolve(null, listOf(exit(9_000L, 3), exit(2_000L, 6)), 0L, lastAlive = 8_000L, nowMs = 20_000L)!!
        assertEquals(9_000L, c.closedAtMs)
        assertTrue(c.details.contains("low memory"))
        // Zero timestamp falls back to the heartbeat.
        val z = UnexpectedClose.resolve(null, listOf(exit(0L, 3)), -1L, lastAlive = 8_000L, nowMs = 20_000L)!!
        assertEquals(8_000L, z.closedAtMs)
    }

    private fun at(h: Int, m: Int, dayOffset: Int = 0): Long {
        val cal = java.util.Calendar.getInstance(ny)
        cal.set(2026, 11, 28 + dayOffset, h, m, 0); cal.set(java.util.Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    @Test
    fun `the gap sentence reads as a person says it`() {
        assertEquals("Not listening from 6:44 to 6:52 PM", UnexpectedClose.gapSentence(at(18, 44), at(18, 52), ny))
        assertEquals("Not listening from 11:58 AM to 12:05 PM", UnexpectedClose.gapSentence(at(11, 58), at(12, 5), ny))
        assertEquals("Not listening from Dec 28, 11:50 PM to Dec 29, 7:10 AM", UnexpectedClose.gapSentence(at(23, 50), at(7, 10, dayOffset = 1), ny))
    }
}
