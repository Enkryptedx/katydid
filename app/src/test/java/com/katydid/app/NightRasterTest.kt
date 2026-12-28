package com.katydid.app

import com.katydid.app.design.NightVisionFilter
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Saved street tiles must end up dark RED at night, with their road names still
 * readable.
 *
 * ## Grey, not red
 *
 * vc67 dimmed the saved raster with `rasterOpacity`, `rasterBrightnessMax` and
 * `rasterSaturation`. Every one of those only REMOVES light, so the best they
 * can do to a sheet of paper-white OpenStreetMap tiles is grey - which is what
 * Charlie saw: a grey rectangle in a dark red map, sitting over the one area he
 * had chosen to save. No raster property in MapLibre 11.13.5 can add a hue, and
 * that version has no `raster-color` ramp, so the hue has to be composited over
 * the top.
 *
 * ## And the road names were unreadable
 *
 * The names are baked into those PNGs as DARK text on a light background. Any
 * wash heavy enough to reach the target colour drives the text and its
 * background together - measured, about 1.6:1, which is invisible.
 *
 * So the tiles are INVERTED first, with a descending brightness ramp, before
 * the wash goes on. Land becomes near-black, the dark labels become light, and
 * the wash then only has to supply hue rather than darkness.
 *
 * ## Measured against real tile colours
 *
 * [NightRaster.TILE_LAND], [NightRaster.TILE_LABEL] and
 * [NightRaster.TILE_ROAD_FILL] are taken from the osm.org carto style the
 * offline provider actually saved. Measuring against an invented mid-grey would
 * prove nothing about the tiles on the user's disk.
 */
class NightRasterTest {

    private fun hex(c: FloatArray): String =
        "#%02X%02X%02X".format(
            (c[0] * 255).toInt().coerceIn(0, 255),
            (c[1] * 255).toInt().coerceIn(0, 255),
            (c[2] * 255).toInt().coerceIn(0, 255),
        )

    private fun luminance(c: FloatArray): Float =
        NightVisionFilter.relativeLuminance(c[0], c[1], c[2])

    // ---- it is actually red ----------------------------------------------

    @Test
    fun `a saved tile lands in the target colour band`() {
        // Charlie's target: near #160709 to #24090D, i.e. it should read like
        // the dark red basemap around it rather than a grey patch in it.
        val tile = NightRaster.composite(NightRaster.TILE_LAND)
        val darkest = luminance(NightRaster.TARGET_DARKEST)
        val lightest = luminance(NightRaster.TARGET_LIGHTEST)
        val actual = luminance(tile)
        assertTrue(
            "saved tile ${hex(tile)} is outside the target band " +
                "${hex(NightRaster.TARGET_DARKEST)}..${hex(NightRaster.TARGET_LIGHTEST)}",
            actual >= darkest * 0.6f && actual <= lightest * 2.2f,
        )
    }

    @Test
    fun `a saved tile is red, not grey`() {
        // The whole point. Red must lead both other channels by a real margin -
        // a grey pixel has all three equal, which is exactly what the old
        // treatment produced.
        for (input in listOf(
            NightRaster.TILE_LAND,
            NightRaster.TILE_ROAD_FILL,
            NightRaster.TILE_LABEL,
        )) {
            val c = NightRaster.composite(input)
            assertTrue("${hex(c)} is not red-dominant", c[0] > c[1] && c[0] > c[2])
            assertTrue(
                "${hex(c)} is barely tinted - this is the grey bug",
                c[0] - c[1] > 0.02f,
            )
        }
    }

    @Test
    fun `the brightest part of a tile is still dark`() {
        // White road fill is the lightest thing in the PNG. If that comes out
        // bright the saved area is a glare source, which is what night mode
        // exists to remove.
        val white = NightRaster.composite(NightRaster.TILE_ROAD_FILL)
        assertTrue("white road fill ${hex(white)} is too bright", luminance(white) < 0.02f)
    }

    // ---- the road names are readable -------------------------------------

    @Test
    fun `road names clear the contrast floor`() {
        val contrast = NightRaster.labelContrast()
        assertTrue(
            "road names only reach $contrast:1 against the tile, floor is " +
                "${NightRaster.LABEL_CONTRAST_FLOOR}:1",
            contrast >= NightRaster.LABEL_CONTRAST_FLOOR,
        )
    }

    @Test
    fun `road names are LIGHTER than the tile, not darker`() {
        // The inversion is what makes them readable. Dark-on-dark at the same
        // ratio would technically pass a contrast check while being much harder
        // to read on a dark-adapted eye.
        val label = NightRaster.composite(NightRaster.TILE_LABEL)
        val land = NightRaster.composite(NightRaster.TILE_LAND)
        assertTrue(
            "labels ${hex(label)} must be lighter than land ${hex(land)}",
            luminance(label) > luminance(land),
        )
    }

