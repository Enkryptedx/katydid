package com.katydid.app

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * The state layers' shape: what is drawn, in what order, in colours that meet
 * the overview without a seam, with small roads findable at night.
 */
@RunWith(RobolectricTestRunner::class)
class StateMapLayersTest {

    private fun overviewColour(style: String, layerId: String, prop: String): String {
        val json = JSONObject(File("src/main/assets/$style").readText())
        val layers = json.getJSONArray("layers")
        for (i in 0 until layers.length()) {
            val l = layers.getJSONObject(i)
            if (l.getString("id") == layerId) return l.getJSONObject("paint").getString(prop)
        }
        error("$layerId not in $style")
    }

    @Test
    fun `earth and water match the overview exactly, day and night`() {
        assertEquals(overviewColour("style-app.json", "us-earth", "fill-color"), StateMapLayers.DAY.earth)
        assertEquals(overviewColour("style-app.json", "us-water", "fill-color"), StateMapLayers.DAY.water)
        assertEquals(overviewColour("style-app.json", "us-water-lines", "line-color"), StateMapLayers.DAY.waterLine)
        assertEquals(overviewColour("style-app-night.json", "us-earth", "fill-color"), StateMapLayers.NIGHT.earth)
        assertEquals(overviewColour("style-app-night.json", "us-water", "fill-color"), StateMapLayers.NIGHT.water)
        assertEquals(overviewColour("style-app-night.json", "us-water-lines", "line-color"), StateMapLayers.NIGHT.waterLine)
    }

    @Test
    fun `draw order is fills, then roads small to large, then labels`() {
        val ids = StateMapLayers.layerIds("KY")
        assertEquals(10, ids.size)
        assertTrue(ids.all { it.startsWith("state-KY-") })
        val order = StateMapLayers.LAYER_SUFFIXES
        fun at(s: String) = order.indexOf(s)
        assertTrue(at("earth") < at("park"))
        assertTrue(at("park") < at("water"))
        assertTrue(at("water") < at("road-path"))
        assertTrue(at("road-path") < at("road-minor"))
        assertTrue(at("road-minor") < at("road-major"))
        assertTrue(at("road-major") < at("road-highway"))
        assertTrue(at("road-highway") < at("road-label"))
        assertTrue(at("road-label") < at("place"))
        // Two states never collide on ids or source.
        assertTrue(StateMapLayers.layerIds("IN").none { it in ids })
        assertTrue(StateMapLayers.sourceId("KY") != StateMapLayers.sourceId("IN"))
    }

    @Test
    fun `the state layers sit above the saved-area tint, below places`() {
        assertEquals(NewMap.SAVED_TINT_LAYER, StateMapLayers.ANCHOR_ABOVE)
    }

    private fun luminance(hex: String): Double {
        val r = hex.substring(1, 3).toInt(16) / 255.0
        val g = hex.substring(3, 5).toInt(16) / 255.0
        val b = hex.substring(5, 7).toInt(16) / 255.0
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }

    private fun contrast(a: String, b: String): Double {
        val la = luminance(a); val lb = luminance(b)
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }

    @Test
    fun `night keeps the dark red theme and small roads easy to see`() {
        val n = StateMapLayers.NIGHT
        // Nothing on the night map reaches for white.
        for (c in listOf(n.earth, n.park, n.water, n.waterLine, n.roadPath, n.roadMinor, n.roadMajor, n.roadHighway, n.roadLabel, n.place)) {
            // Ground and lines stay dim; the highway is the one bright line by
            // design; text may go brighter still because it has to be read -
            // and it is the overview's own night label colour.
            val ceiling = when (c) {
                n.roadLabel, n.place -> 0.6
                n.roadHighway -> 0.5
                else -> 0.35
            }
            assertTrue(c, luminance(c) < ceiling)
            // Red-dominant: R channel is the largest.
            val r = c.substring(1, 3).toInt(16); val g = c.substring(3, 5).toInt(16); val b = c.substring(5, 7).toInt(16)
            assertTrue(c, r >= g && r >= b)
        }
        // Minor roads stand off the night ground at least as well as they do
        // by day, and are drawn wider.
        val nightMinor = contrast(n.roadMinor, n.earth)
        val dayMinor = contrast(StateMapLayers.DAY.roadMinor, StateMapLayers.DAY.earth)
        assertTrue("night $nightMinor vs day $dayMinor", nightMinor >= dayMinor)
        assertTrue(n.minorRoadBoost > 0f)
        assertEquals(0f, StateMapLayers.DAY.minorRoadBoost)
        // The hierarchy still reads: highway brighter than major, major than minor.
        assertTrue(luminance(n.roadHighway) > luminance(n.roadMajor))
        assertTrue(luminance(n.roadMajor) > luminance(n.roadMinor))
    }

    @Test
    fun `kind vocabularies are the ones read from a real tile`() {
        for (k in listOf("park", "forest", "wood", "grass", "cemetery", "golf_course")) assertTrue(k in StateMapLayers.PARK_KINDS)
        for (k in listOf("water", "lake", "river", "canal")) assertTrue(k in StateMapLayers.WATER_KINDS)
        assertFalse("residential" in StateMapLayers.PARK_KINDS)
    }
}
