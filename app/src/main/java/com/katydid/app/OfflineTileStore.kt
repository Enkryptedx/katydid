package com.katydid.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * One saved area, as the index records it.
 *
 * ## What this writes to disk, precisely
 *
 * The tile rectangles the user asked to save, the number of tiles, the bytes
 * they occupy, and when the save happened.
 *
 * ## What it deliberately does not write
 *
 * No GPS fix. No location history. No track, no visit, no dwell time, no
 * "where the user was". The centre of a saved area is **wherever the map was
 * scrolled to when the button was tapped** — it is not read from the location
 * provider, and the user may well be a thousand miles away from it.
 *
 * The ranges are here because deleting an area has to know which tiles to
 * remove, and they say nothing the saved images do not already say: tiles are
 * indexed by position, so a saved map *is* a set of coordinates. That is the
 * nature of map pictures and it is the opposite of a location leak — it is
 * exactly the data that lets the app stop asking the internet where the user
 * is.
 *
 * No scan data of any kind is written here. Radio scan data is never
 * persisted at all - it lives only in the in-memory [RadioDeviceStore], which
 * this class does not touch.
 *
 * As of 0.9.33 the app writes exactly one preference of its own, the night-mode
 * on/off flag in [NightModeStore], and nothing else - so these tiles, their
 * index and that one boolean are the only app data on disk. This paragraph
 * used to say the app wrote no preferences at all, which stopped being true
 * the moment night mode was asked to survive a restart; a privacy claim that
 * has quietly gone stale is worse than none, because it is the sentence a
 * reader trusts instead of checking.
 */
data class SavedArea(
    val id: Long,
    val savedAt: Long,
    val radius: SaveRadius,
    val tileCount: Int,
    val byteSize: Long,
    val ranges: List<TileRange>,
) {
    /**
     * Mid-point of the deepest range, used to pan the map back to this area.
     * Derived from the stored rectangle, not remembered separately.
     */
    val centerLatitude: Double
        get() = deepest()?.let { r ->
            val top = MapTiles.tileLatitude(r.y0, r.zoom)
            val bottom = MapTiles.tileLatitude(r.y1 + 1, r.zoom)
            (top + bottom) / 2.0
        } ?: 0.0

    val centerLongitude: Double
        get() = deepest()?.let { r ->
            val west = MapTiles.tileLongitude(r.x0, r.zoom)
            val east = MapTiles.tileLongitude(r.x1 + 1, r.zoom)
            (west + east) / 2.0
        } ?: 0.0

    private fun deepest(): TileRange? = ranges.maxByOrNull { it.zoom }

    fun contains(z: Int, x: Int, y: Int): Boolean = ranges.any { it.contains(z, x, y) }
}

/**
 * The on-disk home for Layer 2: tiles the user explicitly saved, plus the
 * index describing which save produced them.
 *
 * Everything lives under `filesDir/map-tiles`, which is app-private storage —
 * no external-storage permission, and it goes away with the app.
 */
class OfflineTileStore(context: Context) {

    private val root = File(context.applicationContext.filesDir, MapTiles.SAVED_DIR)
    private val indexFile = File(root, MapTiles.SAVED_INDEX_FILE)

    /** Guards the index file; tile writes are per-path and need no lock. */
    private val lock = Any()

    @Volatile
    private var cached: List<SavedArea>? = null

    init {
        root.mkdirs()
    }

    // ------------------------------------------------------------- tiles --

    fun fileFor(zoom: Int, x: Int, y: Int): File =
        File(root, "$zoom/$x/$y${MapTiles.SAVED_EXT}")

    fun has(zoom: Int, x: Int, y: Int): Boolean = fileFor(zoom, x, y).isFile

    /**
     * Write one tile. Via a temp file and a rename, so a cancelled or failed
     * download can never leave a half-written image that would then be served
     * as if it were a real tile.
     */
    fun write(zoom: Int, x: Int, y: Int, bytes: ByteArray): Boolean {
        val target = fileFor(zoom, x, y)
        val parent = target.parentFile ?: return false
        if (!parent.isDirectory && !parent.mkdirs()) return false
        val tmp = File(parent, "${y}.part")
        return runCatching {
            tmp.writeBytes(bytes)
            if (target.exists()) target.delete()
            tmp.renameTo(target)
        }.getOrDefault(false).also { if (!it) tmp.delete() }
    }

    fun readTile(zoom: Int, x: Int, y: Int): ByteArray? {
        val f = fileFor(zoom, x, y)
        if (!f.isFile) return null
        return runCatching { f.readBytes() }.getOrNull()
    }

    // ------------------------------------------------------------- index --

    fun areas(): List<SavedArea> {
        cached?.let { return it }
        synchronized(lock) {
            cached?.let { return it }
            val loaded = runCatching { parse(indexFile) }.getOrDefault(emptyList())
            cached = loaded
            return loaded
        }
    }

    fun totalBytes(): Long = areas().sumOf { it.byteSize }

    /** True when this tile belongs to some saved area. */
    fun isSaved(zoom: Int, x: Int, y: Int): Boolean = has(zoom, x, y)

    /**
     * Whether street detail exists for a point — i.e. whether panning here and
     * zooming in will show real streets or an upscale of the bundled base.
     */
    fun hasStreetDetail(latitude: Double, longitude: Double): Boolean {
        val z = MapTiles.SAVED_MAX_ZOOM
        return has(z, MapTiles.tileX(longitude, z), MapTiles.tileY(latitude, z))
    }

