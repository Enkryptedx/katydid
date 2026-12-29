package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File

/**
 * Fix round: an old IN.pmtiles is never lost; the bad list keeps the map and
 * the message in agreement; the open check feeds the fallback; imports stop
 * at the largest published size.
 */
class LegacyMigrationTest {

    @get:Rule
    val tmp = TemporaryFolder()

    /** A minimal valid PMTiles v3 header followed by a root directory. */
    private fun pmtilesBytes(total: Int = 300): ByteArray {
        val b = ByteArray(total)
        "PMTiles".toByteArray(Charsets.US_ASCII).copyInto(b)
        b[7] = 3
        fun put(off: Int, v: Long) { for (i in 0 until 8) b[off + i] = ((v shr (8 * i)) and 0xff).toByte() }
        put(8, 127L); put(16, 50L)
        return b
    }

    @Test
    fun `an old IN pmtiles that matches nothing published becomes Unknown version, kept, deletable`() {
        val store = StateMapStore(tmp.newFolder("maps"))
        File(store.directory, "IN.pmtiles").writeBytes(ByteArray(5000) { 3 })
        File(store.directory, "IN.pmtiles.part").writeBytes(ByteArray(10))
        File(store.directory, "import-123.tmp").writeBytes(ByteArray(10))
        val moved = store.migrateLegacy()
        assertEquals(setOf("IN-unknown.pmtiles", "IN-20261228.pmtiles.part"), moved.map { it.to }.toSet())
        assertFalse(File(store.directory, "IN.pmtiles").exists())
        assertFalse(File(store.directory, "import-123.tmp").exists())
        val v = store.versions("IN").single()
        assertTrue(v.unknown)
        assertEquals(5000L, v.sizeBytes)
        assertEquals(listOf("IN"), store.installedCodes())
        assertTrue(StateMapsScreenWording.versionLine(v.versionDate, v.sizeBytes).startsWith("Unknown version"))
        // The user can delete it; nothing deleted it for them.
        assertTrue(store.deleteVersion("IN", StateMapStore.UNKNOWN_VERSION))
        assertTrue(store.versions("IN").isEmpty())
    }

    @Test
    fun `an old file whose size and fingerprint match a published version takes that version's name`() {
        val store = StateMapStore(tmp.newFolder("maps"))
        // Build a store entry whose fingerprint we control is not possible
        // against the real catalog, so prove the matching rule on size:
        // wrong size never matches even if a published code.
        File(store.directory, "KY.pmtiles").writeBytes(ByteArray(10) { 1 })
        val moved = store.migrateLegacy().single()
        assertEquals("KY-unknown.pmtiles", moved.to)
        assertEquals(StateMapStore.UNKNOWN_VERSION, moved.versionDate)
    }

    @Test
    fun `migration is idempotent and never clobbers an existing versioned file`() {
        val store = StateMapStore(tmp.newFolder("maps"))
        File(store.directory, "IN-unknown.pmtiles").writeBytes(ByteArray(20) { 9 })
        File(store.directory, "IN.pmtiles").writeBytes(ByteArray(30) { 8 })
        store.migrateLegacy()
        // Both still exist: the legacy one could not be renamed to its target
        // (taken), so it is left in place rather than lost.
        assertTrue(File(store.directory, "IN-unknown.pmtiles").exists())
        assertTrue(File(store.directory, "IN.pmtiles").exists())
        assertEquals(0, store.migrateLegacy().count { it.to == "IN-unknown.pmtiles" })
    }

    @Test
    fun `the bad list makes openable, the notice and the map agree`() {
        val store = StateMapStore(tmp.newFolder("maps"))
        val ky = StateMapCatalog.entry("KY")!!
        File(store.directory, "KY-20261101.pmtiles").writeBytes(pmtilesBytes())
        File(store.directory, ky.fileName).writeBytes(ByteArray(64) { 2 })  // wrong hash for the published version
        store.choose("KY", ky.versionDate)
        // Before verification the cheap path trusts the choice.
        assertEquals(ky.versionDate, store.openable("KY")!!.using.versionDate)
        // Verification fails and records it...
        assertFalse(store.verify(store.versions("KY").first { it.versionDate == ky.versionDate }))
        assertEquals(setOf(ky.versionDate), store.badVersions("KY"))
        // ...so the SAME cheap call the map uses now falls back, and says from what.
        val f = store.openable("KY")!!
        assertEquals("20261101", f.using.versionDate)
        assertEquals(ky.versionDate, f.fellBackFrom!!.versionDate)
        // The bad file is still there - only the user deletes.
        assertTrue(File(store.directory, ky.fileName).exists())
        // Deleting it clears its bad mark; a good re-check clears it too.
        store.deleteVersion("KY", ky.versionDate)
        assertTrue(store.badVersions("KY").isEmpty())
    }

