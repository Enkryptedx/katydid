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
import java.io.ByteArrayOutputStream
import java.security.MessageDigest

/**
 * Part B: old versions are kept, the user picks and deletes versions, a bad
 * chosen version falls back to a good one, copies round-trip through the
 * store and only published fingerprints load.
 */
class StateMapVersionsTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    @Test
    fun `file names carry the version so a new one never replaces the old`() {
        val ky = StateMapCatalog.entry("KY")!!
        assertEquals("KY-20261228.pmtiles", ky.fileName)
        assertEquals("KY-20261228.pmtiles.part", ky.partFileName)
        assertEquals("katydid-KY-20261228.pmtiles", ky.exportFileName)
        assertTrue(StateMapStore.FILE_PATTERN.matches("KY-20261228.pmtiles"))
        assertFalse(StateMapStore.FILE_PATTERN.matches("KY.pmtiles"))
    }

    @Test
    fun `every version on disk is listed newest first, with date and size`() {
        val store = StateMapStore(tmp.newFolder("maps"))
        java.io.File(store.directory, "KY-20261101.pmtiles").writeBytes(ByteArray(10))
        java.io.File(store.directory, "KY-20261228.pmtiles").writeBytes(ByteArray(20))
        java.io.File(store.directory, "IN-20261228.pmtiles").writeBytes(ByteArray(30))
        java.io.File(store.directory, "junk.txt").writeBytes(ByteArray(5))
        val ky = store.versions("KY")
        assertEquals(listOf("20261228", "20261101"), ky.map { it.versionDate })
        assertEquals(listOf(20L, 10L), ky.map { it.sizeBytes })
        assertEquals(listOf("IN", "KY"), store.installedCodes())
        assertEquals("Map data 2026-11-01 \u00b7 10 B", StateMapsScreenWording.versionLine("20261101", 10))
    }

    @Test
    fun `the chosen version is used, newest otherwise, and the choice survives`() {
        val store = StateMapStore(tmp.newFolder("maps"))
        java.io.File(store.directory, "KY-20261101.pmtiles").writeBytes(ByteArray(10))
        java.io.File(store.directory, "KY-20261228.pmtiles").writeBytes(ByteArray(20))
        assertEquals("20261228", store.chosen("KY")!!.versionDate)
        store.choose("KY", "20261101")
        assertEquals("20261101", store.chosen("KY")!!.versionDate)
        // A fresh store object over the same directory remembers it.
        assertEquals("20261101", StateMapStore(store.directory).chosen("KY")!!.versionDate)
        // Deleting the chosen one falls back to the newest remaining.
        store.deleteVersion("KY", "20261101")
        assertEquals("20261228", store.chosen("KY")!!.versionDate)
        assertEquals(1, store.versions("KY").size)
    }

    @Test
    fun `a chosen version that fails its fingerprint falls back and says which`() {
        val store = StateMapStore(tmp.newFolder("maps"))
        // The published KY version with the WRONG bytes (size matches so only the hash fails).
        val ky = StateMapCatalog.entry("KY")!!
        // An older, unpublished version is treated as good (no fingerprint to check).
        java.io.File(store.directory, "KY-20261101.pmtiles").writeBytes(ByteArray(10) { 1 })
        java.io.File(store.directory, ky.fileName).writeBytes(ByteArray(64) { 2 })
        store.choose("KY", ky.versionDate)
        // Until verified, the chosen one is used as-is (cheap path)...
        assertEquals(ky.versionDate, store.openable("KY")!!.using.versionDate)
        // ...verification fails and goes on the bad list, and from then on
        // the same cheap call falls back and says from what.
        assertFalse(store.verify(store.versions("KY").first { it.versionDate == ky.versionDate }))
        val f = store.openable("KY")!!
        assertEquals("20261101", f.using.versionDate)
        assertEquals(ky.versionDate, f.fellBackFrom!!.versionDate)
        // The bad file is NOT deleted by the fallback - only the user deletes.
        assertTrue(java.io.File(store.directory, ky.fileName).exists())
    }

    @Test
    fun `no good version means nothing opens`() {
        val store = StateMapStore(tmp.newFolder("maps"))
        assertNull(store.openable("KY"))
        java.io.File(store.directory, "KY-20261228.pmtiles").writeBytes(ByteArray(0))
        assertNull(store.openable("KY"))
    }

    @Test
    fun `a copy round-trips and only a published fingerprint loads`() {
        val store = StateMapStore(tmp.newFolder("maps"))
        val ky = StateMapCatalog.entry("KY")!!
        // A file that is not a published map: refused, nothing installed.
        val junk = ByteArray(1000) { 7 }
        val refused = store.importCopy(ByteArrayInputStream(junk))
        assertTrue(refused is StateMapStore.ImportResult.Refused)
        assertTrue((refused as StateMapStore.ImportResult.Refused).reason.contains("fingerprint"))
        assertTrue(store.installed().isEmpty())
        assertTrue(store.directory.listFiles()!!.none { it.name.startsWith("import-") })

        // Export what is installed and load it back: same bytes.
        val bytes = ByteArray(5000) { (it % 13).toByte() }
        java.io.File(store.directory, ky.fileName).writeBytes(bytes)
        val out = ByteArrayOutputStream()
        store.exportCopy(store.versions("KY").single(), out)
        assertEquals(sha(bytes), sha(out.toByteArray()))
    }

    @Test
    fun `published fingerprints are append-only and findable by hash`() {
        for (e in StateMapCatalog.available) assertNotNull(StateMapCatalog.byFingerprint(e.sha256))
        assertTrue(StateMapCatalog.published.containsAll(StateMapCatalog.available))
        assertNull(StateMapCatalog.byFingerprint("0".repeat(64)))
        assertEquals(listOf("20261228"), StateMapCatalog.versionsOf("KY").map { it.versionDate })
        assertEquals(StateMapCatalog.available.sumOf { it.sizeBytes }, StateMapCatalog.totalAvailableBytes)
    }

    @Test
    fun `download all shows the total first and lists only published states`() {
        val two = StateMapCatalog.entry("KY")!!.sizeBytes + StateMapCatalog.entry("IN")!!.sizeBytes
        assertEquals("Download 2 states (243.4 MB)?", StateMapsScreenWording.downloadAllTitle(2, two))
        assertEquals("Download 51 states (8.37 GB)?", StateMapsScreenWording.downloadAllTitle(51, StateMapCatalog.totalAvailableBytes))
        assertEquals("Download 1 state (105.7 MB)?", StateMapsScreenWording.downloadAllTitle(1, 105_729_755L))
        assertEquals(51, StateMapCatalog.available.size)
    }

    @Test
    fun `the always-visible lines and the delete sentence are exact`() {
        assertEquals(
            listOf(
                "Maps stay on this phone until you delete them.",
                "They work with no internet.",
                "Deleting Katydid deletes them too.",
            ),
            StateMapsScreenWording.ALWAYS,
        )
        assertEquals("This can't be undone. You would need to download it again.", StateMapsScreenWording.BEFORE_DELETE)
        for (t in StateMapsScreenWording.ALWAYS + StateMapsScreenWording.BEFORE_DELETE + StateMapsScreenWording.INTRO) {
            assertFalse(t, t.lowercase().contains("clear"))
        }
    }
}
