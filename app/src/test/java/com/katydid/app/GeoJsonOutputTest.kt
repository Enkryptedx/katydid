package com.katydid.app

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The GeoJSON handed to MapLibre must be valid JSON.
 *
 * ## The bug this exists for
 *
 * The per-kind features were assembled by hand:
 *
 *     target.append("""{"type":"Feature","properties":{"t":""")
 *
 * That LOOKS like it ends with `"t":"`, but the value's opening quote is
 * swallowed by the closing triple-quote, so every feature emitted
 * `{"t":ALPR"}`. MapLibre rejected the whole source, and a rejected source
 * draws nothing - which on a map is indistinguishable from "there are no
 * cameras here". Every pin and cluster above the combined zoom vanished and
 * the map looked clean.
 *
 * The combined source survived purely by accident: it happened to be written
 * with four quotes rather than three.
 *
 * ## Why these tests are shaped like this
 *
 * Parsing with a REAL parser is the whole point. Any test that merely checked
 * for substrings, or counted commas, would have passed the broken output.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GeoJsonOutputTest {

    private fun indexOf(vararg types: String?): CameraIndex {
        val n = types.size
        return CameraIndex(
            DoubleArray(n) { 38.25 + it * 0.001 },
            DoubleArray(n) { -85.75 - it * 0.001 },
            Array(n) { types[it] },
            ByteArray(n) { classifyCameraType(types[it]).ordinal.toByte() },
        )
    }

    private fun features(json: String): JSONArray {
        val root = JSONObject(json)          // throws on invalid JSON
        assertEquals("FeatureCollection", root.getString("type"))
        return root.getJSONArray("features")
    }

    @Test
    fun `the one source is valid JSON and holds every camera with its kind`() {
        val index = indexOf(
            "ALPR", "camera", "gunshot_detector", "speed_camera",
            "red_light_camera", "traffic_monitoring_camera", "guard", null,
        )
        val combined = buildGeoJson(index)
        val feats = features(combined)          // parses or the test fails
        assertEquals("the source must hold every camera", index.size, feats.length())
        val kinds = (0 until feats.length()).map { feats.getJSONObject(it).getJSONObject("properties").getString("kind") }
        assertTrue(kinds.all { k -> CameraKind.entries.any { it.name == k } })
    }

    @Test
    fun `per-kind counts come out of the one source`() {
        val index = indexOf("ALPR", "ALPR", "camera", "gunshot_detector", "ALPR")
        val feats = features(buildGeoJson(index))
        val byKind = (0 until feats.length()).groupingBy {
            feats.getJSONObject(it).getJSONObject("properties").getString("kind")
        }.eachCount()
        assertEquals(3, byKind[CameraKind.ALPR.name])
        assertEquals(1, byKind[CameraKind.CAMERA.name])
        assertEquals(1, byKind[CameraKind.GUNSHOT.name])
        assertEquals(null, byKind[CameraKind.SPEED.name])
    }

    @Test
    fun `the exact broken shape never appears again`() {
        val combined = buildGeoJson(indexOf("ALPR"))
        // The precise output of the shipped bug.
        assertFalse(combined, combined.contains("\"t\":ALPR"))
        // And the property must actually be there, properly quoted.
        val props = features(combined).getJSONObject(0).getJSONObject("properties")
        assertEquals("ALPR", props.getString("t"))
    }

    @Test
    fun `a null type yields a feature with no type property`() {
        val combined = buildGeoJson(indexOf(null))
        val feats = features(combined)
        assertEquals(1, feats.length())
        val props = feats.getJSONObject(0).getJSONObject("properties")
        assertFalse("a null type must be omitted, not written as \"null\"", props.has("t"))
        // The kind is always carried.
        assertEquals(CameraKind.OTHER.name, props.getString("kind"))
    }
}