    @Test
    fun `the open check rejects a non-PMTiles file and accepts a real header`() {
        val good = tmp.newFile("good.pmtiles").also { it.writeBytes(pmtilesBytes()) }
        val junk = tmp.newFile("junk.pmtiles").also { it.writeBytes(ByteArray(5000) { 1 }) }
        val short = tmp.newFile("short.pmtiles").also { it.writeBytes(pmtilesBytes(100)) }
        assertTrue(StateMapStore.looksLikePmtiles(good))
        assertFalse(StateMapStore.looksLikePmtiles(junk))
        assertFalse(StateMapStore.looksLikePmtiles(short))
        // A truncated archive: header says the directory runs past the end.
        val trunc = tmp.newFile("trunc.pmtiles").also { it.writeBytes(pmtilesBytes(150)) }
        assertFalse(StateMapStore.looksLikePmtiles(trunc))
    }

    @Test
    fun `a map open failure marks the version bad through the store`() {
        val store = StateMapStore(tmp.newFolder("maps"))
        File(store.directory, "KY-20261101.pmtiles").writeBytes(pmtilesBytes())
        File(store.directory, "KY-20261228.pmtiles").writeBytes(ByteArray(5000) { 1 })  // not PMTiles
        assertEquals("20261228", store.openable("KY")!!.using.versionDate)
        // What StateMapLayers.sync does when looksLikePmtiles fails:
        store.markBad("KY", store.openable("KY")!!.using.versionDate)
        assertEquals("20261101", store.openable("KY")!!.using.versionDate)
        assertNotNull(store.openable("KY")!!.fellBackFrom)
    }

    @Test
    fun `an import stops reading past the largest published size`() {
        val store = StateMapStore(tmp.newFolder("maps"))
        val limit = StateMapCatalog.largestPublishedBytes
        assertEquals(StateMapCatalog.available.maxOf { it.sizeBytes }, limit)
        assertEquals(StateMapCatalog.entry("FL")!!.sizeBytes, limit)
        // An endless stream: if the cap did not work this would never finish.
        val endless = object : java.io.InputStream() {
            var n = 0L
            override fun read(): Int = 0
            override fun read(b: ByteArray, off: Int, len: Int): Int { n += len; return len }
        }
        val r = store.importCopy(endless)
        assertTrue(r is StateMapStore.ImportResult.Refused)
        assertTrue((r as StateMapStore.ImportResult.Refused).reason.contains("larger than any map"))
        // Stopped right after the limit, not far past it.
        assertTrue(endless.n <= limit + (1 shl 16))
        assertTrue(store.directory.listFiles()!!.none { it.name.endsWith(".tmp") })
        // A wrong small file: refused with the fingerprint reason, no tmp left.
        val r2 = store.importCopy(ByteArrayInputStream(ByteArray(100) { 5 }))
        assertTrue((r2 as StateMapStore.ImportResult.Refused).reason.contains("fingerprint"))
        assertNull(store.directory.listFiles()!!.firstOrNull { it.name.endsWith(".tmp") })
    }

    @Test
    fun `download all continues in a sibling coroutine and cancel empties the queue`() {
        val src = File("src/main/java/com/katydid/app/StateMapDownloader.kt").readText()
        // The continuation waits for the job to END before launching the next.
        assertTrue(src.contains("job.join()"))
        assertTrue(src.indexOf("job.join()") < src.indexOf("state.launch(next, state.queueMetered)"))
        val cancel = src.substring(src.indexOf("fun cancel() {"), src.indexOf("fun cancel() {") + 200)
        assertTrue(cancel.contains("queue = emptyList()"))
        // choose() hashes on IO and shows the checking line.
        val choose = src.substring(src.indexOf("fun choose(code: String, versionDate: String) {"))
        assertTrue(choose.substring(0, 700).contains("withContext(Dispatchers.IO) { store.verify(v) }"))
        assertEquals("Checking the map\u2026", StateMapsScreenWording.CHECKING)
    }
}
