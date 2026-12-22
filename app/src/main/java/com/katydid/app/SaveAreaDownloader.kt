package com.katydid.app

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

sealed interface SaveResult {
    data class Saved(val area: SavedArea, val failed: Int) : SaveResult
    data class Failed(val reason: String) : SaveResult
    data object Cancelled : SaveResult
}

/**
 * The **only** code in this app that fetches a map tile over the network.
 *
 * It runs from one place: the user tapping "Save this area for offline use".
 * Nothing else calls it — not a pan, not a zoom, not a launch, not a location
 * fix, not a background task. The map's own tile provider ([OfflineTiles]) has
 * no downloader module at all, so there is no second path to add later by
 * accident.
 *
 * What a tile request reveals is the point of all this: a stream of tile
 * coordinates is a track. Here the request burst is for an area the user
 * deliberately chose, at a moment they chose, and it is not repeated — the
 * tiles then live on the phone and the same ground is never requested again.
 */
class SaveAreaDownloader(private val store: OfflineTileStore) {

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
        val ranges = MapTiles.planFor(latitude, longitude, radius)
        val wanted = ArrayList<Triple<Int, Int, Int>>()
        for (range in ranges) {
            range.forEachTile { z, x, y -> wanted.add(Triple(z, x, y)) }
        }
        if (wanted.isEmpty()) return SaveResult.Failed("Nothing to save for this area.")

        val total = wanted.size
        val done = AtomicInteger(0)
        val bytes = AtomicLong(0)
        val failed = AtomicInteger(0)
        // A blocked or retired source answers 200 for every tile; one sighting
        // of that is enough to stop and say so rather than grind through
        // thousands of placeholders. An AtomicReference because several IO
        // workers may reach the same refusal at once.
        val fatal = AtomicReference<String?>(null)

        onProgress(SaveProgress(0, total, 0))

        return withContext(Dispatchers.IO) {
            coroutineScope {
                val workers = (0 until WORKERS).map { worker ->
                    async {
                        var index = worker
                        while (index < total) {
                            coroutineContext.ensureActive()
                            if (fatal.get() != null) return@async
                            val (z, x, y) = wanted[index]
                            index += WORKERS

                            if (store.has(z, x, y)) {
                                bytes.addAndGet(store.fileFor(z, x, y).length())
                                report(done.incrementAndGet(), total, bytes.get(), onProgress)
                                continue
                            }

                            when (val outcome = fetch(z, x, y)) {
                                is Fetch.Body -> {
                                    if (store.write(z, x, y, outcome.bytes)) {
                                        bytes.addAndGet(outcome.bytes.size.toLong())
                                    } else {
                                        failed.incrementAndGet()
                                    }
                                }

                                is Fetch.Refused -> fatal.compareAndSet(null, outcome.reason)
                                is Fetch.Missing -> failed.incrementAndGet()
                            }
                            report(done.incrementAndGet(), total, bytes.get(), onProgress)
                            // Keep the burst civil; this is somebody else's server.
                            delay(PACE_MS)
                        }
                    }
                }
                workers.awaitAll()
            }

            fatal.get()?.let { return@withContext SaveResult.Failed(it) }

            val saved = total - failed.get()
            if (saved <= 0) {
                return@withContext SaveResult.Failed(
                    "No tiles could be downloaded. The map source may be unavailable.",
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
            SaveResult.Saved(area, failed.get())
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

    private sealed interface Fetch {
        class Body(val bytes: ByteArray) : Fetch
        data object Missing : Fetch
        class Refused(val reason: String) : Fetch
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
            if (code == 403 || code == 429) {
                return Fetch.Refused(
                    "The map source refused the download (HTTP $code). " +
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

    private companion object {
        /** Low enough to stay polite on a volunteer-run mirror. */
        const val WORKERS = 4
        const val PACE_MS = 40L
        const val PROGRESS_EVERY = 8

        /** Smaller than any real tile; rejects an error page served as an image. */
        const val MIN_TILE_BYTES = 120
    }
}
