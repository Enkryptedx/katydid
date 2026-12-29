package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Item 5: the queue behind "Download all", and the debug hook that makes it testable on glass. */
class DownloadQueueTest {

    private fun state(dir: File = java.nio.file.Files.createTempDirectory("maps").toFile()): StateMapsState {
        val store = StateMapStore(dir)
        return StateMapsState(store, StateMapDownloader(store, { StateMapDownloader.NetworkState(true, false) }))
    }

    @Test
    fun `the queue is every published state not already here`() {
        assertEquals(StateMapCatalog.available.size, state().missing().size)
    }

    @Test
    fun `a debug build can narrow the queue to a few small states`() {
        val s = state()
        s.queueLimit = { setOf("DC", "DE", "VT") }
        assertEquals(listOf("DC", "DE", "VT"), s.missing().map { it.code }.sorted())
        // Those three really are small, which is the point of choosing them.
        assertTrue(s.missing().sumOf { it.sizeBytes } < 100_000_000L)
        // An empty or absent limit leaves the queue alone.
        s.queueLimit = { emptySet() }
        assertEquals(StateMapCatalog.available.size, s.missing().size)
        s.queueLimit = { null }
        assertEquals(StateMapCatalog.available.size, s.missing().size)
    }

    @Test
    fun `the hook is debug-only and reads a file, not a setting`() {
        val src = File("src/main/java/com/katydid/app/StateMapDownloader.kt").readText()
        assertTrue(src.contains("if (!BuildConfig.DEBUG) {"))
        assertTrue(src.contains("""java.io.File(context.filesDir, "debug-states")"""))
        // Already-installed states never re-enter the queue.
        val dir = java.nio.file.Files.createTempDirectory("maps").toFile()
        File(dir, "DC-20261228.pmtiles").writeBytes(ByteArray(64) { 1 })
        val s = state(dir)
        s.queueLimit = { setOf("DC", "DE", "VT") }
        assertEquals(listOf("DE", "VT"), s.missing().map { it.code }.sorted())
    }
}
