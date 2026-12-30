package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The harvest date is read from the header alone.
 *
 * The first version parsed the whole twelve-megabyte list to get one field
 * and then threw the result away, so every start read the file twice.
 */
@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
class HeaderDateTest {

    private fun tempFile(text: String): File =
        File.createTempFile("cameras", ".json").apply { writeText(text) }

    @Test
    fun `the date is found without reading a single camera row`() {
        // The rows after the header are deliberate nonsense. If the date comes
        // back, the reader stopped at the end of the header - which is the
        // whole point.
        val file = tempFile(
            """[{"tables":{"mf":["Axon"]},"date":"2026-12-28"}, NOT VALID JSON AT ALL ]""",
        )
        assertEquals("2026-12-28", CameraIndex.readDataDate(file))
        // And the full parser really does choke on those rows, so the two are
        // not quietly doing the same work. (Checked under Robolectric, where
        // android.util.JsonReader is the real thing - without it every read
        // returns null and runCatching hides the reason.)
        assertTrue(runCatching { CameraIndex.parse(file) }.isFailure)
        file.delete()
    }

    @Test
    fun `a file with no date gives none, and so does a damaged one`() {
        val undated = tempFile("""[{"tables":{"mf":["Axon"]}},{"lat":1.0,"lon":2.0}]""")
        assertNull(CameraIndex.readDataDate(undated))
        undated.delete()

        val damaged = tempFile("""{ this is not a list""")
        assertNull(CameraIndex.readDataDate(damaged))
        damaged.delete()

        val empty = tempFile("")
        assertNull(CameraIndex.readDataDate(empty))
        empty.delete()

        val emptyList = tempFile("[]")
        assertNull(CameraIndex.readDataDate(emptyList))
        emptyList.delete()
    }

    @Test
    fun `the real shipped list is dated, and reads the same both ways`() {
        val bundled = File("src/main/assets/" + BuiltInCameras.ASSET)
        assertTrue(bundled.isFile)
        val raw = java.util.zip.GZIPInputStream(bundled.inputStream().buffered()).use { it.readBytes() }
        val copy = tempFile(raw.toString(Charsets.UTF_8))
        assertEquals("2026-12-28", CameraIndex.readDataDate(copy))
        // The cheap read and the full parse agree about the date.
        assertEquals(CameraIndex.parse(copy).dataDate, CameraIndex.readDataDate(copy))
        copy.delete()
    }

    @Test
    fun `the list is no longer read twice to find its date`() {
        val source = File("src/main/java/com/katydid/app/CameraData.kt").readText()
        assertTrue(source.contains("val downloadDate = if (haveDownload) CameraIndex.readDataDate(file) else null"))
        assertTrue("the double parse is gone", !source.contains("CameraIndex.parse(file).dataDate"))
    }

    @Test
    fun `an alert's time is set whenever it fires, and dropped when it expires`() {
        val main = File("src/main/java/com/katydid/app/MainActivity.kt").readText()
        // Set every time, never kept from a previous visit.
        assertTrue(main.contains("radioAlertFiredAt[device.key] = SystemClock.elapsedRealtime()"))
        assertTrue("getOrPut kept a stale time for ever", !main.contains("radioAlertFiredAt.getOrPut"))
        // Removed on both paths that retire an alert.
        assertEquals(2, Regex("radioAlertFiredAt\\.keys\\.removeAll").findAll(main).count())
        // Four mentions by key: the write when it fires, and three reads at
        // the sites that decide which buzz plays.
        // The old name claimed something that was no longer true.
        assertTrue(!main.contains("radioAlertFirstFired"))
        // All three decision sites read the new map.
        assertEquals(4, Regex("radioAlertFiredAt\\[").findAll(main).count())
    }
}
