package com.katydid.app

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import kotlin.concurrent.thread

/**
 * The download rules, then a real transfer against a local HTTP server that
 * drops the connection halfway and is asked to resume.
 */
class StateMapDownloadTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val body = ByteArray(300_000) { (it % 251).toByte() }
    private val digest = MessageDigest.getInstance("SHA-256").digest(body).joinToString("") { "%02x".format(it) }

    private lateinit var server: ServerSocket
    private var port = 0

    /** Bytes the server sends before cutting the connection; null = whole file. */
    @Volatile
    private var cutAfter: Int? = null

    /** Whether the server honours Range (206) or ignores it (200). */
    @Volatile
    private var honourRange = true

    private val rangesSeen = mutableListOf<String?>()

    /**
     * A dozen-line HTTP/1.0 server on a plain socket: `com.sun.net.httpserver`
     * is not on the Android unit-test classpath. Answers GET /KY.pmtiles with
     * 206 (Range honoured) or 200, optionally cutting the body short; anything
     * else is 404.
     */
    @Before
    fun startServer() {
        server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        port = server.localPort
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val socket = try { server.accept() } catch (_: Exception) { break }
                thread(isDaemon = true) { serve(socket) }
            }
        }
    }

    private fun serve(socket: Socket) = socket.use { s ->
        val reader = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.ISO_8859_1))
        val requestLine = reader.readLine() ?: return
        var range: String? = null
        while (true) {
            val line = reader.readLine() ?: break
            if (line.isEmpty()) break
            if (line.startsWith("Range:", ignoreCase = true)) range = line.substringAfter(":").trim()
        }
        val path = requestLine.split(" ").getOrNull(1) ?: "/"
        val out = s.getOutputStream()
        if (path != "/KY.pmtiles") {
            out.write("HTTP/1.0 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
            out.flush()
            return
        }
        synchronized(rangesSeen) { rangesSeen += range }
        var from = 0
        val head = StringBuilder()
        if (range != null && honourRange) {
            from = Regex("bytes=(\\d+)-").find(range)!!.groupValues[1].toInt()
            head.append("HTTP/1.0 206 Partial Content\r\n")
            head.append("Content-Range: bytes $from-${body.size - 1}/${body.size}\r\n")
            head.append("Content-Length: ${body.size - from}\r\n")
        } else {
            head.append("HTTP/1.0 200 OK\r\n")
            head.append("Content-Length: ${body.size}\r\n")
        }
        head.append("Content-Type: application/octet-stream\r\nConnection: close\r\n\r\n")
        out.write(head.toString().toByteArray(Charsets.ISO_8859_1))
        val end = cutAfter?.let { minOf(body.size, from + it) } ?: body.size
        out.write(body, from, end - from)
        out.flush()
        // Returning closes the socket: a short body reads as a dropped connection.
    }

    @After
    fun stopServer() {
        server.close()
    }

    private fun entry(path: String = "/KY.pmtiles") = StateMapEntry(
        code = "KY", name = "Kentucky", versionDate = "20261228",
        sizeBytes = body.size.toLong(), url = "http://127.0.0.1:$port$path", sha256 = digest,
    )

    private fun downloader(store: StateMapStore, online: Boolean = true, metered: Boolean = false, offlineOnly: Boolean = false) =
        StateMapDownloader(store, { StateMapDownloader.NetworkState(online, metered) }, { offlineOnly })

    @Test
    fun `Never use the internet refuses before the network is asked and keeps the part`() = kotlinx.coroutines.runBlocking {
        val store = StateMapStore(tmp.newFolder("m"))
        val entry = StateMapCatalog.entry("KY")!!
        store.partFile(entry).writeBytes(ByteArray(1234))
        val seen = ArrayList<StateMapStatus>()
        val r = downloader(store, online = true, offlineOnly = true).download(entry, allowMetered = true) { seen += it }
        assertTrue(r is StateMapStatus.Failed)
        assertEquals(Settings.BLOCKED_BY_OFFLINE, (r as StateMapStatus.Failed).reason)
        assertEquals(1234L, store.partialBytes(entry))
    }

    // ---- policy ---------------------------------------------------------------

    @Test
    fun `WiFi only by default, metered only when allowed, space checked with a margin`() {
        val e = entry()
        val free = e.sizeBytes + StateMapPolicy.FREE_SPACE_MARGIN_BYTES
        assertEquals(StateMapPolicy.StartCheck.Ok, StateMapPolicy.startCheck(e, 0L, free, online = true, metered = false, allowMetered = false))
        assertEquals(StateMapPolicy.StartCheck.MeteredNetwork, StateMapPolicy.startCheck(e, 0L, free, online = true, metered = true, allowMetered = false))
        assertEquals(StateMapPolicy.StartCheck.Ok, StateMapPolicy.startCheck(e, 0L, free, online = true, metered = true, allowMetered = true))
        assertEquals(StateMapPolicy.StartCheck.Offline, StateMapPolicy.startCheck(e, 0L, free, online = false, metered = false, allowMetered = true))
        val short = StateMapPolicy.startCheck(e, 0L, free - 1, online = true, metered = false, allowMetered = false)
        assertTrue(short is StateMapPolicy.StartCheck.NotEnoughSpace)
        // A resumable part reduces what is still needed.
        assertEquals(StateMapPolicy.StartCheck.Ok, StateMapPolicy.startCheck(e, 100_000L, free - 100_000L, online = true, metered = false, allowMetered = false))
    }

    @Test
    fun `resume decision trusts only a matching 206`() {
        val total = 300_000L
        assertEquals(StateMapPolicy.Resume.Append(120_000L), StateMapPolicy.resumeDecision(120_000L, 206, "bytes 120000-299999/300000", 180_000L, total))
        assertEquals(StateMapPolicy.Resume.Restart, StateMapPolicy.resumeDecision(120_000L, 200, null, 300_000L, total))
        assertEquals(StateMapPolicy.Resume.Restart, StateMapPolicy.resumeDecision(0L, 200, null, -1L, total))
        assertTrue(StateMapPolicy.resumeDecision(120_000L, 206, "bytes 0-299999/300000", 300_000L, total) is StateMapPolicy.Resume.Refuse)
        assertTrue(StateMapPolicy.resumeDecision(120_000L, 206, null, 180_000L, total) is StateMapPolicy.Resume.Refuse)
        assertTrue(StateMapPolicy.resumeDecision(120_000L, 206, "bytes 120000-399999/400000", 280_000L, total) is StateMapPolicy.Resume.Refuse)
        assertTrue(StateMapPolicy.resumeDecision(0L, 200, null, 123L, total) is StateMapPolicy.Resume.Refuse)
        assertTrue(StateMapPolicy.resumeDecision(0L, 404, null, -1L, total) is StateMapPolicy.Resume.Refuse)
    }

    // ---- transfer -------------------------------------------------------------

    @Test
    fun `a whole download verifies and installs`() = runBlocking {
        val store = StateMapStore(tmp.newFolder("maps"))
        val seen = mutableListOf<StateMapStatus>()
        val result = downloader(store).download(entry(), allowMetered = false) { seen += it }
        assertEquals(StateMapStatus.Installed, result)
        assertTrue(store.isInstalled(entry()))
        assertEquals(digest, StateMapStore.sha256(store.installedFile(entry())))
        assertTrue(seen.any { it is StateMapStatus.Downloading })
        assertTrue(seen.any { it is StateMapStatus.Verifying })
        assertEquals(StateMapStatus.Installed, seen.last())
    }

    @Test
    fun `a dropped connection keeps the part and a resume finishes it`() = runBlocking {
        val store = StateMapStore(tmp.newFolder("maps"))
        cutAfter = 100_000
        val first = downloader(store).download(entry(), allowMetered = false) {}
        assertTrue(first is StateMapStatus.Paused)
        val kept = store.partialBytes(entry())
        assertTrue("kept $kept", kept in 1 until body.size.toLong())
        assertFalse(store.isInstalled(entry()))

        cutAfter = null
        val second = downloader(store).download(entry(), allowMetered = false) {}
        assertEquals(StateMapStatus.Installed, second)
        assertEquals(digest, StateMapStore.sha256(store.installedFile(entry())))
        // The second request asked to resume from exactly what was on disk.
        assertEquals("bytes=$kept-", rangesSeen.last())
    }

    @Test
    fun `a server that ignores Range restarts from zero and still verifies`() = runBlocking {
        val store = StateMapStore(tmp.newFolder("maps"))
        cutAfter = 50_000
        downloader(store).download(entry(), allowMetered = false) {}
        assertTrue(store.partialBytes(entry()) > 0L)
        cutAfter = null
        honourRange = false
        val result = downloader(store).download(entry(), allowMetered = false) {}
        assertEquals(StateMapStatus.Installed, result)
        assertEquals(digest, StateMapStore.sha256(store.installedFile(entry())))
    }

    @Test
    fun `a swapped file is rejected and the old map stays`() = runBlocking {
        val store = StateMapStore(tmp.newFolder("maps"))
        val old = ByteArray(10) { 9 }
        store.installedFile(entry()).writeBytes(old)
        // Catalog says a different hash than the server serves.
        val tampered = entry().copy(sha256 = "0".repeat(64))
        val result = downloader(store).download(tampered, allowMetered = false) {}
        assertTrue(result is StateMapStatus.Failed)
        assertTrue((result as StateMapStatus.Failed).reason.contains("SHA-256"))
        assertFalse(store.partFile(entry()).exists())
        assertEquals(10L, store.installedFile(entry()).length())
    }

    @Test
    fun `metered network refuses before touching the network`() = runBlocking {
        val store = StateMapStore(tmp.newFolder("maps"))
        val result = downloader(store, metered = true).download(entry(), allowMetered = false) {}
        assertTrue(result is StateMapStatus.Failed)
        assertTrue((result as StateMapStatus.Failed).reason.contains("WiFi"))
        assertTrue(rangesSeen.isEmpty())
    }

    // ---- a refused start never costs the partial -----------------------------

    private fun storeWithPartial(): Pair<StateMapStore, Long> {
        val store = StateMapStore(tmp.newFolder("maps"))
        val kept = 123_456L
        store.partFile(entry()).writeBytes(ByteArray(kept.toInt()) { 1 })
        return store to kept
    }

    @Test
    fun `offline keeps the partial`() = runBlocking {
        val (store, kept) = storeWithPartial()
        val result = downloader(store, online = false).download(entry(), allowMetered = false) {}
        assertTrue(result is StateMapStatus.Failed)
        assertEquals(kept, store.partialBytes(entry()))
        assertTrue(rangesSeen.isEmpty())
    }

    @Test
    fun `metered keeps the partial`() = runBlocking {
        val (store, kept) = storeWithPartial()
        val result = downloader(store, metered = true).download(entry(), allowMetered = false) {}
        assertTrue(result is StateMapStatus.Failed)
        assertEquals(kept, store.partialBytes(entry()))
    }

    @Test
    fun `not enough space keeps the partial`() = runBlocking {
        val (store, kept) = storeWithPartial()
        // A catalog size no disk has room for, so the space check refuses.
        val huge = entry().copy(sizeBytes = Long.MAX_VALUE / 4)
        val result = downloader(store).download(huge, allowMetered = false) {}
        assertTrue(result is StateMapStatus.Failed)
        assertTrue((result as StateMapStatus.Failed).reason.contains("free space"))
        assertEquals(kept, store.partialBytes(entry()))
        assertTrue(rangesSeen.isEmpty())
    }

    @Test
    fun `an unpublished asset is a failure, not a map`() = runBlocking {
        val store = StateMapStore(tmp.newFolder("maps"))
        val result = downloader(store).download(entry("/missing.pmtiles"), allowMetered = false) {}
        assertTrue(result is StateMapStatus.Failed)
        assertTrue((result as StateMapStatus.Failed).reason.contains("404"))
        assertFalse(store.isInstalled(entry()))
    }
}
