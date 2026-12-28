package com.katydid.app

import androidx.compose.ui.graphics.Color
import com.katydid.app.design.NightPalette
import com.katydid.app.design.NightVisionFilter
import com.katydid.app.design.Verdict
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The OLD map must stop glowing at night.
 *
 * ## Why this one matters most
 *
 * osmdroid is still the DEFAULT map - the MapLibre map sits behind a test
 * switch that is off on every launch - and the map is the largest area on the
 * screen. It was therefore the single biggest light source in the app, and
 * vc69 left it bright.
 *
 * ## What was wrong, and why "dark" was not enough
 *
 * vc68 multiplied every channel by 0.42. A multiply can only darken
 * proportionally: paper-white land (0.95) came out at 0.40, still mid-bright.
 * The night filter then collapsed that to its luminance and emitted it as RED,
 * so the whole map became a mid-bright red sheet - the exact glare night mode
 * exists to remove, and bright enough to drown the warning band.
 *
 * ## Two filters in series
 *
 * osmdroid draws into the ordinary view canvas, so it is INSIDE
 * `nightVisionOverlay`. A tile pixel goes through the tiles-overlay matrix and
 * then the app's night filter. Measuring after the first alone is exactly how a
 * "dark" tile value turned into a bright red screen, so every measurement here
 * is after BOTH, via [OldMapTiles.composite].
 *
 * ## Road visibility is NOT a WCAG ratio
 *
 * At these luminances WCAG's `+0.05` offset dominates: a road casing and the
 * land around it can be three times apart in linear light and still compute to
 * 1.2:1. That reads as "invisible" when it plainly is not. Road separation is
 * measured in CIE L*, which is built for perceptual difference and behaves
 * correctly in near-black.
 */
class OldMapTilesTest {

    private fun hex(c: FloatArray): String =
        "#%02X%02X%02X".format(
            (c[0] * 255).toInt().coerceIn(0, 255),
            (c[1] * 255).toInt().coerceIn(0, 255),
            (c[2] * 255).toInt().coerceIn(0, 255),
        )

    private fun luminance(c: FloatArray): Float =
        NightVisionFilter.relativeLuminance(c[0], c[1], c[2])

    /** A boosted alert accent, as the warning band actually renders it. */
    private val warningLuminance: Float = run {
        val boosted = NightPalette.boostWarning(Verdict.ALERT.accent)
        val f = NightVisionFilter.filter(boosted.red, boosted.green, boosted.blue)
        NightVisionFilter.relativeLuminance(f[0], f[1], f[2])
    }

    // ---- the targets Charlie set -----------------------------------------

    @Test
    fun `land lands in the target colour band, after both filters`() {
        val land = OldMapTiles.composite(OldMapTiles.LAND)
        val darkest = luminance(OldMapTiles.TARGET_DARKEST)
        val lightest = luminance(OldMapTiles.TARGET_LIGHTEST)
        assertTrue(
            "land is ${hex(land)}, outside ${hex(OldMapTiles.TARGET_DARKEST)}.." +
                hex(OldMapTiles.TARGET_LIGHTEST),
            luminance(land) in (darkest * 0.55f)..(lightest * 1.6f),
        )
    }

    @Test
    fun `road names clear three to one against land`() {
        val contrast = OldMapTiles.labelContrast()
        assertTrue(
            "road names only reach $contrast:1, floor is " +
                "${OldMapTiles.LABEL_CONTRAST_FLOOR}:1",
            contrast >= OldMapTiles.LABEL_CONTRAST_FLOOR,
        )
    }

    @Test
    fun `road names are LIGHTER than the land, not darker`() {
        // The inversion is the point. Dark-on-dark at the same ratio would pass
        // a contrast check while being much harder to read on a dark-adapted
        // eye - which is what the multiply produced.
        val label = luminance(OldMapTiles.composite(OldMapTiles.LABEL))
        val land = luminance(OldMapTiles.composite(OldMapTiles.LAND))
        assertTrue("labels must be lighter than land", label > land)
    }

    @Test
    fun `roads are visible against the land`() {
        val gap = OldMapTiles.roadLightnessGap()
        assertTrue(
            "road casings are only ${gap} L* from land, need " +
                "${OldMapTiles.ROAD_LIGHTNESS_GAP}",
            gap >= OldMapTiles.ROAD_LIGHTNESS_GAP,
        )
    }

    @Test
    fun `the warning is clearly brighter than the map`() {
        // The whole screen is this map, so anything on it competes with the
        // warning band directly. Every tile feature has to stay under it.
        for ((name, value) in listOf(
            "land" to OldMapTiles.LAND,
            "label" to OldMapTiles.LABEL,
            "road casing" to OldMapTiles.ROAD_CASING,
        )) {
            val luma = luminance(OldMapTiles.composite(value))
            assertTrue(
                "$name reaches $luma against a warning at $warningLuminance",
                luma < warningLuminance * 0.95f,
            )
        }
    }

