package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.util.zip.GZIPOutputStream
import kotlin.math.abs

/**
 * The bundled places list must answer the same thing a slow, obvious
 * implementation would, and must never take the app down.
 */
class PlacesIndexTest {

    private val assetBytes: ByteArray by lazy {
        File("src/main/assets/places-us.bin").readBytes()
    }

    /** Counts straight out of the merged JSON, independent of the asset. */
    private val mergedCounts: Map<String, Int> by lazy {
        val text = File("../data/places-merged.json").readText()
        // The header's own counts block, read without a JSON library: this is
        // a cross-check against a DIFFERENT file, so it must not reuse the
        // reader under test.
        val start = text.indexOf("\"counts\":{") + "\"counts\":{".length
        val end = text.indexOf("}", start)
        text.substring(start, end).split(",").associate { pair ->
            val (k, v) = pair.split(":")
            k.trim('"') to v.trim().toInt()
        }
    }

    @Before
    fun load() {
        PlacesIndex.resetForTest()
        PlacesIndex.loadFromGzip(assetBytes)
    }

    // ---------------------------------------------------------- counts
    @Test
    fun `the asset loads and is not damaged`() {
        assertFalse(PlacesIndex.isDamaged)
        assertTrue(PlacesIndex.size > 300_000)
    }

    @Test
    fun `every group count matches the merged file`() {
        assertEquals(mergedCounts.keys.sorted(), PlacesIndex.groups().sorted())
        for ((group, expected) in mergedCounts) {
            assertEquals("count for $group", expected, PlacesIndex.countFor(group))
        }
    }

    @Test
    fun `the group counts add up to the whole index`() {
        assertEquals(PlacesIndex.size, mergedCounts.values.sum())
    }

    @Test
    fun `counting inside a box agrees with listing it`() {
        for (group in mergedCounts.keys) {
            // Around Indianapolis, and a box across the 180th meridian.
            for (box in listOf(listOf(39.5, -86.5, 40.0, -85.9), listOf(50.0, 170.0, 56.0, -160.0))) {
                val (south, west, north, east) = box
                assertEquals(
                    group,
                    PlacesIndex.inBounds(group, south, west, north, east, limit = Int.MAX_VALUE).size,
                    PlacesIndex.countInBounds(group, south, west, north, east),
                )
            }
        }
        assertEquals(0, PlacesIndex.countInBounds("castle", 0.0, 0.0, 1.0, 1.0))
    }

    // ---------------------------------------------------------- nearest
    /** The obvious implementation: look at everything, sort, take the top. */
    private fun slowNearest(group: String, lat: Double, lon: Double, limit: Int):
        List<Pair<Double, String?>> {
        val all = PlacesIndex.inBounds(group, -90.0, -180.0, 90.0, 180.0,
            limit = Int.MAX_VALUE)
        return all.map { PlacesIndex.metresBetween(lat, lon, it.lat, it.lon) to it.name }
            .sortedBy { it.first }
            .take(limit)
    }

    private val probes = listOf(
        "Indianapolis" to (39.7684 to -86.1581),
        "Washington DC" to (38.9072 to -77.0369),
        "KY/IN state line, Louisville" to (38.2700 to -85.7600),
        "KS/MO state line, Kansas City" to (39.1000 to -94.5800),
        "Adak, Alaska" to (51.8800 to -176.6300),
        "Attu, Alaska past 180" to (52.9100 to 172.9400),
        "Anchorage" to (61.2181 to -149.9003),
        "Honolulu" to (21.3069 to -157.8583),
        "Hilo, Hawaii" to (19.7070 to -155.0885),
        "New York City" to (40.7128 to -74.0060),
        "Los Angeles" to (34.0522 to -118.2437),
        "Chicago" to (41.8781 to -87.6298),
        "Houston" to (29.7604 to -95.3698),
        "Denver" to (39.7392 to -104.9903),
        "Miami" to (25.7617 to -80.1918),
        "Seattle" to (47.6062 to -122.3321),
        "rural Nevada" to (39.0000 to -117.0000),
        "rural Montana" to (47.0000 to -108.0000),
        "Key West" to (24.5551 to -81.7800),
        "Caribou, Maine" to (46.8600 to -68.0100),
    )

