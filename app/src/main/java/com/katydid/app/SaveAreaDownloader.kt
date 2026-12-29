package com.katydid.app

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.coroutineContext

/** Live state of a save, for the progress UI. */
data class SaveProgress(
    val done: Int,
    val total: Int,
    val bytes: Long,
) {
    val fraction: Float get() = if (total <= 0) 0f else (done.toFloat() / total).coerceIn(0f, 1f)
}

/**
 * How one zoom level actually fared.
 *
 * Tracked per zoom rather than as one total because the totals lie by
 * averaging. A save that lands 97% of its tiles sounds like a success, and if
 * every one of the missing 3% is at z16 the user has an area that looks fine
 * until they zoom in to the street they actually care about. The only honest
 * unit here is the zoom level, because that is the unit the user experiences.
 */
data class ZoomOutcome(
    val zoom: Int,
    val wanted: Int,
    val saved: Int,
    val failed: Int,
) {
    /** Every tile this zoom asked for is now on disk. */
    val complete: Boolean get() = failed == 0 && saved >= wanted
}

sealed interface SaveResult {
    data class Saved(
        val area: SavedArea,
        val failed: Int,
        val perZoom: List<ZoomOutcome>,
    ) : SaveResult {
        /**
         * The deepest zoom that came down whole, or null if none did.
         *
         * "Deepest *complete*" rather than "deepest attempted": a zoom with
         * holes in it is not a zoom the user can rely on, and reporting it as
         * reached is how a partial save passes for a finished one.
         */
        val deepestComplete: Int?
            get() = perZoom.filter { it.complete }.maxOfOrNull { it.zoom }

        /** Whether street-level detail is actually usable in this area. */
        val streetDetailComplete: Boolean
            get() = (deepestComplete ?: 0) >= MapTiles.SAVED_MAX_ZOOM
    }

    /** [discarded] is how many half-written tiles were cleaned up. */
    data class Failed(val reason: String, val discarded: Int = 0) : SaveResult

    data object Cancelled : SaveResult
}

/**
 * The **only** code in this app that fetches a map tile over the network.
 *
 * It runs from one place: the user tapping "Save this area for offline use".
 * Nothing else calls it — not a pan, not a zoom, not a launch, not a location
 * fix, not a background task. The map's own tile provider has no downloader
 * module at all, so there is no second path to add later by accident.
 *
 * What a tile request reveals is the point of all this: a stream of tile
 * coordinates is a track. Here the request burst is for an area the user
 * deliberately chose, at a moment they chose, and it is not repeated — the
 * tiles then live on the phone and the same ground is never requested again.
 */
