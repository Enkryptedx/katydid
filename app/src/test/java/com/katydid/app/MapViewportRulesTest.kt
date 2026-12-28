package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The rules that must hold whichever map is on screen.
 *
 * Every bug in this area had one shape: a value published by only ONE map,
 * consumed by code that assumed it was always fresh. The new map never
 * published bounds, so the viewport was unknown - and unknown was being drawn
 * as a confident "No cameras in view" over a city full of them.
 */
class MapViewportRulesTest {

    private fun bounds(
        south: Double = 38.20,
        north: Double = 38.30,
        west: Double = -85.80,
        east: Double = -85.70,
        zoom: Double = 12.0,
    ) = MapBounds(south = south, north = north, west = west, east = east, zoom = zoom)

    // ---- unknown bounds say NOTHING ------------------------------------

    @Test
    fun `an unknown viewport renders no pill at all`() {
        assertNull("unknown must render nothing", MapViewportRules.inViewText(null, false))
        assertNull(MapViewportRules.inViewText(null, true))
    }

    @Test
    fun `unknown is never reported as zero`() {
        val unknown = MapViewportRules.inViewText(null, false)
        assertNull(unknown)
        // And the text for a real zero must not be reachable from a null count.
        assertTrue(MapViewportRules.inViewText(0, false)!!.contains("No cameras in view"))
    }

    @Test
    fun `a measured zero is still reported`() {
        // A viewport that WAS measured and genuinely holds nothing is a fact,
        // and the user should see it.
        assertEquals("No cameras in view", MapViewportRules.inViewText(0, false))
        assertEquals("No cameras in view (filtered)", MapViewportRules.inViewText(0, true))
        assertEquals("1 camera in view", MapViewportRules.inViewText(1, false))
        assertEquals("1,234 cameras in view", MapViewportRules.inViewText(1234, false))
    }

    @Test
    fun `bounds from one map never survive a switch to the other`() {
        // The outgoing map's rectangle describes a view nobody is looking at.
        assertFalse(MapViewportRules.boundsSurviveMapSwitch())
    }

    // ---- the save centre follows whichever map is showing ---------------

    @Test
    fun `an unknown viewport has no centre and cannot be saved`() {
        assertNull(MapViewportRules.centre(null))
        assertFalse(
            "saving from an unknown centre would write a map of the Gulf of Guinea",
            MapViewportRules.canSave(null),
        )
    }

    @Test
    fun `the save centre is the midpoint of whichever map reported`() {
        val centre = MapViewportRules.centre(bounds())
        assertEquals(38.25, centre!!.first, 1e-9)
        assertEquals(-85.75, centre.second, 1e-9)
        assertTrue(MapViewportRules.canSave(bounds()))
    }

    @Test
    fun `identical bounds give an identical centre whichever map published them`() {
        // The old map reports a rectangle; the new map reports the same
        // rectangle. "Save this area" must choose the same place either way.
        val fromOldMap = bounds()
        val fromNewMap = MapBounds(
            south = 38.20, north = 38.30, west = -85.80, east = -85.70, zoom = 12.0,
        )
        assertEquals(MapViewportRules.centre(fromOldMap), MapViewportRules.centre(fromNewMap))
    }

    // ---- same camera count on both maps for the same bounds -------------

    @Test
    fun `the same bounds yield the same camera count whichever map reported them`() {
        // Both maps now feed one `bounds`, so the count comes from a single
        // pipeline. This asserts that pipeline is a pure function of the
        // rectangle - if it ever depends on which renderer asked, the two
        // maps would disagree about the same view.
        val index = CameraIndex(
            doubleArrayOf(38.25, 38.26, 38.27, 40.00),
            doubleArrayOf(-85.75, -85.76, -85.74, -80.00),
            arrayOf("ALPR", "camera", "ALPR", "ALPR"),
            byteArrayOf(
                CameraKind.ALPR.ordinal.toByte(),
                CameraKind.CAMERA.ordinal.toByte(),
                CameraKind.ALPR.ordinal.toByte(),
                CameraKind.ALPR.ordinal.toByte(),
            ),
        )
        val box = bounds()
        fun countFor(b: MapBounds) = index.clusterInBounds(
            south = b.south, north = b.north, west = b.west, east = b.east,
            allowed = CameraKind.entries.toSet(),
            cellLatDeg = 0.01, cellLonDeg = 0.01, maxClusters = 1200,
        ).total

        val viaOldMap = countFor(box)
        val viaNewMap = countFor(
            MapBounds(south = 38.20, north = 38.30, west = -85.80, east = -85.70, zoom = 12.0),
        )
        assertEquals("both maps must agree about the same rectangle", viaOldMap, viaNewMap)
        assertEquals("the far-away camera is outside the box", 3, viaOldMap)
    }
}
