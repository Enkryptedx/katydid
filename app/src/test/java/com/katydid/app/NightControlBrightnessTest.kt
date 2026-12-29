package com.katydid.app

import androidx.compose.ui.graphics.Color
import com.katydid.app.design.KatydidColors
import com.katydid.app.design.NightPalette
import com.katydid.app.design.NightVisionFilter
import com.katydid.app.design.Verdict
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * In night mode the warning must be the brightest thing on the screen.
 *
 * ## What happened
 *
 * The floating map buttons, the OpenStreetMap credit strip and the "New map
 * (test)" box were all WHITE or near-white. White is the single worst input to
 * a luminance filter: it comes out as the brightest red the screen can produce.
 * So a dark red map ended up carrying five glowing blocks, and the zoom buttons
 * were competing for attention with "something is following you".
 *
 * ## The rule being tested
 *
 * Everything that is furniture - a button, a credit, a debug box - must sit
 * below [NightPalette.FURNITURE_LUMA_CEILING] once filtered, and every warning
 * must sit above it. That is an ordering, not a palette preference: it is the
 * only thing that keeps a control from being read as an alert in the dark.
 */
class NightControlBrightnessTest {

    /** Post-filter relative luminance, which is what the eye actually gets. */
    private fun filtered(color: Color): Float {
        val f = NightVisionFilter.filter(color.red, color.green, color.blue)
        return NightVisionFilter.relativeLuminance(f[0], f[1], f[2])
    }

    private val controlColors = mapOf(
        "control fill" to NightPalette.CONTROL_FILL_NIGHT,
        "control glyph" to NightPalette.CONTROL_GLYPH_NIGHT,
        "credit fill" to NightPalette.CREDIT_FILL_NIGHT,
        "credit text" to NightPalette.CREDIT_TEXT_NIGHT,
    )

    @Test
    fun `no control is as bright as a warning`() {
        val warning = filtered(NightPalette.boostWarning(Verdict.ALERT.accent))
        for ((name, color) in controlColors) {
            val luma = filtered(color)
            assertTrue(
                "$name reaches $luma, the alert accent is $warning - a button " +
                    "must not compete with a warning",
                luma < warning,
            )
        }
    }

    @Test
    fun `every control sits under the furniture ceiling`() {
        for ((name, color) in controlColors) {
            val luma = filtered(color)
            assertTrue(
                "$name is $luma, ceiling is ${NightPalette.FURNITURE_LUMA_CEILING}",
                luma <= NightPalette.FURNITURE_LUMA_CEILING,
            )
        }
    }

    @Test
    fun `every warning sits above the ceiling`() {
        // The other half of the ordering. If a warning fell below the ceiling
        // the test above would pass while the screen was flat.
        for (verdict in Verdict.entries) {
            val luma = filtered(NightPalette.boostWarning(verdict.accent))
            assertTrue(
                "$verdict warning is only $luma",
                luma > NightPalette.FURNITURE_LUMA_CEILING,
            )
        }
    }

    @Test
    fun `white really would have failed, so this is not vacuous`() {
        // What shipped. White and the test box's blue both land far above the
        // ceiling - this is the glare Charlie reported.
        // The actual offenders: the button fills, the credit strip, and the
        // test box's white TEXT. All near-white, all far over the ceiling.
        for (shipped in listOf(Color.White, Color(0xCCFFFFFF), Color(0xFFD7E3F4))) {
            assertTrue(
                "$shipped would have passed the ceiling, so this proves nothing",
                filtered(shipped) > NightPalette.FURNITURE_LUMA_CEILING,
            )
        }
        // White is nearly twice the ceiling: this is the glare Charlie saw.
        assertTrue(filtered(Color.White) > NightPalette.FURNITURE_LUMA_CEILING * 1.8f)

        // AND ONE THING THAT WAS NOT THE PROBLEM, recorded so the next person
        // does not go looking for it. The test box's BLUE fill filters to about
        // 0.048 - already under the ceiling. What made that box glow was the
        // white text on it, not the box. Recolouring the fill is consistency,
        // not a glare fix, and saying so is cheaper than re-deriving it.
        assertTrue(
            "the blue fill was never the glare source",
            filtered(Color(0xE61F6FEB)) < NightPalette.FURNITURE_LUMA_CEILING,
        )
    }

    @Test
    fun `a control glyph is still readable on its own fill`() {
        // Dark is not the only requirement: a button nobody can find is not an
        // improvement on one that glares. 3:1 is the floor for a glyph.
        val contrast = NightPalette.effectiveContrast(
            NightPalette.CONTROL_GLYPH_NIGHT,
            NightPalette.CONTROL_FILL_NIGHT,
            night = true,
        )
        assertTrue("control glyph only reaches $contrast:1", contrast >= 3.0f)
    }

    @Test
    fun `the credit strip stays legible, because it is a licence requirement`() {
        // Dimmed, never hidden - but 3:1, not 4.5:1. The body-text floor is
        // unreachable here by construction: with the WCAG +0.05 offset, 4.5:1
        // against a near-black fill needs about 0.183 of post-filter luminance,
        // which is BRIGHTER than a boosted warning. A credit that outshone
        // "something is following you" would be the wrong trade, so the credit
        // takes the large-text floor and keeps its place in the ordering.
        val contrast = NightPalette.effectiveContrast(
            NightPalette.CREDIT_TEXT_NIGHT,
            NightPalette.CREDIT_FILL_NIGHT,
            night = true,
        )
        assertTrue("the OSM credit only reaches $contrast:1", contrast >= 3.0f)
    }

    @Test
    fun `day colours are untouched`() {
        // Every recoloured surface keeps its original value behind an
        // `if (night)`. A night palette that leaked into day would be a
        // different bug with the same cause.
        val main = source("MainActivity.kt")
        assertTrue("the buttons must keep white in day", main.contains("else Color.White"))
        assertTrue("the credit must keep its white strip", main.contains("else Color(0xCCFFFFFF)"))
        assertTrue("the credit must keep black text", main.contains("else Color.Black"))
        // The test switch is gone altogether (map style lives in Settings);
        // nothing on the map carries that blue any more.
        val newMap = source("NewMapScreen.kt")
        assertFalse(newMap.contains("fun NewMapSwitch("))
    }

    @Test
    fun `all four map buttons were recoloured, not just the obvious two`() {
        // Zoom in, zoom out, locate, filter and offline all use the same
        // SmallFloatingActionButton container. Missing one leaves a single
        // white square on a dark map, which is worse than missing all of them.
        val main = source("MainActivity.kt")
        val fills = Regex("""CONTROL_FILL_NIGHT""").findAll(main).count()
        assertTrue("only $fills controls recoloured, expected at least 4", fills >= 4)
        assertFalse(
            "a bare white container is left somewhere",
            main.contains("containerColor = Color.White,"),
        )
    }

    @Test
    fun `the locate crosshair follows the same tint as its button`() {
        // It is eight separate Canvas strokes. If they kept the day green the
        // glyph would be a bright crosshair on a dark button.
        val main = source("MainActivity.kt")
        val locate = main.substringAfter("private fun LocateMeButton(")
            .substringBefore("private fun FilterButton(")
        assertFalse(
            "the crosshair is still drawn in the day colour",
            locate.contains("Tuning.GreenBanner,"),
        )
        // One night decision (accent + disc), from which the following and
        // not-following looks are both derived.
        assertEquals(
            "the crosshair should be driven by one local",
            1,
            Regex("""val accent = if \(night\)""").findAll(locate).count(),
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