    @Test
    fun `nearest matches a slow check at twenty points`() {
        assertEquals(20, probes.size)
        for ((label, point) in probes) {
            val (lat, lon) = point
            val fast = PlacesIndex.nearest("pharmacy", lat, lon, limit = 5)
            val slow = slowNearest("pharmacy", lat, lon, 5)
            assertEquals("$label: result count", slow.size, fast.size)
            for (i in fast.indices) {
                assertEquals(
                    "$label: distance at $i",
                    slow[i].first, fast[i].metres, 0.5,
                )
            }
        }
    }

    @Test
    fun `nearest works for every group at a point in Indiana`() {
        for (group in PlacesIndex.groups()) {
            val hits = PlacesIndex.nearest(group, 39.7684, -86.1581, limit = 3)
            assertTrue("$group returned nothing", hits.isNotEmpty())
            // Sorted, closest first.
            for (i in 1 until hits.size) {
                assertTrue("$group out of order",
                    hits[i].metres >= hits[i - 1].metres - 0.001)
            }
        }
    }

    @Test
    fun `the aleutians past 180 are reachable`() {
        val hits = PlacesIndex.nearest("fuel", 52.91, 172.94, limit = 1)
        // Attu has no fuel station; the point of this test is that a positive
        // longitude does not throw, and does not silently match the far side
        // of the world at a plausible-looking distance.
        for (hit in hits) {
            assertTrue("a positive-longitude query matched something absurd",
                hit.metres < 20_000_000.0)
        }
    }

