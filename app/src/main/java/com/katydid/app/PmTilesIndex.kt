package com.katydid.app

import java.io.File
import java.io.RandomAccessFile
import java.util.zip.GZIPInputStream

/**
 * Enough of a PMTiles v3 reader to answer one question: is there a tile at
 * (z, x, y)? Root directory parsed once; leaf directories parsed on first
 * use and cached. Directories are gzip (internal_compression 2) or raw.
 * Everything else about the archive stays MapLibre's business.
 */
class PmTilesIndex private constructor(
    private val file: File?,
    private val root: List<Entry>,
    private val leafOffset: Long,
    private val internalGzip: Boolean,
    private val minZoom: Int,
    private val maxZoom: Int,
) {
    /** One directory entry: tiles [tileId, tileId+runLength) live at offset/length (or in a leaf when runLength == 0). */
    class Entry(val tileId: Long, val offset: Long, val length: Int, val runLength: Int)

    private val leaves = java.util.concurrent.ConcurrentHashMap<Long, List<Entry>>()

    fun hasTileAt(lat: Double, lon: Double, zoom: Int): Boolean {
        if (file == null) return false
        val z = zoom.coerceIn(minZoom, maxZoom)
        val n = 1 shl z
        val x = ((lon + 180.0) / 360.0 * n).toInt().coerceIn(0, n - 1)
        val latRad = Math.toRadians(lat)
        val y = ((1.0 - Math.log(Math.tan(latRad) + 1.0 / Math.cos(latRad)) / Math.PI) / 2.0 * n).toInt().coerceIn(0, n - 1)
        return hasTile(zxyToTileId(z, x, y))
    }

    fun hasTile(tileId: Long): Boolean {
        val e = find(root, tileId) ?: return false
        if (e.runLength > 0) return e.length > 0
        // A leaf directory: offset is relative to the leaf section.
        val leaf = leaves.getOrPut(e.offset) { runCatching { readDirectory(leafOffset + e.offset, e.length) }.getOrDefault(emptyList()) }
        val le = find(leaf, tileId) ?: return false
        return le.runLength > 0 && le.length > 0
    }

    private fun readDirectory(offset: Long, length: Int): List<Entry> {
        val raw = ByteArray(length)
        RandomAccessFile(file!!, "r").use { raf -> raf.seek(offset); raf.readFully(raw) }
        val bytes = if (internalGzip) GZIPInputStream(raw.inputStream()).readBytes() else raw
        return parseDirectory(bytes)
    }

    companion object {
        val EMPTY = PmTilesIndex(null, emptyList(), 0L, false, 0, 0)

        fun open(file: File): PmTilesIndex? {
            if (!StateMapStore.looksLikePmtiles(file)) return null
            return runCatching {
                RandomAccessFile(file, "r").use { raf ->
                    val head = ByteArray(127); raf.readFully(head)
                    fun u64(off: Int): Long { var v = 0L; for (i in 7 downTo 0) v = (v shl 8) or (head[off + i].toLong() and 0xff); return v }
                    val rootOff = u64(8); val rootLen = u64(16).toInt(); val leafOff = u64(40)
                    val gz = head[97].toInt() == 2
                    val raw = ByteArray(rootLen); raf.seek(rootOff); raf.readFully(raw)
                    val bytes = if (gz) GZIPInputStream(raw.inputStream()).readBytes() else raw
                    PmTilesIndex(file, parseDirectory(bytes), leafOff, gz, head[100].toInt(), head[101].toInt())
                }
            }.getOrNull()
        }

        /** Binary search for the entry whose run contains tileId; a leaf pointer (runLength 0) counts when it is the last entry at or before it. */
        internal fun find(dir: List<Entry>, tileId: Long): Entry? {
            var lo = 0; var hi = dir.size - 1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                val e = dir[mid]
                when {
                    tileId < e.tileId -> hi = mid - 1
                    e.runLength == 0 -> { if (mid == dir.size - 1 || tileId < dir[mid + 1].tileId) return e else lo = mid + 1 }
                    tileId < e.tileId + e.runLength -> return e
                    else -> lo = mid + 1
                }
            }
            return null
        }

        /** The spec's directory encoding: varint count, then tileId deltas, run lengths, lengths, offsets. */
        internal fun parseDirectory(b: ByteArray): List<Entry> {
            var pos = 0
            fun varint(): Long {
                var result = 0L; var shift = 0
                while (true) {
                    val byte = b[pos++].toInt() and 0xff
                    result = result or ((byte and 0x7f).toLong() shl shift)
                    if (byte and 0x80 == 0) return result
                    shift += 7
                }
            }
            val n = varint().toInt()
            val ids = LongArray(n); val runs = IntArray(n); val lens = IntArray(n); val offs = LongArray(n)
            var last = 0L
            for (i in 0 until n) { last += varint(); ids[i] = last }
            for (i in 0 until n) runs[i] = varint().toInt()
            for (i in 0 until n) lens[i] = varint().toInt()
            for (i in 0 until n) {
                val v = varint()
                offs[i] = if (v == 0L && i > 0) offs[i - 1] + lens[i - 1] else v - 1
            }
            return List(n) { Entry(ids[it], offs[it], lens[it], runs[it]) }
        }

        /** Hilbert-curve tile id, as PMTiles defines it. */
        fun zxyToTileId(z: Int, x: Int, y: Int): Long {
            var acc = 0L
            for (t in 0 until z) acc += (1L shl t) * (1L shl t)
            val n = 1L shl z
            var rx: Long; var ry: Long; var d = 0L
            var tx = x.toLong(); var ty = y.toLong()
            var s = n / 2
            while (s > 0) {
                rx = if (tx and s > 0) 1 else 0
                ry = if (ty and s > 0) 1 else 0
                d += s * s * ((3 * rx) xor ry)
                // rotate
                if (ry == 0L) {
                    if (rx == 1L) { tx = n - 1 - tx; ty = n - 1 - ty }
                    val tmp = tx; tx = ty; ty = tmp
                }
                s /= 2
            }
            return acc + d
        }
    }
}
