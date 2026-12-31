package com.katydid.app

import android.content.Context
import java.io.EOFException
import java.io.InputStream
import java.util.zip.GZIPInputStream
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Important places — hospitals, fire and police stations, fuel, pharmacies,
 * supermarkets, public drinking water — read from the bundled asset.
 *
 * NO NETWORK, EVER. The list is inside the APK; a query works with no internet
 * and no state map downloaded, and crossing a state line means nothing to it
 * because there are no per-state files.
 *
 * WHY COLUMNAR PRIMITIVE ARRAYS. There are 317,142 places. Holding one object
 * each, with a String name each, is the thing this class exists to avoid: the
 * whole list lives as three IntArrays, a ByteArray of flags and one UTF-8
 * blob, and a [Place] is allocated only for rows a query actually returns.
 * The nearest-neighbour scan is then a tight loop over ints with no
 * allocation at all.
 *
 * Loading is lazy and must happen off the main thread — see [ensureLoaded].
 * A damaged or missing asset yields an EMPTY index rather than an exception:
 * a corrupt download must never take the app down, and an empty answer is
 * honest where a crash is not.
 */
object PlacesIndex {

    /** One place, built only when a query returns it. */
    data class Place(
        val group: String,
        val lat: Double,
        val lon: Double,
        val name: String?,
        val hasEmergencyRoom: Boolean,
        val isSpecialty: Boolean,
        val mayBeClosed: Boolean,
    )

    /** A hit with how far away it is and which way to walk. */
    data class Near(
        val place: Place,
        val metres: Double,
        /** Degrees clockwise from north, 0 until 360. */
        val bearingDegrees: Double,
    ) {
        /** Eight-point compass label, for a caller that wants words. */
        val compass: String
            get() = COMPASS[(((bearingDegrees % 360.0) + 360.0) % 360.0 / 45.0)
                .roundToInt() % 8]
    }

    private const val ASSET = "places-us.bin"
    private const val SCALE = 100_000.0
    private const val FLAG_ER = 1
    private const val FLAG_SPECIALTY = 2
    private const val FLAG_CLOSED = 4
    private val COMPASS = arrayOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")

    private var groupNames: Array<String> = emptyArray()
    private var groupFirst: IntArray = IntArray(0)
    private var groupCount: IntArray = IntArray(0)
    private var lat: IntArray = IntArray(0)
    private var lon: IntArray = IntArray(0)
    private var flags: ByteArray = ByteArray(0)
    private var nameOffset: IntArray = IntArray(0)
    private var nameLength: IntArray = IntArray(0)
    private var nameBlob: ByteArray = ByteArray(0)

    @Volatile
    private var loaded = false

    @Volatile
    private var damaged = false

    /** Places held, 0 when the asset is missing or damaged. */
    val size: Int get() = lat.size

    /** True when the asset could not be read. Queries still answer, emptily. */
    val isDamaged: Boolean get() = damaged

    fun countFor(group: String): Int {
        val g = groupNames.indexOf(group)
        return if (g < 0) 0 else groupCount[g]
    }

    fun groups(): List<String> = groupNames.toList()

    /**
     * Parse the asset if it has not been parsed yet.
     *
     * Call this from a background thread. It is deliberately NOT called from
     * [nearest] or [inBounds] implicitly on whatever thread asked: a ~3 MB
     * gzip inflate on the main thread is a visible stall, and hiding it inside
     * a getter is how that happens by accident.
     */
    /**
     * Load from a raw gzip blob. Exists so a unit test can read the asset
     * straight off disk, the way StateOutlinesTest does, without pulling in
     * Robolectric for a Context the parser does not actually need.
     */
    @Synchronized
    fun loadFromGzip(bytes: ByteArray) {
        try {
            GZIPInputStream(bytes.inputStream(), 1 shl 16).use { parse(it) }
        } catch (t: Throwable) {
            clear()
            damaged = true
        }
        loaded = true
    }

    /** Drop everything, so a test can load a different blob. */
    @Synchronized
    fun resetForTest() {
        clear()
        loaded = false
        damaged = false
    }

    @Synchronized
    fun ensureLoaded(context: Context) {
        if (loaded) return
        try {
            context.applicationContext.assets.open(ASSET).use { raw ->
                GZIPInputStream(raw, 1 shl 16).use { parse(it) }
            }
        } catch (t: Throwable) {
            // Any failure at all -- missing asset, truncated gzip, bad magic,
            // a length that runs off the end -- leaves an empty index.
            clear()
            damaged = true
        }
        loaded = true
    }