    fun addArea(area: SavedArea) {
        synchronized(lock) {
            val next = areas() + area
            persist(next)
            cached = next
        }
    }

    /**
     * Delete an area and the tiles it owns.
     *
     * A tile is only removed when **no other saved area covers it**, so
     * deleting one of two overlapping areas cannot punch holes in the one the
     * user kept.
     */
    /**
     * Delete tiles written by a save that then failed.
     *
     * A save writes tiles as it goes and only records a [SavedArea] at the
     * end. So a run that fails or is cancelled part-way leaves tiles on disk
     * that no area references — and nothing will ever clean them, because
     * [deleteArea] only ever walks the ranges of an area that exists.
     *
     * That is the second half of the tile write-loss defect, and it is worse
     * than wasted space: [has] answers true for those tiles, so
     * [hasStreetDetail] reports street detail present for an area the user was
     * told had failed, and the "Save this area" prompt then stays silent over
     * ground that is only partly covered.
     *
     * A tile is kept when any surviving area covers it, exactly as
     * [deleteArea] does: an overlapping earlier save owns that tile legitimately
     * and this run merely re-confirmed it.
     *
     * @return how many files were actually removed.
     */
    fun discardOrphans(tiles: Collection<Triple<Int, Int, Int>>): Int {
        if (tiles.isEmpty()) return 0
        synchronized(lock) {
            val all = areas()
            var removed = 0
            for ((z, x, y) in tiles) {
                if (all.any { it.contains(z, x, y) }) continue
                if (fileFor(z, x, y).delete()) removed++
            }
            pruneEmptyDirs(root)
            return removed
        }
    }

    /**
     * How many of this area's tiles another saved area also needs.
     *
     * Deleting never removes these - [deleteArea] already skips any tile a
     * survivor still contains - but the user cannot see that from the UI, so
     * the confirmation says it. "Delete this area" reads like "lose all of
     * it", and for overlapping saves that is simply not what happens.
     */
    fun sharedTileCount(id: Long): Int {
        synchronized(lock) {
            val all = areas()
            val target = all.firstOrNull { it.id == id } ?: return 0
            val others = all.filterNot { it.id == id }
            if (others.isEmpty()) return 0
            var shared = 0
            for (range in target.ranges) {
                range.forEachTile { z, x, y ->
                    if (others.any { it.contains(z, x, y) }) shared++
                }
            }
            return shared
        }
    }

    fun deleteArea(id: Long): Boolean {
        synchronized(lock) {
            val all = areas()
            val target = all.firstOrNull { it.id == id } ?: return false
            val survivors = all.filterNot { it.id == id }
            for (range in target.ranges) {
                range.forEachTile { z, x, y ->
                    if (survivors.none { it.contains(z, x, y) }) {
                        fileFor(z, x, y).delete()
                    }
                }
            }
            pruneEmptyDirs(root)
            persist(survivors)
            cached = survivors
            return true
        }
    }

    private fun pruneEmptyDirs(dir: File) {
        val children = dir.listFiles() ?: return
        for (child in children) {
            if (child.isDirectory) {
                pruneEmptyDirs(child)
                if (child.list()?.isEmpty() == true) child.delete()
            }
        }
    }

    private fun persist(areas: List<SavedArea>) {
        val root = JSONObject()
        root.put("version", 1)
        val arr = JSONArray()
        for (a in areas) {
            val o = JSONObject()
            o.put("id", a.id)
            o.put("savedAt", a.savedAt)
            o.put("radius", a.radius.name)
            o.put("tileCount", a.tileCount)
            o.put("byteSize", a.byteSize)
            val ranges = JSONArray()
            for (r in a.ranges) {
                ranges.put(
                    JSONObject()
                        .put("z", r.zoom)
                        .put("x0", r.x0)
                        .put("x1", r.x1)
                        .put("y0", r.y0)
                        .put("y1", r.y1),
                )
            }
            o.put("ranges", ranges)
            arr.put(o)
        }
        root.put("areas", arr)
        runCatching {
            indexFile.parentFile?.mkdirs()
            val tmp = File(indexFile.parentFile, "${indexFile.name}.part")
            tmp.writeText(root.toString())
            if (indexFile.exists()) indexFile.delete()
            tmp.renameTo(indexFile)
        }
    }

    private fun parse(file: File): List<SavedArea> {
        if (!file.isFile) return emptyList()
        val root = JSONObject(file.readText())
        val arr = root.optJSONArray("areas") ?: return emptyList()
        val out = ArrayList<SavedArea>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val rangesArr = o.optJSONArray("ranges") ?: JSONArray()
            val ranges = ArrayList<TileRange>(rangesArr.length())
            for (j in 0 until rangesArr.length()) {
                val r = rangesArr.optJSONObject(j) ?: continue
                ranges.add(
                    TileRange(
                        zoom = r.optInt("z"),
                        x0 = r.optInt("x0"),
                        x1 = r.optInt("x1"),
                        y0 = r.optInt("y0"),
                        y1 = r.optInt("y1"),
                    ),
                )
            }
            if (ranges.isEmpty()) continue
            out.add(
                SavedArea(
                    id = o.optLong("id"),
                    savedAt = o.optLong("savedAt"),
                    radius = SaveRadius.fromKey(o.optString("radius")),
                    tileCount = o.optInt("tileCount"),
                    byteSize = o.optLong("byteSize"),
                    ranges = ranges,
                ),
            )
        }
        return out
    }
}