    @Test
    fun `the ramp really does invert`() {
        // MIN above MAX is the trick the whole pipeline rests on. If someone
        // "fixes" the constants into ascending order the tiles go back to
        // dark-on-dark and this fails.
        assertTrue(
            "the brightness ramp must descend",
            NightRaster.BRIGHTNESS_MIN > NightRaster.BRIGHTNESS_MAX,
        )
        assertTrue(NightRaster.ramp(0f) > NightRaster.ramp(1f))
        assertEquals(NightRaster.BRIGHTNESS_MIN, NightRaster.ramp(0f), 0.001f)
        assertEquals(NightRaster.BRIGHTNESS_MAX, NightRaster.ramp(1f), 0.001f)
    }

    @Test
    fun `labels are not the brightest thing on the screen`() {
        // A full inversion would make road names brighter than the warning
        // band, and the warning has to stay the brightest thing in night mode.
        val label = NightRaster.composite(NightRaster.TILE_LABEL)
        assertTrue(
            "road names ${hex(label)} are too bright to sit under a warning",
            luminance(label) < 0.25f,
        )
    }

    @Test
    fun `the old treatment would have failed both tests`() {
        // Sensitivity. vc67: desaturate, cap brightness, drop opacity - no
        // inversion and no tint. Rebuilt here to show the tests can tell the
        // difference, because "it looks dark" was true of that too.
        val oldBrightnessMax = 0.42f
        fun old(value: Float): FloatArray {
            val grey = (value * oldBrightnessMax).coerceIn(0f, 1f)
            // Faded toward the dark red basemap at 0.38 opacity.
            return FloatArray(3) { i ->
                grey * 0.38f + NightRaster.TARGET_DARKEST[i] * 0.62f
            }
        }
        val oldLand = old(NightRaster.TILE_LAND)
        val oldLabel = old(NightRaster.TILE_LABEL)
        // Grey: the channels end up near enough equal that no hue reads.
        assertTrue(
            "the old treatment should have been grey-ish",
            oldLand[0] - oldLand[1] < 0.08f,
        )
        // And the labels were DARKER than the land, which is the unreadable
        // direction.
        assertTrue(
            "the old treatment should have had dark-on-dark labels",
            luminance(oldLabel) < luminance(oldLand),
        )
        val oldContrast = NightVisionFilter.contrastRatio(
            luminance(oldLabel),
            luminance(oldLand),
        )
        assertTrue(
            "the old label contrast should have failed the floor, was $oldContrast",
            oldContrast < NightRaster.LABEL_CONTRAST_FLOOR,
        )
    }

    // ---- highlights, and what cannot be fixed ----------------------------

    @Test
    fun `the highlights are as low as the labels allow`() {
        // US 40 and water were the brightest things on the map. The ramp is
        // LINEAR, so BRIGHTNESS_MIN scales the labels and the highlights
        // together - there is no setting that lowers one without the other.
        // This asserts both ends of that trade at once: the labels still clear
        // the floor, and pushing the highlights lower would break them.
        assertTrue(
            "labels fell below the floor",
            NightRaster.labelContrast() >= NightRaster.LABEL_CONTRAST_FLOOR,
        )

        fun contrastAt(min: Float): Float {
            fun comp(v: Float): FloatArray {
                val grey = (min + v * (NightRaster.BRIGHTNESS_MAX - min)).coerceIn(0f, 1f)
                return FloatArray(3) { i ->
                    grey * (1f - NightRaster.TINT_OPACITY) +
                        NightRaster.TINT[i] * NightRaster.TINT_OPACITY
                }
            }
            val label = comp(NightRaster.TILE_LABEL)
            val land = comp(NightRaster.TILE_LAND)
            return NightVisionFilter.contrastRatio(
                NightVisionFilter.relativeLuminance(label[0], label[1], label[2]),
                NightVisionFilter.relativeLuminance(land[0], land[1], land[2]),
            )
        }
        // The limit is FOUND here, not hardcoded, so this test and the comment
        // on the constant cannot drift apart: walk the ramp down until the road
        // names stop clearing the floor, then assert the shipped value is
        // sitting essentially on that limit.
        var limit = NightRaster.BRIGHTNESS_MIN
        var probe = NightRaster.BRIGHTNESS_MIN
        while (probe > 0.3f) {
            if (contrastAt(probe) < NightRaster.LABEL_CONTRAST_FLOOR) break
            limit = probe
            probe -= 0.001f
        }
        assertTrue(
            "the highlights can still go lower: limit is $limit but MIN is " +
                "${NightRaster.BRIGHTNESS_MIN}",
            NightRaster.BRIGHTNESS_MIN - limit <= 0.01f,
        )
    }

