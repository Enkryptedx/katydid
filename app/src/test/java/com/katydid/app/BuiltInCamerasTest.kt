package com.katydid.app

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest
import java.util.zip.GZIPInputStream

/** Item 2: the camera list travels inside the app, and says how old it really is. */
@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
class BuiltInCamerasTest {

    private val gz = File("src/main/assets/${BuiltInCameras.ASSET}")
    private val metaFile = File("src/main/assets/cameras-us.meta.json")
    private val meta by lazy { JSONObject(metaFile.readText()) }

    @Test
    fun `the list is in the app, compressed, with its real date`() {
        assertTrue("the gzipped list is missing", gz.isFile)
        assertTrue("the record beside it is missing", metaFile.isFile)
        assertTrue("a 12 MB list should compress well", gz.length() < 3_000_000L)
        assertEquals(gz.length(), meta.getLong("gzipBytes"))
        // A date, not a build stamp: it is the day the data was harvested.
        assertTrue(meta.getString("date"), Regex("^\\d{4}-\\d{2}-\\d{2}$").matches(meta.getString("date")))
        assertTrue(meta.getLong("epochMs") > 0L)
        assertTrue(meta.getInt("count") > 100_000)
        // The credit travels with the data.
        assertTrue(meta.getString("attribution").contains("OpenStreetMap"))
        assertTrue(meta.getString("attribution").contains("ODbL"))
    }

    @Test
    fun `the bundled bytes are the real list and the app can read them`() {
        val raw = GZIPInputStream(gz.inputStream().buffered()).use { it.readBytes() }
        assertEquals(meta.getLong("bytes"), raw.size.toLong())
        val sha = MessageDigest.getInstance("SHA-256").digest(raw)
            .joinToString("") { "%02x".format(it) }
        assertEquals(meta.getString("sha256"), sha)
        // The app's own parser, over the same stream it will use on a phone.
        val index = GZIPInputStream(gz.inputStream().buffered()).use { CameraIndex.parse(it) }
        assertEquals(meta.getInt("count"), index.size)
        assertTrue(index.size > 100_000)
    }

    @Test
    fun `whichever is newer`() {
        val builtIn = 1_000_000L
        assertEquals(DatasetWording.Use.BUILT_IN, DatasetWording.pick(builtIn, null))
        assertEquals(DatasetWording.Use.BUILT_IN, DatasetWording.pick(builtIn, builtIn - 1))
        assertEquals(DatasetWording.Use.BUILT_IN, DatasetWording.pick(builtIn, builtIn))
        assertEquals(DatasetWording.Use.DOWNLOAD, DatasetWording.pick(builtIn, builtIn + 1))
        assertEquals(DatasetWording.Use.DOWNLOAD, DatasetWording.pick(null, 5L))
        assertEquals(DatasetWording.Use.BUILT_IN, DatasetWording.pick(null, null))
    }

    @Test
    fun `the built-in copy is never updated today`() {
        // Even on the day it was built.
        assertEquals(" \u00b7 built in, 2026-12-28", DatasetWording.ageSuffix(0L, true, "2026-12-28"))
        assertEquals(" \u00b7 built in, 2026-12-28", DatasetWording.ageSuffix(3L, true, "2026-12-28"))
        assertFalse(DatasetWording.ageSuffix(0L, true, "2026-12-28").contains("updated today"))
        assertFalse(DatasetWording.settingsLine(0L, true, "2026-12-28").contains("updated today"))
        // A dated list says what the data IS, and when it was last fetched,
        // as two separate facts.
        assertEquals(" \u00b7 2026-12-29 \u00b7 checked today", DatasetWording.ageSuffix(0L, false, "2026-12-29"))
        assertEquals(" \u00b7 2026-12-28 \u00b7 checked yesterday", DatasetWording.ageSuffix(1L, false, "2026-12-28"))
        assertEquals(" \u00b7 2026-12-26 \u00b7 checked 3 days ago", DatasetWording.ageSuffix(3L, false, "2026-12-26"))
        // A download with no date of its own claims none.
        assertEquals(
            " \u00b7 downloaded Dec 29",
            DatasetWording.ageSuffix(0L, false, null, downloadedOn = "2026-12-29"),
        )
        assertEquals("", DatasetWording.ageSuffix(null, false, null))
    }

    @Test
    fun `settings always shows the real date`() {
        assertEquals("Camera list: 2026-12-28 (built in)", DatasetWording.settingsLine(1L, true, "2026-12-28"))
        assertEquals("Camera list: 2026-12-29 \u00b7 checked today", DatasetWording.settingsLine(0L, false, "2026-12-29"))
        assertEquals("Camera list: 2026-12-26 \u00b7 checked 3 days ago", DatasetWording.settingsLine(3L, false, "2026-12-26"))
        // No date in the file: say when it arrived, claim nothing about the data.
        assertEquals(
            "Camera list: downloaded Dec 29",
            DatasetWording.settingsLine(0L, false, null, downloadedOn = "2026-12-29"),
        )
        assertEquals("Dec 29", DatasetWording.shortDate("2026-12-29"))
        assertEquals("Jan 1", DatasetWording.shortDate("2027-01-01"))
        assertNull(DatasetWording.shortDate(null))
        assertEquals("Camera list: none yet", DatasetWording.settingsLine(null, false, null))
    }

    @Test
    fun `a damaged download falls back to the built-in copy and says so`() {
        val line = DatasetWording.fellBackLine("2026-12-28")
        assertTrue(line, line.contains("damaged"))
        assertTrue(line, line.contains("built-in"))
        assertTrue(line, line.contains("2026-12-28"))
        val source = File("src/main/java/com/katydid/app/CameraData.kt").readText()
        // The damaged file is deleted, the built-in copy is loaded, and the flag is set.
        assertTrue(source.contains("file.delete()\n            if (loadBuiltIn(builtIn)) {\n                fellBackToBuiltIn = true"))
        assertTrue(source.contains("DatasetWording.pick("))
        assertTrue(File("src/main/java/com/katydid/app/MainActivity.kt").readText()
            .contains("mapNotice = DatasetWording.fellBackLine(dataset.dataDate)"))
    }
}