    // ---- the old treatment really did fail -------------------------------

    @Test
    fun `the vc68 multiply would have failed these tests`() {
        // Sensitivity. "It looks darker" was true of the multiply too, which is
        // why it shipped twice. Rebuilt here so the tests can tell them apart.
        fun oldPipeline(value: Float): FloatArray {
            val darkened = (value * 0.42f).coerceIn(0f, 1f)
            return NightVisionFilter.filter(darkened, darkened, darkened)
        }
        val oldLand = oldPipeline(OldMapTiles.LAND)
        val oldLabel = oldPipeline(OldMapTiles.LABEL)

        // Far too bright: land alone came out brighter than the warning band.
        assertTrue(
            "the multiply should have left land glowing, was ${hex(oldLand)}",
            luminance(oldLand) > luminance(OldMapTiles.TARGET_LIGHTEST) * 3f,
        )
        // And the labels were DARKER than the land - the unreadable direction.
        assertTrue(
            "the multiply should have had dark-on-light labels",
            luminance(oldLabel) < luminance(oldLand),
        )
        // AND THE MEASUREMENT CORRECTED THE STORY. The first version of this
        // test asserted the multiply's land was brighter than the warning
        // band. It was not: land came out around 0.046 against a warning at
        // about 0.168, so pixel for pixel the warning did win.
        //
        // What made it glare is AREA. The map is the whole screen, and 0.046 is
        // roughly ten times the top of the target band - a dim red wash over
        // everything still dominates a small bright badge, and a dark-adapted
        // eye adapts to the average, not the peak. So the thing to assert is
        // the ratio to the BAND, not a duel with the warning. Measured, the
        // multiply left land about EIGHT times the top of the band; the
        // threshold is 6 so the test states a floor rather than pinning the
        // exact figure.
        assertTrue(
            "the multiply should have been far above the target band",
            luminance(oldLand) > luminance(OldMapTiles.TARGET_LIGHTEST) * 6f,
        )
        // The new treatment brings that same pixel back inside the band, which
        // is the actual fix.
        assertTrue(
            "the inversion must land inside the band",
            luminance(OldMapTiles.composite(OldMapTiles.LAND)) <
                luminance(OldMapTiles.TARGET_LIGHTEST) * 1.6f,
        )
    }

    @Test
    fun `the new treatment actually inverts`() {
        assertTrue("the slope must invert", OldMapTiles.SCALE < 0f)
        assertTrue(OldMapTiles.remap(0f) > OldMapTiles.remap(1f))
        // White goes dark, black goes light - the defining property.
        assertTrue("white must end up dark", OldMapTiles.remap(1f) < 0.2f)
        assertTrue("black must end up light", OldMapTiles.remap(0f) > 0.6f)
    }

    @Test
    fun `the offset is converted to the units Android actually adds`() {
        // Android's ColorMatrix multiplies 0..255 values and adds the fifth
        // column as-is. Leaving the offset in 0..1 units gives a filter that
        // looks plausible and is off by a factor of 255 - it would simply
        // invert to black.
        assertTrue(OldMapTiles.offset255() > 1f)
        assertTrue(
            "offset255 must be the 0..1 offset scaled",
            kotlin.math.abs(OldMapTiles.offset255() - OldMapTiles.OFFSET * 255f) < 0.001f,
        )
    }

    @Test
    fun `day is untouched`() {
        // The filter is removed entirely in day mode rather than being set to
        // an identity matrix, so there is nothing to drift.
        val main = OldMapTilesSource.main()
        assertTrue(
            "the day path must clear the filter",
            main.contains("if (night) NightTiles.DARKEN else null"),
        )
    }

    @Test
    fun `both maps are measured against the same tile colours`() {
        // They ARE the same tiles: the old map renders them and the new map
        // reads them back as a raster source. If these ever diverged, one of
        // the two measurements would be describing a map nobody has.
        assertTrue(OldMapTiles.LAND == NightRaster.TILE_LAND)
        assertTrue(OldMapTiles.LABEL == NightRaster.TILE_LABEL)
    }
}

/** Reads MainActivity.kt from wherever the test runner starts. */
private object OldMapTilesSource {
    fun main(): String {
        val relative = "src/main/java/com/katydid/app/MainActivity.kt"
        var dir: java.io.File? = java.io.File(".").absoluteFile
        while (dir != null) {
            for (candidate in listOf(
                java.io.File(dir, relative),
                java.io.File(dir, "app/$relative"),
            )) {
                if (candidate.isFile) return candidate.readText()
            }
            dir = dir.parentFile
        }
        throw AssertionError("could not find MainActivity.kt")
    }
}