class SaveAreaDownloader(
    private val store: OfflineTileStore,
    /** "Never use the internet" from Settings; read at every save. */
    private val offlineOnly: () -> Boolean = { false },
) {

    /**
     * Download every tile in the plan that is not already on disk.
     *
     * [onProgress] is called on the caller's dispatcher context as tiles land.
     */
    suspend fun save(
        latitude: Double,
        longitude: Double,
        radius: SaveRadius,
        onProgress: (SaveProgress) -> Unit,
    ): SaveResult {
        // Before a single tile request: the master switch wins.
        if (offlineOnly()) return SaveResult.Failed(Settings.BLOCKED_BY_OFFLINE)
        val ranges = MapTiles.planFor(latitude, longitude, radius)

        // DEEPEST ZOOM FIRST.
        //
        // The plan arrives shallow-to-deep, and fetching it in that order is
        // what made a throttled save useless: z9-z12 are a handful of tiles
        // that always succeed, z16 is the overwhelming majority and the only
        // one with street detail, so a rate limit that bites part-way through
        // always bit *after* the cheap zooms and *during* the one that
        // mattered. Securing z16 first means an interrupted save keeps the
        // detail and loses the overview, which is the right way round: the
        // overview can be approximated by upscaling, street detail cannot be
        // conjured from anything.
        val wanted = ArrayList<Triple<Int, Int, Int>>()
        val wantedPerZoom = HashMap<Int, Int>()
        for (range in ranges.sortedByDescending { it.zoom }) {
            range.forEachTile { z, x, y ->
                wanted.add(Triple(z, x, y))
                wantedPerZoom[z] = (wantedPerZoom[z] ?: 0) + 1
            }
        }
        if (wanted.isEmpty()) return SaveResult.Failed("Nothing to save for this area.")

        val total = wanted.size
        val done = AtomicInteger(0)
        val bytes = AtomicLong(0)
        val failed = AtomicInteger(0)
        val savedPerZoom = ConcurrentCounter()
        val failedPerZoom = ConcurrentCounter()

        // Every tile this run actually wrote, so a failure can take its own
        // litter back out. See discardWritten below.
        val written = Collections.synchronizedList(ArrayList<Triple<Int, Int, Int>>())

        // A blocked or retired source answers 200 for every tile; one sighting
        // of that is enough to stop and say so rather than grind through
        // thousands of placeholders. An AtomicReference because several IO
        // workers may reach the same refusal at once.
        val fatal = AtomicReference<String?>(null)

        // Shared throttle gate. When one worker is told 429, every worker
        // waits — backing off on only the worker that got the 429 just lets
        // the other three keep hammering a server that has already asked us to
        // stop, which is how a soft throttle turns into a hard block.
        val pauseUntilMs = AtomicLong(0L)

        onProgress(SaveProgress(0, total, 0))

        return withContext(Dispatchers.IO) {
            try {
                coroutineScope {
                    val workers = (0 until WORKERS).map { worker ->
                        async {
                            var index = worker
                            while (index < total) {
                                coroutineContext.ensureActive()
                                OfflineSwitch.checkInLoop()
                                if (fatal.get() != null) return@async
                                val (z, x, y) = wanted[index]
                                index += WORKERS

                                if (store.has(z, x, y)) {
                                    bytes.addAndGet(store.fileFor(z, x, y).length())
                                    savedPerZoom.add(z)
                                    report(done.incrementAndGet(), total, bytes.get(), onProgress)
                                    continue
                                }

                                var attempt = 0
                                var settled = false
                                while (!settled) {
                                    coroutineContext.ensureActive()
                                    respectPause(pauseUntilMs)

                                    when (val outcome = fetch(z, x, y)) {
                                        is Fetch.Body -> {
                                            if (store.write(z, x, y, outcome.bytes)) {
                                                bytes.addAndGet(outcome.bytes.size.toLong())
                                                written.add(Triple(z, x, y))
                                                savedPerZoom.add(z)
                                            } else {
                                                failed.incrementAndGet()
                                                failedPerZoom.add(z)
                                            }
                                            settled = true
                                        }

                                        is Fetch.Refused -> {
                                            fatal.compareAndSet(null, outcome.reason)
                                            settled = true
                                        }

                                        is Fetch.Missing -> {
                                            failed.incrementAndGet()
                                            failedPerZoom.add(z)
                                            settled = true
                                        }

                                        is Fetch.Throttled -> {
                                            // A 429 is "slow down", not "go
                                            // away". Treating it as fatal threw
                                            // away a save the server was
                                            // willing to finish; ignoring it
                                            // earned a block. So: wait the
                                            // server's own Retry-After when it
                                            // gives one, back off exponentially
                                            // when it does not, and only give
                                            // up after several honest attempts.
                                            attempt++
                                            if (attempt > MAX_THROTTLE_RETRIES) {
                                                fatal.compareAndSet(
                                                    null,
                                                    "The map source is rate-limiting this " +
                                                        "download (HTTP 429) and did not let up " +
                                                        "after $MAX_THROTTLE_RETRIES retries. " +
                                                        "Try again later.",
                                                )
                                                settled = true
                                            } else {
                                                val backoff = outcome.retryAfterMs
                                                    ?: (THROTTLE_BASE_MS shl (attempt - 1))
                                                val until = System.currentTimeMillis() +
                                                    backoff.coerceAtMost(THROTTLE_MAX_MS)
                                                pauseUntilMs.updateAndGet { maxOf(it, until) }
                                            }
                                        }
                                    }
                                }
                                report(done.incrementAndGet(), total, bytes.get(), onProgress)
                                // Keep the burst civil; this is somebody else's server.
                                delay(PACE_MS)
                            }
                        }
                    }
                    workers.awaitAll()
                }
            } catch (cancellation: CancellationException) {
                // A cancelled save leaves tiles on disk that no saved area
                // references. Take them back out before rethrowing.
                //
                // The count is deliberately not reported anywhere: this
                // coroutine is already dying, and inventing a channel to carry
                // a number out of a cancellation would be more machinery than
                // the fact is worth. What matters is that the litter is gone.
                store.discardOrphans(written.toList())
                throw cancellation
            }

            fatal.get()?.let { reason ->
                // Partial writes from a run that then failed are orphans: no
                // SavedArea will ever reference them, nothing will ever clean
                // them, and they silently consume the user's storage while
                // making `has()` answer true for tiles the user was told they
                // do not have. That mismatch is Defect A's second half.
                val discarded = store.discardOrphans(written.toList())
                return@withContext SaveResult.Failed(reason, discarded)
            }

            val saved = total - failed.get()
            if (saved <= 0) {
                val discarded = store.discardOrphans(written.toList())
                return@withContext SaveResult.Failed(
                    "No tiles could be downloaded. The map source may be unavailable.",
                    discarded,
                )
            }

            val perZoom = wantedPerZoom.keys.sorted().map { zoom ->
                ZoomOutcome(
                    zoom = zoom,
                    wanted = wantedPerZoom[zoom] ?: 0,
                    saved = savedPerZoom.get(zoom),
                    failed = failedPerZoom.get(zoom),
                )
            }

            val area = SavedArea(
                id = System.currentTimeMillis(),
                savedAt = System.currentTimeMillis(),
                radius = radius,
                tileCount = saved,
                byteSize = bytes.get(),
                ranges = ranges,
            )
            store.addArea(area)
            SaveResult.Saved(area, failed.get(), perZoom)
        }
    }

    private suspend fun respectPause(pauseUntilMs: AtomicLong) {
        while (true) {
            val wait = pauseUntilMs.get() - System.currentTimeMillis()
            if (wait <= 0) return
            delay(wait.coerceAtMost(THROTTLE_MAX_MS))
        }
    }

    private fun report(
        done: Int,
        total: Int,
        bytes: Long,
        onProgress: (SaveProgress) -> Unit,
    ) {
        // Chatty enough for a smooth bar, quiet enough not to flood Compose.
        if (done == total || done % PROGRESS_EVERY == 0) {
            onProgress(SaveProgress(done, total, bytes))
        }
    }

    /** Per-zoom tallies that several IO workers increment at once. */
    private class ConcurrentCounter {
        private val counts = HashMap<Int, AtomicInteger>()
        private val lock = Any()

        fun add(zoom: Int) {
            val counter = synchronized(lock) { counts.getOrPut(zoom) { AtomicInteger(0) } }
            counter.incrementAndGet()
        }

        fun get(zoom: Int): Int = synchronized(lock) { counts[zoom]?.get() ?: 0 }
    }

    private sealed interface Fetch {
        class Body(val bytes: ByteArray) : Fetch
        data object Missing : Fetch
        class Refused(val reason: String) : Fetch

        /** HTTP 429. [retryAfterMs] is the server's own figure when it gave one. */
        class Throttled(val retryAfterMs: Long?) : Fetch
    }

    private fun fetch(zoom: Int, x: Int, y: Int): Fetch {
        var conn: HttpURLConnection? = null
        return try {
            val url = URL(MapTiles.urlFor(zoom, x, y))
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = Tuning.CONNECT_TIMEOUT_MS
                readTimeout = Tuning.READ_TIMEOUT_MS
                instanceFollowRedirects = true
                // Identifies the app and nothing else. No cookie, no referer,
                // no device or user token is attached to a tile request.
                setRequestProperty("User-Agent", MapTiles.TILE_USER_AGENT)
                setRequestProperty("Accept", "image/*")
            }
            val code = conn.responseCode

            // A refusal that still answers 200. tile.openstreetmap.org does
            // exactly this: a 6725-byte "blocked" placeholder plus this
            // header. Writing that to disk would give the user a saved area
            // full of identical grey squares and call it a success.
            conn.getHeaderField("x-blocked")?.let {
                return Fetch.Refused("The map source refused the download: $it")
            }
            if (code == 429) {
                return Fetch.Throttled(retryAfterMs(conn.getHeaderField("Retry-After")))
            }
            if (code == 403) {
                return Fetch.Refused(
                    "The map source refused the download (HTTP 403). " +
                        "Try again later, or change the tile source.",
                )
            }
            if (code != HttpURLConnection.HTTP_OK) return Fetch.Missing

            val type = conn.contentType.orEmpty()
            if (!type.startsWith("image/")) return Fetch.Missing

            val body = conn.inputStream.use(InputStream::readBytes)
            if (body.size < MIN_TILE_BYTES) return Fetch.Missing
            Fetch.Body(body)
        } catch (_: Exception) {
            Fetch.Missing
        } finally {
            conn?.disconnect()
        }
    }

    /**
     * `Retry-After` as milliseconds, or null when absent or unparseable.
     *
     * Only the delta-seconds form is honoured. The HTTP-date form is legal but
     * depends on the device clock agreeing with the server's, and a phone with
     * a skewed clock would compute a wait of hours or of nothing at all — the
     * exponential fallback is more trustworthy than either mistake.
     */
    private fun retryAfterMs(header: String?): Long? {
        val seconds = header?.trim()?.toLongOrNull() ?: return null
        if (seconds <= 0) return null
        return seconds * 1000L
    }

    private companion object {
        /** Low enough to stay polite on a volunteer-run mirror. */
        const val WORKERS = 4
        const val PACE_MS = 40L
        const val PROGRESS_EVERY = 8

        /** Smaller than any real tile; rejects an error page served as an image. */
        const val MIN_TILE_BYTES = 120

        /** 429 handling: wait, then wait longer, then give up honestly. */
        const val MAX_THROTTLE_RETRIES = 4
        const val THROTTLE_BASE_MS = 1_500L
        const val THROTTLE_MAX_MS = 30_000L
    }
}
