package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest

/**
 * The store's promises: a download lands beside the installed map, is
 * verified by size and SHA-256 against the catalog, and only then replaces
 * it; a bad file is deleted and the old map stays; nothing but the user's
 * Delete removes a good map.
 */
class StateMapStoreTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun sha(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private val good = ByteArray(5_000) { (it * 7).toByte() }

    private fun entry(bytes: ByteArray = good) = StateMapEntry(
        code = "KY",
        name = "Kentucky",
        versionDate = "20261228",
        sizeBytes = bytes.size.toLong(),
        url = "https://example.invalid/KY.pmtiles",
        sha256 = sha(bytes),
    )

    @Test
    fun `a verified part is installed and the part is gone`() {
        val store = StateMapStore(tmp.newFolder("maps"))
        val e = entry()
        store.partFile(e).writeBytes(good)
        assertFalse(store.isInstalled(e))
        assertEquals(StateMapStore.Verdict.Installed, store.promote(e))
        assertTrue(store.isInstalled(e))
        assertFalse(store.partFile(e).exists())
        assertEquals(listOf("KY"), store.installedCodes())
    }

    @Test
    fun `a wrong hash is deleted and the old map stays`() {
        val store = StateMapStore(tmp.newFolder("maps"))
        val e = entry()
        store.installedFile(e).writeBytes(good)
        val oldHash = StateMapStore.sha256(store.installedFile(e))
        // Same length, different bytes: the size check passes, the hash must not.
        val swapped = good.copyOf().also { it[100] = (it[100] + 1).toByte() }
        store.partFile(e).writeBytes(swapped)
        val verdict = store.promote(e)
        assertTrue(verdict is StateMapStore.Verdict.WrongHash)
        assertFalse(store.partFile(e).exists())
        assertTrue(store.isInstalled(e))
        assertEquals(oldHash, StateMapStore.sha256(store.installedFile(e)))
    }

    @Test
    fun `a wrong size is deleted before any hashing`() {
        val store = StateMapStore(tmp.newFolder("maps"))
        val e = entry()
        store.partFile(e).writeBytes(good.copyOf(4_000))
        val verdict = store.promote(e)
        assertEquals(StateMapStore.Verdict.WrongSize(4_000L, 5_000L), verdict)
        assertFalse(store.partFile(e).exists())
        assertFalse(store.isInstalled(e))
    }

    @Test
    fun `a new version replaces the old one only after it verifies`() {
        val store = StateMapStore(tmp.newFolder("maps"))
        val old = ByteArray(3_000) { 1 }
        store.installedFile(entry(old)).writeBytes(old)
        val e = entry(good)
        store.partFile(e).writeBytes(good)
        // Both exist side by side until promote.
        assertTrue(store.installedFile(e).exists() && store.partFile(e).exists())
        assertEquals(StateMapStore.Verdict.Installed, store.promote(e))
        assertEquals(sha(good), StateMapStore.sha256(store.installedFile(e)))
    }

    @Test
    fun `discarding a partial never touches the installed map`() {
        val store = StateMapStore(tmp.newFolder("maps"))
        val e = entry()
        store.installedFile(e).writeBytes(good)
        store.partFile(e).writeBytes(ByteArray(10))
        store.discardPartial(e)
        assertFalse(store.partFile(e).exists())
        assertTrue(store.isInstalled(e))
        assertEquals(0L, store.partialBytes(e))
    }

    @Test
    fun `only delete removes a good map`() {
        val store = StateMapStore(tmp.newFolder("maps"))
        val e = entry()
        store.installedFile(e).writeBytes(good)
        assertEquals(StateMapStore.Verdict.Missing, store.promote(e))
        assertTrue(store.isInstalled(e))
        assertTrue(store.delete(e))
        assertFalse(store.isInstalled(e))
        assertEquals(emptyList<String>(), store.installedCodes())
    }

    @Test
    fun `the maps directory is under the no-backup files dir`() {
        // The constructor that takes a Context builds File(noBackupFilesDir, DIR_NAME);
        // pin the name so a rename cannot silently move maps into a backed-up dir.
        assertEquals("state-maps", StateMapStore.DIR_NAME)
        val f = File(tmp.root, StateMapStore.DIR_NAME)
        StateMapStore(f)
        assertTrue(f.isDirectory)
    }
}
