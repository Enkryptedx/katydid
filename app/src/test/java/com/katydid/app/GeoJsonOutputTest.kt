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
    fun `every per-kind source and the combined source are valid JSON`() {
        val index = indexOf(
            "ALPR", "camera", "gunshot_detector", "speed_camera",
            "red_light_camera", "traffic_monitoring_camera", "guard", null,
        )
        val (perKind, combined) = buildGeoJson(index)

        var counted = 0
        for (kind in CameraKind.entries) {
            val json = perKind.getValue(kind)
            val feats = features(json)          // parses or the test fails
            counted += feats.length()
        }
        assertEquals("per-kind features must total the dataset", index.size, counted)
        assertEquals("combined must hold every camera", index.size, features(combined).length())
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
    fun `the exact broken shape never appears again`() {
        val (perKind, combined) = buildGeoJson(indexOf("ALPR"))
        val alpr = perKind.getValue(CameraKind.ALPR)
        // The precise output of the shipped bug.
        assertFalse(alpr, alpr.contains("\"t\":ALPR"))
        assertFalse(combined, combined.contains("\"t\":ALPR"))
        // And the property must actually be there, properly quoted.
        val props = features(alpr).getJSONObject(0).getJSONObject("properties")
        assertEquals("ALPR", props.getString("t"))
    }

    @Test
    fun `a null type yields a feature with no type property`() {
        val (perKind, combined) = buildGeoJson(indexOf(null))
        val feats = features(perKind.getValue(CameraKind.OTHER))
        assertEquals(1, feats.length())
        val props = feats.getJSONObject(0).getJSONObject("properties")
        assertFalse("a null type must be omitted, not written as \"null\"", props.has("t"))
        // The combined source still carries the kind.
        assertEquals(
            CameraKind.OTHER.name,
            features(combined).getJSONObject(0).getJSONObject("properties").getString("kind"),
        )
    }

    @Test
    fun `an empty type still produces valid JSON`() {
        val (perKind, _) = buildGeoJson(indexOf(""))
        val feats = features(perKind.getValue(CameraKind.OTHER))
        assertEquals(1, feats.length())
        assertEquals("", feats.getJSONObject(0).getJSONObject("properties").getString("t"))
    }

    @Test
    fun `quotes, backslashes, newlines and accents survive a round trip`() {
        // Real OSM data carries all of these. The hand-rolled escaper dropped
        // control characters and did nothing about non-ASCII.
        val nasty = listOf(
            """ALPR "Flock"""",
            """back\slash""",
            "Montr\u00e9al c\u00e1mara",
            "line\nbreak\ttab",
            "emoji \uD83D\uDCF7 camera",
            """mixed "quote" and \ and \u00e9""",
        )
        val index = indexOf(*nasty.toTypedArray())
        val (perKind, combined) = buildGeoJson(index)

        val recovered = mutableListOf<String>()
        for (kind in CameraKind.entries) {
            val feats = features(perKind.getValue(kind))
            for (i in 0 until feats.length()) {
                val props = feats.getJSONObject(i).getJSONObject("properties")
                if (props.has("t")) recovered += props.getString("t")
            }
        }
        for (value in nasty) {
            assertTrue("lost or mangled: $value (got $recovered)", recovered.contains(value))
        }
        assertEquals(nasty.size, features(combined).length())
    }

    @Test
    fun `coordinates are longitude then latitude, as GeoJSON requires`() {
        val (perKind, _) = buildGeoJson(indexOf("ALPR"))
        val geometry = features(perKind.getValue(CameraKind.ALPR))
            .getJSONObject(0).getJSONObject("geometry")
        assertEquals("Point", geometry.getString("type"))
        val coords = geometry.getJSONArray("coordinates")
        // Longitude is negative in Louisville; latitude positive. Swapping
        // them would put every camera in the Indian Ocean.
        assertTrue("longitude must come first", coords.getDouble(0) < 0)
        assertTrue("latitude must come second", coords.getDouble(1) > 0)
    }

    @Test
    fun `an empty dataset is a valid empty collection, not malformed`() {
        val (perKind, combined) = buildGeoJson(indexOf())
        for (kind in CameraKind.entries) {
            assertEquals(0, features(perKind.getValue(kind)).length())
        }
        assertEquals(0, features(combined).length())
    }

    // ---- meGeoJson -----------------------------------------------------

    @Test
    fun `meGeoJson with no fix is a valid empty collection`() {
        assertEquals(0, features(meGeoJson(null)).length())
    }

    @Test
    fun `meGeoJson writes a dot and an accuracy ring`() {
        val fix = android.location.Location("test").apply {
            latitude = 38.2527
            longitude = -85.7585
            accuracy = 25f
        }
        val feats = features(meGeoJson(fix))
        assertEquals("a dot and a ring", 2, feats.length())
        val dot = feats.getJSONObject(0)
        assertEquals("Point", dot.getJSONObject("geometry").getString("type"))
        val ring = feats.getJSONObject(1)
        assertTrue(ring.getJSONObject("properties").getBoolean("ring"))
        assertEquals("Polygon", ring.getJSONObject("geometry").getString("type"))
        // 48-gon, closed, so 49 positions.
        val outer = ring.getJSONObject("geometry").getJSONArray("coordinates").getJSONArray(0)
        assertEquals(49, outer.length())
    }

    @Test
    fun `meGeoJson omits the ring when accuracy is unknown`() {
        val fix = android.location.Location("test").apply {
            latitude = 38.2527
            longitude = -85.7585
        }
        val feats = features(meGeoJson(fix))
        assertEquals("no accuracy means no ring to draw", 1, feats.length())
    }

    @Test
    fun `the structural tripwire rejects what the parser rejects`() {
        assertTrue(looksLikeFeatureCollection(meGeoJson(null)))
        assertFalse(looksLikeFeatureCollection(""))
        assertFalse(looksLikeFeatureCollection("""{"type":"Feature"}"""))
        assertNull(null)
    }
}