    private fun clear() {
        groupNames = emptyArray()
        groupFirst = IntArray(0)
        groupCount = IntArray(0)
        lat = IntArray(0)
        lon = IntArray(0)
        flags = ByteArray(0)
        nameOffset = IntArray(0)
        nameLength = IntArray(0)
        nameBlob = ByteArray(0)
    }

    /**
     * Read the whole decompressed payload once, then parse from the array.
     *
     * The first version pulled single bytes straight from the GZIPInputStream
     * through DataInputStream.read(), which is roughly 3.5 million stream
     * calls for 317,142 records at ~11 bytes each. Measured 657 ms on the JVM
     * -- and a phone is slower. Reading it in blocks first turns the parse
     * into index arithmetic over a ByteArray with no per-byte call at all.
     *
     * The 8 MB array is transient: it is dropped as soon as the columns are
     * built, so the retained footprint is unchanged.
     */
    private fun parse(stream: InputStream) {
        val payload = readAll(stream)
        var pos = 0

        fun u8(): Int {
            if (pos >= payload.size) throw EOFException("short u8")
            return payload[pos++].toInt() and 0xFF
        }

        fun u16(): Int {
            if (pos + 2 > payload.size) throw EOFException("short u16")
            val v = (payload[pos].toInt() and 0xFF) or
                ((payload[pos + 1].toInt() and 0xFF) shl 8)
            pos += 2
            return v
        }

        fun i32(): Int {
            if (pos + 4 > payload.size) throw EOFException("short i32")
            val v = (payload[pos].toInt() and 0xFF) or
                ((payload[pos + 1].toInt() and 0xFF) shl 8) or
                ((payload[pos + 2].toInt() and 0xFF) shl 16) or
                ((payload[pos + 3].toInt() and 0xFF) shl 24)
            pos += 4
            return v
        }

        if (payload.size < 5 ||
            payload[0] != 'K'.code.toByte() || payload[1] != 'P'.code.toByte() ||
            payload[2] != 'L'.code.toByte() || payload[3] != '1'.code.toByte()
        ) {
            throw EOFException("bad magic")
        }
        pos = 4

        val groups = u8()
        if (groups <= 0) throw EOFException("no groups")
        val names = ArrayList<String>(groups)
        repeat(groups) {
            val len = u8()
            if (len <= 0 || pos + len > payload.size) throw EOFException("bad group name")
            names.add(String(payload, pos, len, Charsets.US_ASCII))
            pos += len
        }
        val counts = IntArray(groups) { i32() }
        var total = 0L
        for (c in counts) {
            if (c < 0) throw EOFException("negative count")
            total += c
        }
        if (total > 5_000_000L) throw EOFException("implausible count")
        val n = total.toInt()

        val first = IntArray(groups)
        var running = 0
        for (g in 0 until groups) {
            first[g] = running
            running += counts[g]
        }

        val latArr = IntArray(n)
        val lonArr = IntArray(n)
        val flagArr = ByteArray(n)
        val offArr = IntArray(n)
        val lenArr = IntArray(n)
        for (i in 0 until n) {
            latArr[i] = i32()
            lonArr[i] = i32()
            flagArr[i] = u8().toByte()
            offArr[i] = i32()
            lenArr[i] = u16()
        }
        val blobLen = i32()
        if (blobLen < 0 || pos + blobLen > payload.size) {
            throw EOFException("bad blob length")
        }
        val blob = payload.copyOfRange(pos, pos + blobLen)
        for (i in 0 until n) {
            if (lenArr[i] != 0 &&
                (offArr[i] < 0 || offArr[i] + lenArr[i] > blobLen)
            ) {
                throw EOFException("name runs off the blob")
            }
        }

        groupNames = names.toTypedArray()
        groupFirst = first
        groupCount = counts
        lat = latArr
        lon = lonArr
        flags = flagArr
        nameOffset = offArr
        nameLength = lenArr
        nameBlob = blob
        damaged = false
    }

    /**
     * Drain the stream into one right-sized array.
     *
     * The first version used ByteArrayOutputStream(1 shl 24) then
     * toByteArray(), so an 8 MB payload briefly held a 16 MB buffer PLUS an
     * 8 MB copy -- about 30 MB of peak for a file that unpacks to 8. This
     * grows a single array from 8 MB, which is the payload's actual size, so
     * the common case never doubles and never copies.
     */
    private fun readAll(stream: InputStream): ByteArray {
        var buf = ByteArray(1 shl 23)          // 8 MB: the real payload size
        var len = 0
        while (true) {
            if (len == buf.size) {
                if (buf.size >= 64 * 1024 * 1024) throw EOFException("payload too large")
                buf = buf.copyOf(buf.size * 2)
            }
            val read = stream.read(buf, len, buf.size - len)
            if (read < 0) break
            len += read
        }
        return if (len == buf.size) buf else buf.copyOf(len)
    }

