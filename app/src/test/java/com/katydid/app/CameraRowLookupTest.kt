package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.tan
import kotlin.math.cos
import kotlin.math.PI

/**
 * A tapped camera is found by ROW INDEX, never by coordinate.
 *
 * ## The bug
 *
 * `queryRenderedFeatures` returns coordinates that have been through vector
 * tile encoding, so they are snapped to the tile's integer grid (4096 units
 * across a tile) and do NOT equal the dataset's values. Matching within
 * 1e-6 degrees therefore missed most of the time, and the card reported the
 * miss as "Direction not listed" - a statement about the camera, made on the
 * strength of the app failing to find its own row.
 *
 * Matching by position was wrong a second way: several rows can share a
 * position, so the first one won regardless of type. An ALPR could show a
 * traffic camera's maker.
 *
 * These tests quantise coordinates the way a tile does and prove the index
 * survives it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CameraRowLookupTest {

    /** Web-mercator tile x/y for a position, as MapLibre would compute them. */
    private fun tileOf(lat: Double, lon: Double, zoom: Int): Pair<Int, Int> {
        val n = 1 shl zoom
        val x = floor((lon + 180.0) / 360.0 * n).toInt()
        val latRad = lat * PI / 180.0
        val y = floor((1.0 - ln(tan(latRad) + 1.0 / cos(latRad)) / PI) / 2.0 * n).toInt()
        return x to y
    }

    /**
     * Snaps a position to the MVT integer grid, which is what a rendered
     * feature actually carries. Extent 4096 is the MapLibre default.
     */
    private fun quantise(lat: Double, lon: Double, zoom: Int): Pair<Double, Double> {
        val n = 1 shl zoom
        val extent = 4096.0
        val (tx, ty) = tileOf(lat, lon, zoom)

        val lonSpan = 360.0 / n
        val lonOrigin = tx * lonSpan - 180.0
        val qLon = lonOrigin + floor((lon - lonOrigin) / lonSpan * extent) / extent * lonSpan

        // Latitude is non-linear in mercator; approximate with the tile's own
        // latitude span, which is what matters for the size of the error.
        fun latOf(yTile: Double): Double {
            val m = PI * (1.0 - 2.0 * yTile / n)
            return 180.0 / PI * kotlin.math.atan(kotlin.math.sinh(m))
        }
        val latTop = latOf(ty.toDouble())
        val latBottom = latOf(ty + 1.0)
        val latSpan = latTop - latBottom
        val qLat = latTop - floor((latTop - lat) / latSpan * extent) / extent * latSpan
        return qLat to qLon
    }

    private fun index(): CameraIndex = CameraIndex.parse(
        java.io.File.createTempFile("cams", ".json").apply {
            writeText(
                """
                [
                  {"tables":{"mf":["Flock Safety","Genetec"]}},
                  {"lat": 38.25270, "lon": -85.75850, "type": "ALPR", "m": 0, "d": [90]},
                  {"lat": 38.25270, "lon": -85.75850, "type": "traffic_monitoring_camera", "m": 1},
                  {"lat": 38.26110, "lon": -85.76230, "type": "ALPR", "d": [0, 180]},
                  {"lat": 38.27400, "lon": -85.77990, "type": "camera"}
                ]
                """.trimIndent(),
            )
            deleteOnExit()
        },
    )

    // ---- the bug, demonstrated -----------------------------------------

    @Test
    fun `tile quantisation really does break a coordinate match`() {
        // If this ever stops failing, the premise of the fix has changed and
        // the rest of these tests are no longer testing anything.
        val data = index()
        var misses = 0
        for (zoom in 10..16) {
            val (qLat, qLon) = quantise(38.25270, -85.75850, zoom)
            if (data.detailsAt(qLat, qLon) == null) misses++
        }
        assertTrue(
            "quantised coordinates should miss a 1e-6 positional lookup at most zooms",
            misses >= 4,
        )
    }

    // ---- the fix --------------------------------------------------------

    @Test
    fun `row lookup is exact at every zoom from 10 to 16`() {
        val data = index()
        for (zoom in 10..16) {
            // Whatever the rendered geometry says, the feature's row index is
            // untouched by tile encoding.
            val row = data.rowAt(0)
            assertNotNull("row 0 must resolve at zoom $zoom", row)
            assertEquals(CameraKind.ALPR, row!!.camera.kind)
            assertEquals("Flock Safety", row.details.maker)
            assertEquals(90, row.details.directions?.get(0))
            // And the card gets the TRUE coordinates, not the quantised ones.
            val (qLat, qLon) = quantise(38.25270, -85.75850, zoom)
            assertEquals(38.25270, row.camera.latitude, 1e-12)
            assertTrue(
                "the quantised value should differ from the dataset's at zoom $zoom",
                abs(qLat - row.camera.latitude) > 0.0 || abs(qLon - row.camera.longitude) > 0.0,
            )
        }
    }

    @Test
    fun `two rows at one spot stay distinct`() {
        // The ALPR and the traffic camera share a position exactly. A
        // positional lookup returns whichever comes first; an index cannot.
        val data = index()
        val alpr = data.rowAt(0)!!
        val traffic = data.rowAt(1)!!
        assertEquals(CameraKind.ALPR, alpr.camera.kind)
        assertEquals(CameraKind.TRAFFIC, traffic.camera.kind)
        assertEquals("Flock Safety", alpr.details.maker)
        assertEquals("Genetec", traffic.details.maker)
        assertEquals(alpr.camera.latitude, traffic.camera.latitude, 1e-12)
        // They ARE the same place, which is what stackCount is counting.
        assertTrue(data.samePosition(0, 1))
        assertFalse(data.samePosition(0, 2))
    }

    @Test
    fun `an out-of-range row index resolves to nothing rather than guessing`() {
        val data = index()
        assertNull(data.rowAt(-1))
        assertNull(data.rowAt(9999))
        assertFalse(data.samePosition(0, 9999))
    }

    @Test
    fun `a row with no direction still resolves, and says so honestly`() {
        val data = index()
        val plain = data.rowAt(3)!!
        assertNull(plain.details.directions)
        assertEquals("Direction not listed", describeDirections(plain.details.directions))
    }

    @Test
    fun `a failed lookup and a missing direction are different claims`() {
        // "Details unavailable" means the app could not find the row.
        // "Direction not listed" means the row has no bearing.
        val unresolved = CameraSelection(
            camera = SurveillanceCamera(0.0, 0.0, null, CameraKind.OTHER),
            stackCount = 1,
            rowIndex = null,
            detailsKnown = false,
        )
        assertFalse(unresolved.detailsKnown)

        val resolved = CameraSelection(
            camera = index().rowAt(3)!!.camera,
            stackCount = 1,
            rowIndex = 3,
            detailsKnown = true,
        )
        assertTrue(resolved.detailsKnown)
        assertEquals(3, resolved.rowIndex)
    }

    @Test
    fun `the old map's selections still default to resolved`() {
        // The old map builds selections straight from dataset rows, so its
        // coordinates are exact and it carries no row index.
        val fromOldMap = CameraSelection(
            camera = SurveillanceCamera(38.25, -85.75, "ALPR", CameraKind.ALPR),
            stackCount = 2,
        )
        assertNull(fromOldMap.rowIndex)
        assertTrue(fromOldMap.detailsKnown)
    }
}
