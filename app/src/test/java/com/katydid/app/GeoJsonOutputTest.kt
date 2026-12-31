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
    fun `every per-kind source is valid JSON and together they hold each camera once`() {
        val index = indexOf(
            "ALPR", "camera", "gunshot_detector", "speed_camera",
            "red_light_camera", "traffic_monitoring_camera", "guard", null,
        )
        val (perKind, national) = buildGeoJson(index)
        var counted = 0
        val rows = HashSet<Int>()
        for (kind in CameraKind.entries) {
            val feats = features(perKind.getValue(kind))          // parses or the test fails
            counted += feats.length()
            for (i in 0 until feats.length()) rows += feats.getJSONObject(i).getJSONObject("properties").getInt("i")
        }
        assertEquals("per-kind features must total the dataset", index.size, counted)
        assertEquals("no camera appears twice", index.size, rows.size)
        // The national source holds CELLS whose counts sum to the dataset.
        val cells = features(national)
        var sum = 0
        for (i in 0 until cells.length()) sum += cells.getJSONObject(i).getJSONObject("properties").getInt("n")
        assertEquals(index.size, sum)
    }

    @Test
    fun `feature counts match the dataset for every kind`() {
        val index = indexOf("ALPR", "ALPR", "camera", "gunshot_detector", "ALPR")
        val (perKind, _) = buildGeoJson(index)
        assertEquals(3, features(perKind.getValue(CameraKind.ALPR)).length())
        assertEquals(1, features(perKind.getValue(CameraKind.CAMERA)).length())
        assertEquals(1, features(perKind.getValue(CameraKind.GUNSHOT)).length())
        assertEquals(0, features(perKind.getValue(CameraKind.SPEED)).length())
    }

    @Test
    fun `a national cell of one camera keeps its row, a cell of many does not`() {
        // indexOf steps cameras 0.001 deg apart (see helper), inside one 0.02 deg cell, so
        // three ALPRs share one cell and the lone camera has its own.
        val index = indexOf("ALPR", "ALPR", "ALPR", "camera")
        val (_, national) = buildGeoJson(index)
        val cells = features(national)
        assertEquals(2, cells.length())
        for (i in 0 until cells.length()) {
            val p = cells.getJSONObject(i).getJSONObject("properties")
            if (p.getString("kind") == "ALPR") {
                assertEquals(3, p.getInt("n")); assertEquals(3, p.getInt("n_ALPR")); assertFalse(p.has("i"))
                // Only its own kind's count. The zeros for the other kinds were
                // most of a string that ran a small phone out of memory.
                assertFalse(p.has("n_CAMERA"))
            } else {
                assertEquals(1, p.getInt("n")); assertEquals(1, p.getInt("n_CAMERA")); assertTrue(p.has("i"))
            }
        }
    }

    @Test
    fun `the exact broken shape never appears again`() {
        val (perKind, national) = buildGeoJson(indexOf("ALPR"))
        val alpr = perKind.getValue(CameraKind.ALPR)
        // The precise output of the shipped bug.
        assertFalse(alpr, alpr.contains("\"t\":ALPR"))
        assertFalse(national, national.contains("\"t\":ALPR"))
        // And the property must actually be there, properly quoted.
        val props = features(alpr).getJSONObject(0).getJSONObject("properties")
        assertEquals("ALPR", props.getString("t"))
    }

    @Test
    fun `a null type yields a feature with no type property`() {
        val (perKind, national) = buildGeoJson(indexOf(null))
        val feats = features(perKind.getValue(CameraKind.OTHER))
        assertEquals(1, feats.length())
        val props = feats.getJSONObject(0).getJSONObject("properties")
        assertFalse("a null type must be omitted, not written as \"null\"", props.has("t"))
        // The national cell carries the kind.
        assertEquals(CameraKind.OTHER.name, features(national).getJSONObject(0).getJSONObject("properties").getString("kind"))
    }
}