    private fun nameAt(i: Int): String? {
        val len = nameLength[i]
        if (len == 0) return null
        // UTF-8 so accented names survive; the blob is stored as UTF-8 bytes.
        return String(nameBlob, nameOffset[i], len, Charsets.UTF_8)
    }

    private fun placeAt(group: String, i: Int): Place {
        val f = flags[i].toInt()
        return Place(
            group = group,
            lat = lat[i] / SCALE,
            lon = lon[i] / SCALE,
            name = nameAt(i),
            hasEmergencyRoom = f and FLAG_ER != 0,
            isSpecialty = f and FLAG_SPECIALTY != 0,
            mayBeClosed = f and FLAG_CLOSED != 0,
        )
    }

    /**
     * The [limit] nearest places in one group, closest first.
     *
     * A straight scan of one group's ints. Fuel is the largest at ~129k and
     * measures well inside the half-second budget, so there is no spatial
     * index to build, keep correct, or get wrong at a state line.
     */
    fun nearest(
        group: String,
        fromLat: Double,
        fromLon: Double,
        limit: Int = 10,
        withinMetres: Double = Double.MAX_VALUE,
    ): List<Near> {
        val g = groupNames.indexOf(group)
        if (g < 0 || limit <= 0) return emptyList()
        val start = groupFirst[g]
        val end = start + groupCount[g]
        if (start >= end) return emptyList()

        // Squared metres, to avoid a sqrt per row. The formula must match
        // metresBetween() EXACTLY, including the mean-latitude cosine and the
        // short-way-round longitude: selecting on one metric and reporting
        // another made the scan pick a different place from a brute-force
        // check at Attu, 350 km apart at a distance of 17,000 km.
        val cap = if (withinMetres == Double.MAX_VALUE) Double.MAX_VALUE
        else withinMetres * withinMetres

        val bestIdx = IntArray(limit) { -1 }
        val bestD2 = DoubleArray(limit) { Double.MAX_VALUE }
        for (i in start until end) {
            val rowLat = lat[i] / SCALE
            val rowLon = lon[i] / SCALE
            val mean = Math.toRadians((fromLat + rowLat) / 2.0)
            val dy = (rowLat - fromLat) * 110_540.0
            val dx = lonDelta(fromLon, rowLon) * 111_320.0 * cos(mean)
            val d2 = dx * dx + dy * dy
            if (d2 > cap || d2 >= bestD2[limit - 1]) continue
            var slot = limit - 1
            while (slot > 0 && bestD2[slot - 1] > d2) {
                bestD2[slot] = bestD2[slot - 1]
                bestIdx[slot] = bestIdx[slot - 1]
                slot--
            }
            bestD2[slot] = d2
            bestIdx[slot] = i
        }

        val out = ArrayList<Near>(limit)
        for (slot in 0 until limit) {
            val i = bestIdx[slot]
            if (i < 0) break
            val place = placeAt(group, i)
            out.add(
                Near(
                    place = place,
                    metres = metresBetween(fromLat, fromLon, place.lat, place.lon),
                    bearingDegrees = bearing(fromLat, fromLon, place.lat, place.lon),
                )
            )
        }
        return out
    }

    /** How many places of one group are inside a map rectangle. */
    fun countInBounds(
        group: String,
        southLat: Double,
        westLon: Double,
        northLat: Double,
        eastLon: Double,
    ): Int {
        val g = groupNames.indexOf(group)
        if (g < 0) return 0
        val south = (southLat * SCALE).toInt()
        val north = (northLat * SCALE).toInt()
        val west = (westLon * SCALE).toInt()
        val east = (eastLon * SCALE).toInt()
        val wraps = west > east
        var inside = 0
        for (i in groupFirst[g] until groupFirst[g] + groupCount[g]) {
            val y = lat[i]
            if (y < south || y > north) continue
            val x = lon[i]
            if (if (wraps) x >= west || x <= east else x in west..east) inside++
        }
        return inside
    }