    @Test
    fun `distance and direction are reported`() {
        val hits = PlacesIndex.nearest("hospital", 39.7684, -86.1581, limit = 1)
        assertTrue(hits.isNotEmpty())
        val hit = hits.first()
        assertTrue(hit.metres >= 0.0)
        assertTrue(hit.bearingDegrees >= 0.0 && hit.bearingDegrees < 360.0)
        assertTrue(hit.compass in listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW"))
    }

    @Test
    fun `bearing points the right way`() {
        // Due north and due east of a reference point.
        assertEquals(0.0, PlacesIndex.bearing(40.0, -80.0, 40.1, -80.0), 1.0)
        assertEquals(90.0, PlacesIndex.bearing(40.0, -80.0, 40.0, -79.9), 1.0)
        assertEquals(180.0, PlacesIndex.bearing(40.0, -80.0, 39.9, -80.0), 1.0)
        assertEquals(270.0, PlacesIndex.bearing(40.0, -80.0, 40.0, -80.1), 1.0)
    }

    @Test
    fun `a within limit excludes anything further`() {
        val hits = PlacesIndex.nearest("fuel", 39.7684, -86.1581,
            limit = 50, withinMetres = 1_000.0)
        for (hit in hits) assertTrue(hit.metres <= 1_000.0)
    }

    // ---------------------------------------------------------- bounds
    @Test
    fun `in bounds returns only places inside the box and obeys the limit`() {
        val box = PlacesIndex.inBounds("pharmacy", 38.80, -77.15, 39.00, -76.90,
            limit = 100)
        assertTrue(box.isNotEmpty())
        assertTrue(box.size <= 100)
        for (place in box) {
            assertTrue(place.lat in 38.80..39.00)
            assertTrue(place.lon in -77.15..-76.90)
        }
    }

    @Test
    fun `an unknown group answers emptily rather than throwing`() {
        assertTrue(PlacesIndex.nearest("laundromat", 40.0, -80.0).isEmpty())
        assertTrue(PlacesIndex.inBounds("laundromat", 39.0, -81.0, 41.0, -79.0)
            .isEmpty())
        assertEquals(0, PlacesIndex.countFor("laundromat"))
    }

    // ------------------------------------------------------------ marks
    @Test
    fun `the emergency room and specialty marks survive the round trip`() {
        val hospitals = PlacesIndex.inBounds("hospital", 24.0, -125.0, 50.0, -66.0,
            limit = Int.MAX_VALUE)
        assertTrue("no ER marks survived",
            hospitals.count { it.hasEmergencyRoom } > 1_000)
        assertTrue("no specialty marks survived",
            hospitals.count { it.isSpecialty } > 100)
    }

    @Test
    fun `the may be closed mark survives and only on pharmacies`() {
        var flagged = 0
        for (group in PlacesIndex.groups()) {
            val all = PlacesIndex.inBounds(group, -90.0, -180.0, 90.0, 180.0,
                limit = Int.MAX_VALUE)
            val marked = all.count { it.mayBeClosed }
            if (group == "pharmacy") flagged = marked else
                assertEquals("$group should carry no may-be-closed mark", 0, marked)
        }
        assertTrue("expected the may-be-closed pharmacies", flagged > 500)
    }

    @Test
    fun `accented names survive as UTF-8`() {
        val all = PlacesIndex.inBounds("supermarket", -90.0, -180.0, 90.0, 180.0,
            limit = Int.MAX_VALUE)
        val accented = all.mapNotNull { it.name }
            .filter { name -> name.any { it.code > 127 } }
        assertTrue("no accented names at all -- suspect a charset problem",
            accented.isNotEmpty())
        // No replacement characters: a mangled decode shows up as U+FFFD.
        for (name in accented) {
            assertFalse("mojibake in $name", name.contains('\uFFFD'))
        }
    }

    // ---------------------------------------------------------- damaged
    @Test
    fun `a truncated file gives an empty answer and does not throw`() {
        PlacesIndex.resetForTest()
        PlacesIndex.loadFromGzip(assetBytes.copyOf(assetBytes.size / 3))
        assertTrue(PlacesIndex.isDamaged)
        assertEquals(0, PlacesIndex.size)
        assertTrue(PlacesIndex.nearest("pharmacy", 39.0, -86.0).isEmpty())
        assertTrue(PlacesIndex.inBounds("pharmacy", 38.0, -87.0, 40.0, -85.0)
            .isEmpty())
    }

    @Test
    fun `random bytes give an empty answer and do not throw`() {
        PlacesIndex.resetForTest()
        PlacesIndex.loadFromGzip(ByteArray(4096) { it.toByte() })
        assertTrue(PlacesIndex.isDamaged)
        assertEquals(0, PlacesIndex.size)
        assertTrue(PlacesIndex.nearest("fuel", 39.0, -86.0).isEmpty())
    }

    @Test
    fun `a valid gzip with the wrong magic is refused`() {
        val bogus = java.io.ByteArrayOutputStream().also { out ->
            GZIPOutputStream(out).use { it.write("NOPE and then some".toByteArray()) }
        }.toByteArray()
        PlacesIndex.resetForTest()
        PlacesIndex.loadFromGzip(bogus)
        assertTrue(PlacesIndex.isDamaged)
        assertEquals(0, PlacesIndex.size)
    }

    @Test
    fun `an empty byte array is refused`() {
        PlacesIndex.resetForTest()
        PlacesIndex.loadFromGzip(ByteArray(0))
        assertTrue(PlacesIndex.isDamaged)
        assertEquals(0, PlacesIndex.size)
    }

    // ------------------------------------------------------------- speed
    @Test
    fun `a nearest lookup is well inside half a second`() {
        // Fuel is the largest group at ~129k.
        PlacesIndex.nearest("fuel", 39.7684, -86.1581, limit = 10)   // warm
        val started = System.nanoTime()
        repeat(20) { PlacesIndex.nearest("fuel", 39.7684, -86.1581, limit = 10) }
        val perCallMs = (System.nanoTime() - started) / 20.0 / 1_000_000.0
        assertTrue("nearest took ${perCallMs}ms per call", perCallMs < 500.0)
    }

    @Test
    fun `measure slowest lookup and retained memory`() {
        val runtime = Runtime.getRuntime()
        PlacesIndex.resetForTest()
        repeat(3) { runtime.gc(); Thread.sleep(50) }
        val before = runtime.totalMemory() - runtime.freeMemory()
        PlacesIndex.loadFromGzip(assetBytes)
        repeat(3) { runtime.gc(); Thread.sleep(50) }
        val after = runtime.totalMemory() - runtime.freeMemory()
        val retainedMb = (after - before) / 1024.0 / 1024.0

        var worstMs = 0.0
        var worstWhere = ""
        for (group in PlacesIndex.groups()) {
            PlacesIndex.nearest(group, 39.7684, -86.1581, limit = 10)   // warm
            for ((label, point) in probes) {
                val (lat, lon) = point
                val t0 = System.nanoTime()
                PlacesIndex.nearest(group, lat, lon, limit = 10)
                val ms = (System.nanoTime() - t0) / 1_000_000.0
                if (ms > worstMs) { worstMs = ms; worstWhere = "$group @ $label" }
            }
        }
        println("MEASURE slowestLookupMs=%.1f at %s".format(worstMs, worstWhere))
        println("MEASURE retainedMb=%.1f places=%d".format(retainedMb, PlacesIndex.size))
        assertTrue("slowest lookup ${worstMs}ms at $worstWhere", worstMs < 500.0)
    }

    @Test
    fun `measure load time`() {
        PlacesIndex.resetForTest()
        PlacesIndex.loadFromGzip(assetBytes)          // warm the JIT
        var best = Double.MAX_VALUE
        repeat(5) {
            PlacesIndex.resetForTest()
            val t0 = System.nanoTime()
            PlacesIndex.loadFromGzip(assetBytes)
            val ms = (System.nanoTime() - t0) / 1_000_000.0
            if (ms < best) best = ms
        }
        println("MEASURE loadMs=%.0f places=%d".format(best, PlacesIndex.size))
        assertTrue(PlacesIndex.size > 300_000)
    }

    // ------------------------------------------------- inBounds centre bias
    @Test
    fun `a crowded box keeps the middle, not the southern edge`() {
        // Records are stored sorted by latitude, so taking the first `limit`
        // hits and stopping filled a busy map from the SOUTH EDGE and left the
        // rest of the screen empty. Downtown Indianapolis has far more than 20
        // fuel stations, so a capped query must straddle the centre latitude.
        val south = 39.70; val north = 39.84
        val centre = (south + north) / 2.0
        val capped = PlacesIndex.inBounds("fuel", south, -86.25, north, -86.05,
            limit = 20)
        assertEquals(20, capped.size)
        val below = capped.count { it.lat < centre }
        val above = capped.count { it.lat >= centre }
        assertTrue("all 20 sat below the centre: south-edge bias is back",
            below > 0 && above > 0)
        // And every one must still be inside the box.
        for (p in capped) {
            assertTrue(p.lat in south..north)
            assertTrue(p.lon in -86.25..-86.05)
        }
    }

    @Test
    fun `a capped box returns places nearer the centre than the ones it drops`() {
        val south = 39.70; val north = 39.84
        val west = -86.25; val east = -86.05
        val cLat = (south + north) / 2.0
        val cLon = (west + east) / 2.0
        val all = PlacesIndex.inBounds("fuel", south, west, north, east,
            limit = Int.MAX_VALUE)
        val capped = PlacesIndex.inBounds("fuel", south, west, north, east,
            limit = 20)
        assertTrue("box is not crowded enough to test the cap", all.size > 20)
        val keptIds = capped.map { it.lat to it.lon }.toSet()
        val dropped = all.filter { (it.lat to it.lon) !in keptIds }
        val worstKept = capped.maxOf { PlacesIndex.metresBetween(cLat, cLon, it.lat, it.lon) }
        val bestDropped = dropped.minOf { PlacesIndex.metresBetween(cLat, cLon, it.lat, it.lon) }
        assertTrue("a dropped place was nearer the centre than a kept one",
            bestDropped >= worstKept - 0.001)
    }

    @Test
    fun `an uncrowded box still returns everything inside it`() {
        val all = PlacesIndex.inBounds("hospital", 39.70, -86.25, 39.84, -86.05,
            limit = Int.MAX_VALUE)
        val same = PlacesIndex.inBounds("hospital", 39.70, -86.25, 39.84, -86.05,
            limit = all.size + 50)
        assertEquals(all.size, same.size)
    }
}
