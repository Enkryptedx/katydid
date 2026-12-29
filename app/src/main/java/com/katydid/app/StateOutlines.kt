package com.katydid.app

import android.content.Context

/**
 * Which state a point is in, from the real state shapes.
 *
 * The offer under the map ("Get the Kentucky map") used one rectangle per
 * state, and rectangles overlap at every state line: Cincinnati sits inside
 * Kentucky's box, Kansas City inside both Kansas's and Missouri's, and
 * Indiana's box reaches Louisville. This reads simplified outlines of the
 * actual Census boundaries - the same `cb_2023_us_state_500k` file the state
 * maps are clipped to, so an outline and its map cannot disagree - from
 * `assets/state-outlines.bin`, written by
 * `tools/build-state-outlines/build_state_outlines.py`.
 *
 * 51 shapes, 375 rings, about 43,000 points, 176 KB on disk. Parsed once,
 * lazily, and kept: the test itself is a bounding-box reject followed by an
 * even-odd ray cast, so it costs nothing worth measuring.
 */
class StateOutlines private constructor(private val states: List<Shape>) {

    /** One state: its box in scaled degrees, and its rings as interleaved x, y. */
    internal class Shape(
        val code: String,
        val minX: Int,
        val minY: Int,
        val maxX: Int,
        val maxY: Int,
        val rings: List<IntArray>,
    )

    val codes: List<String> get() = states.map { it.code }

    /**
     * The state containing this point, or null for the sea, a lake, Canada
     * or Mexico. Islands count: Key West is Florida, Adak is Alaska.
     */
    fun stateAt(latitude: Double, longitude: Double): String? {
        val x = (normalizeLongitude(longitude) * SCALE).toInt()
        val y = (latitude * SCALE).toInt()
        for (s in states) {
            if (x < s.minX || x > s.maxX || y < s.minY || y > s.maxY) continue
            if (contains(s, x, y)) return s.code
        }
        return null
    }

    private fun contains(s: Shape, x: Int, y: Int): Boolean {
        var inside = false
        for (ring in s.rings) {
            var i = 0
            val last = ring.size - 2
            while (i < last) {
                val x1 = ring[i]; val y1 = ring[i + 1]
                val x2 = ring[i + 2]; val y2 = ring[i + 3]
                if ((y1 > y) != (y2 > y)) {
                    // Crossing longitude at this latitude, in doubles so a
                    // near-vertical edge cannot round onto the point.
                    val xx = x1.toDouble() + (y - y1).toDouble() / (y2 - y1).toDouble() * (x2 - x1).toDouble()
                    if (x < xx) inside = !inside
                }
                i += 2
            }
        }
        return inside
    }

    companion object {
        const val ASSET = "state-outlines.bin"

        /** Degrees are stored as integers at this scale: about 1 m. */
        const val SCALE = 100_000.0

        private const val MAGIC = "KSO1"

        @Volatile
        private var cached: StateOutlines? = null

        /**
         * Alaska's Aleutians cross the antimeridian, so the asset keeps every
         * shape in one frame running west past -180. A query longitude is
         * folded the same way; anything in the eastern hemisphere lands far
         * outside every box and falls out on the first check.
         */
        fun normalizeLongitude(longitude: Double): Double = if (longitude > 0) longitude - 360.0 else longitude

        /** Parsed once per process. Safe to call from any thread. */
        fun load(context: Context): StateOutlines? {
            cached?.let { return it }
            synchronized(this) {
                cached?.let { return it }
                val parsed = runCatching {
                    context.applicationContext.assets.open(ASSET).use { parse(it.readBytes()) }
                }.getOrNull()
                cached = parsed
                return parsed
            }
        }

        fun parse(bytes: ByteArray): StateOutlines {
            var pos = 0
            fun u8(): Int = bytes[pos++].toInt() and 0xff
            fun u16(): Int = u8() or (u8() shl 8)
            fun i32(): Int = u8() or (u8() shl 8) or (u8() shl 16) or (u8() shl 24)
            fun varint(): Int {
                var result = 0
                var shift = 0
                while (true) {
                    val b = u8()
                    result = result or ((b and 0x7f) shl shift)
                    if (b and 0x80 == 0) break
                    shift += 7
                }
                // zig-zag
                return (result ushr 1) xor -(result and 1)
            }

            require(String(bytes, 0, 4, Charsets.US_ASCII) == MAGIC) { "not a Katydid outline asset" }
            pos = 4
            val count = u16()
            val shapes = ArrayList<Shape>(count)
            repeat(count) {
                val code = String(bytes, pos, 2, Charsets.US_ASCII); pos += 2
                val minX = i32(); val minY = i32(); val maxX = i32(); val maxY = i32()
                val ringCount = u16()
                val rings = ArrayList<IntArray>(ringCount)
                repeat(ringCount) {
                    val points = u16()
                    val ring = IntArray(points * 2)
                    var x = i32(); var y = i32()
                    ring[0] = x; ring[1] = y
                    for (p in 1 until points) {
                        x += varint(); y += varint()
                        ring[p * 2] = x; ring[p * 2 + 1] = y
                    }
                    rings.add(ring)
                }
                shapes.add(Shape(code, minX, minY, maxX, maxY, rings))
            }
            return StateOutlines(shapes)
        }
    }
}