    /**
     * Places of one group inside a map rectangle, up to [limit].
     *
     * Longitude is compared on the raw ints, so a box that crosses the
     * antimeridian is handled by the caller passing west > east, which is how
     * the map reports it.
     */
    fun inBounds(
        group: String,
        southLat: Double,
        westLon: Double,
        northLat: Double,
        eastLon: Double,
        limit: Int = 500,
    ): List<Place> {
        val g = groupNames.indexOf(group)
        if (g < 0 || limit <= 0) return emptyList()
        val start = groupFirst[g]
        val end = start + groupCount[g]
        val south = (southLat * SCALE).toInt()
        val north = (northLat * SCALE).toInt()
        val west = (westLon * SCALE).toInt()
        val east = (eastLon * SCALE).toInt()
        val wraps = west > east

        // WHY THIS KEEPS THE CENTRE RATHER THAN THE FIRST MATCHES. Records are
        // stored sorted by latitude, so taking the first `limit` hits and
        // stopping fills a busy map from the SOUTH EDGE and leaves the rest of
        // the screen empty -- in a dense city the user sees a band of pins
        // along the bottom and nothing where they are looking. When more than
        // `limit` fall inside the box, keep the ones nearest the middle of it.
        val centreLat = (southLat + northLat) / 2.0
        val centreLon = if (wraps) {
            var mid = (westLon + eastLon) / 2.0 + 180.0
            while (mid > 180.0) mid -= 360.0
            mid
        } else {
            (westLon + eastLon) / 2.0
        }

        // First pass: how many are inside? Cheap, and avoids the top-k work
        // entirely for the common case of a sparse view.
        var inside = 0
        for (i in start until end) {
            val y = lat[i]
            if (y < south || y > north) continue
            val x = lon[i]
            val within = if (wraps) x >= west || x <= east else x in west..east
            if (within) inside++
        }

        if (inside <= limit) {
            val out = ArrayList<Place>(minOf(inside, 64))
            for (i in start until end) {
                val y = lat[i]
                if (y < south || y > north) continue
                val x = lon[i]
                val within = if (wraps) x >= west || x <= east else x in west..east
                if (within) out.add(placeAt(group, i))
            }
            return out
        }

        val bestIdx = IntArray(limit) { -1 }
        val bestD2 = DoubleArray(limit) { Double.MAX_VALUE }
        for (i in start until end) {
            val y = lat[i]
            if (y < south || y > north) continue
            val x = lon[i]
            val within = if (wraps) x >= west || x <= east else x in west..east
            if (!within) continue
            val rowLat = y / SCALE
            val rowLon = x / SCALE
            val mean = Math.toRadians((centreLat + rowLat) / 2.0)
            val dy = (rowLat - centreLat) * 110_540.0
            val dx = lonDelta(centreLon, rowLon) * 111_320.0 * cos(mean)
            val d2 = dx * dx + dy * dy
            if (d2 >= bestD2[limit - 1]) continue
            var slot = limit - 1
            while (slot > 0 && bestD2[slot - 1] > d2) {
                bestD2[slot] = bestD2[slot - 1]
                bestIdx[slot] = bestIdx[slot - 1]
                slot--
            }
            bestD2[slot] = d2
            bestIdx[slot] = i
        }
        val out = ArrayList<Place>(limit)
        for (slot in 0 until limit) {
            val i = bestIdx[slot]
            if (i < 0) break
            out.add(placeAt(group, i))
        }
        return out
    }

    /**
     * Longitude difference the SHORT way round, in degrees.
     *
     * Without this, a query at Attu (+172.94) measured 17,000 km to a place
     * at -176 instead of ~400 km, because the raw subtraction walks the long
     * way round the globe. Alaska's Aleutians straddle the antimeridian, so
     * this is not a theoretical case -- it is the westernmost US soil.
     */
    private fun lonDelta(aLon: Double, bLon: Double): Double {
        var d = bLon - aLon
        while (d > 180.0) d -= 360.0
        while (d < -180.0) d += 360.0
        return d
    }

    fun metresBetween(aLat: Double, aLon: Double, bLat: Double, bLon: Double): Double {
        val mean = Math.toRadians((aLat + bLat) / 2.0)
        return hypot(lonDelta(aLon, bLon) * 111_320.0 * cos(mean),
            (bLat - aLat) * 110_540.0)
    }

    /** Degrees clockwise from north. */
    fun bearing(aLat: Double, aLon: Double, bLat: Double, bLon: Double): Double {
        val mean = Math.toRadians((aLat + bLat) / 2.0)
        val east = lonDelta(aLon, bLon) * 111_320.0 * cos(mean)
        val north = (bLat - aLat) * 110_540.0
        if (abs(east) < 1e-9 && abs(north) < 1e-9) return 0.0
        val deg = Math.toDegrees(atan2(east, north))
        return (deg + 360.0) % 360.0
    }
}