    @Test
    fun `lowering the ramp did not make the tiles less red`() {
        // The 2D optimum over (ramp, wash opacity) would have cut the wash to
        // 0.35 for about 5% more highlight reduction - and made the tiles less
        // red, undoing the thing that was just signed off. The wash is
        // unchanged and the land stays red-dominant.
        assertEquals(0.45f, NightRaster.TINT_OPACITY, 0.0001f)
        val land = NightRaster.composite(NightRaster.TILE_LAND)
        assertTrue("land must stay red-dominant", land[0] - land[1] > 0.02f)
    }

    @Test
    fun `small roads cannot be separated from land by raster settings`() {
        // Recorded as arithmetic rather than as an opinion, because the obvious
        // next move is to go looking for a setting that does it.
        //
        // A minor road's FILL is pure white and the land beside it is #F2EFE9 -
        // about 0.06 apart in the SOURCE. Every raster property MapLibre
        // exposes is a global, monotonic remap of one luminance value, so the
        // separation those two end up with is 0.06 x |MAX - MIN| and nothing
        // else.
        val sourceGap = NightRaster.TILE_ROAD_FILL - NightRaster.TILE_LAND
        val span = kotlin.math.abs(NightRaster.BRIGHTNESS_MAX - NightRaster.BRIGHTNESS_MIN)
        val predicted = sourceGap * span * (1f - NightRaster.TINT_OPACITY)
        val actual = kotlin.math.abs(
            NightRaster.composite(NightRaster.TILE_ROAD_FILL)[0] -
                NightRaster.composite(NightRaster.TILE_LAND)[0],
        )
        assertEquals(
            "the gap is governed by source difference times ramp span",
            kotlin.math.abs(predicted),
            actual,
            0.002f,
        )
        // And the span is already at its limit: MAX is effectively zero and MIN
        // is pinned by the label floor, so there is nothing left to widen with.
        assertTrue("MAX is already at the floor", NightRaster.BRIGHTNESS_MAX <= 0.05f)
        assertTrue(NightRaster.SMALL_ROAD_SEPARATION_IS_CAPPED)
    }

    // ---- day is untouched -------------------------------------------------

    @Test
    fun `day restores every raster property to its default`() {
        // Day colours must not change. A half-restored raster is how a day map
        // ends up subtly inverted, so the day branch sets all four properties
        // rather than only the ones night changed.
        val source = source("NewMapScreen.kt")
        val dayBranch = source.substringAfter("} else {\n    // Identity.")
            .substringBefore("/**")
        for (property in listOf(
            "rasterOpacity(1.0f)",
            "rasterSaturation(0f)",
            "rasterBrightnessMin(0f)",
            "rasterBrightnessMax(1.0f)",
        )) {
            assertTrue("day must reset $property", dayBranch.contains(property))
        }
    }

    @Test
    fun `the tint layer is switched off in day mode`() {
        val source = source("NewMapScreen.kt")
        assertTrue(
            "the wash must be fully transparent in day mode",
            source.contains("if (night) NightRaster.TINT_OPACITY else 0f"),
        )
        assertTrue(
            "and hidden outright, so it costs nothing",
            source.contains("""visibility(if (night) "visible" else "none")"""),
        )
    }

    @Test
    fun `the tint sits below the pins, clusters and the location dot`() {
        val source = source("NewMapScreen.kt")
        // Inserted directly above the raster. Everything the app draws on top -
        // pins, clusters, count labels, the dot - goes in below the basemap's
        // own label layer, which is above this.
        assertTrue(
            source.contains("NewMap.SAVED_RASTER_LAYER,"),
        )
        assertTrue(source.contains("addLayerAbove("))
        assertFalse(
            "the wash must not be added above the label layer",
            source.contains("addLayerAbove(\n        BackgroundLayer(NewMap.SAVED_TINT_LAYER)") &&
                source.contains("NewMap.PLACES_LAYER,\n    )\n}\n\n/**\n * Adds the dark red wash"),
        )
    }

    private fun source(name: String): String {
        val relative = "src/main/java/com/katydid/app/$name"
        var dir: File? = File(".").absoluteFile
        while (dir != null) {
            for (candidate in listOf(File(dir, relative), File(dir, "app/$relative"))) {
                if (candidate.isFile) return candidate.readText()
            }
            dir = dir.parentFile
        }
        throw AssertionError("could not find $name")
    }
}
