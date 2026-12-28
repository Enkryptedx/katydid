package com.katydid.app.design

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * Night mode, as something the whole app can see.
 *
 * ## Why a CompositionLocal and not a parameter
 *
 * Night mode started as a `stealth` boolean threaded into one screen, which is
 * why only that one screen went red: Map and Following never received it, and
 * nothing anywhere said they should. Threading it into every screen would mean
 * adding two parameters to every screen, every panel and every card that wants
 * to react, and the first one somebody forgets is a bright white surface on a
 * screen whose whole purpose is not to have one.
 *
 * So it is ambient. [KatydidNightMode] is read wherever it matters - the bottom
 * nav's toggle, the status chips, the map style - and the actual colour
 * collapse is applied ONCE at the root of the app, where it covers every
 * screen that exists now and every screen added later, including ones whose
 * author never heard of night mode.
 *
 * ## What this is not
 *
 * It is not the filter. The filter is [Modifier.nightVision] and it is applied
 * at the root exactly once; applying it a second time inside a screen would
 * filter an already-filtered layer and produce a dimmer, muddier red than the
 * rest of the app.
 */
data class KatydidNightMode(
    /** True when the whole UI is collapsed to low-glare red. */
    val enabled: Boolean = false,
    /** Flips it, and persists the new value. */
    val toggle: () -> Unit = {},
)

/**
 * Ambient night-mode state.
 *
 * `static` because flipping it changes the entire screen anyway - there is no
 * point in Compose tracking fine-grained readers of a value whose change
 * recomposes everything that reads it.
 */
val LocalNightMode = staticCompositionLocalOf { KatydidNightMode() }

/**
 * How warnings stay readable once the screen is monochrome red.
 *
 * ## The problem this solves
 *
 * The night filter maps every pixel to its own luminance. Katydid's warnings
 * are coloured TEXT and icons on a near-black card - red `#FF5A5A` on
 * `#080D0B` - and luminance is exactly where a saturated red is weakest. Run
 * the shipped colours through the filter and the alert band's text falls from
 * about 6.6:1 against its background to about 2.3:1, which is below the WCAG
 * floor for large text, never mind body text.
 *
 * It is a quiet failure, too: the screen looks correctly red, and the thing
 * that got harder to read is the one thing on it that matters. "Everything
 * goes red" and "you can still read the warning" are two requirements, and
 * satisfying the first is what breaks the second.
 *
 * ## The fix
 *
 * In night mode a warning's foreground is lifted to near-full luminance before
 * the filter sees it. Since the filter preserves luminance ORDER, a warning
 * that enters as the brightest thing on screen leaves as the brightest thing
 * on screen - which is what a warning should be in the dark.
 *
 * Hue is not preserved, and does not need to be: night mode's whole premise is
 * that hue stops carrying meaning and brightness carries it instead. The
 * [NightVisionFilterTest] sweep checks the resulting contrast as a number for
 * every verdict colour, rather than trusting this paragraph.
 */
object NightPalette {

    /**
     * Target luminance for a boosted warning foreground.
     *
     * Not 1.0: a pure white input leaves the red channel clamped and the green
     * and blue channels at their gains, which is the palest, least red thing
     * the filter can emit. 0.92 keeps it just under that - unmistakably the
     * brightest element, still red.
     */
    const val WARNING_TARGET_LUMA = 0.92f

    /**
     * How far a non-warning surface is dimmed in night mode.
     *
     * Applied to decorative fills, not to text. The filter already drops total
     * light a long way; this widens the gap between "background furniture" and
     * "the warning", which is the distinction worth keeping when everything is
     * one hue.
     */
    const val FURNITURE_DIM = 0.72f

    /**
     * Lift [color] to [WARNING_TARGET_LUMA] without changing its balance more
     * than it has to.
     *
     * A straight multiply, so a colour already at or above the target is left
     * alone rather than being pulled DOWN - a warning is never made dimmer by
     * asking for it to be brighter.
     */
    fun boostWarning(color: Color): Color {
        val luma = NightVisionFilter.luma(color.red, color.green, color.blue)
        if (luma <= 0f) return color
        val factor = WARNING_TARGET_LUMA / luma
        if (factor <= 1f) return color
        return Color(
            red = (color.red * factor).coerceIn(0f, 1f),
            green = (color.green * factor).coerceIn(0f, 1f),
            blue = (color.blue * factor).coerceIn(0f, 1f),
            alpha = color.alpha,
        )
    }

    /** [boostWarning] when [night], otherwise the colour untouched. */
    fun warning(color: Color, night: Boolean): Color =
        if (night) boostWarning(color) else color

    /** Multiply a decorative fill down. Alpha is left alone. */
    fun dim(color: Color, night: Boolean, factor: Float = FURNITURE_DIM): Color =
        if (!night) {
            color
        } else {
            Color(
                red = color.red * factor,
                green = color.green * factor,
                blue = color.blue * factor,
                alpha = color.alpha,
            )
        }

    /**
     * Flatten a translucent [foreground] onto an opaque [background].
     *
     * Katydid's verdict bands are the accent colour at alpha 0.13, so measuring
     * text against the band's own colour value measures a colour nobody sees.
     * The eye sees the composite against the screen background, and that is
     * what has to clear the contrast floor.
     */
    fun composite(foreground: Color, background: Color): Color {
        val a = foreground.alpha
        return Color(
            red = foreground.red * a + background.red * (1f - a),
            green = foreground.green * a + background.green * (1f - a),
            blue = foreground.blue * a + background.blue * (1f - a),
            alpha = 1f,
        )
    }

    /**
     * Fill for a floating map control at night.
     *
     * The map buttons, the credit strip and the test box are WHITE, and white
     * is the single worst input to a luminance filter: it comes out as the
     * brightest red the screen can make, so a dark map ended up with five
     * glowing blocks on it. The warning band has to be the brightest thing in
     * night mode, and it was competing with the zoom buttons.
     *
     * Dark enough to sit back on the map, not black: a control the user cannot
     * find is not an improvement on one that glares.
     */
    val CONTROL_FILL_NIGHT = Color(0xFF140607)

    /** Glyph, text and outline on [CONTROL_FILL_NIGHT]. Readable, not bright. */
    val CONTROL_GLYPH_NIGHT = Color(0xFFDE9298)

    /** The OpenStreetMap credit strip's background at night. */
    val CREDIT_FILL_NIGHT = Color(0xE6140607)

    /**
     * The credit text itself.
     *
     * Lighter than [CONTROL_GLYPH_NIGHT] because the credit is a licence
     * requirement and must stay legible, and it is small type.
     */
    val CREDIT_TEXT_NIGHT = Color(0xFFE89CA2)

    /**
     * Ceiling for anything that is not a warning, as post-filter relative
     * luminance.
     *
     * Asserted by the test suite against every control colour above. The
     * warning foregrounds are lifted to [WARNING_TARGET_LUMA] before the
     * filter, which lands a boosted alert accent at about 0.168, so this keeps
     * the gap between "a button" and "something is following you" from closing.
     *
     * 0.15 is not a free choice. WCAG's +0.05 offset means a glyph on a
     * near-black fill needs about 0.105 of post-filter luminance to reach 3:1
     * at all, so anything lower than that makes a readable control impossible -
     * the first attempt at this used 0.085 and could not be satisfied. The
     * window between "readable" and "quieter than a warning" is genuinely
     * narrow, and these colours sit inside it.
     */
    const val FURNITURE_LUMA_CEILING = 0.15f

    /**
     * Contrast ratio of [foreground] against [background] AS THE USER WILL SEE
     * IT - after the night filter when [night], before it otherwise.
     *
     * The filter is applied to the composite, so both colours go through it,
     * which is why this takes a pair rather than filtering one of them.
     */
    fun effectiveContrast(foreground: Color, background: Color, night: Boolean): Float {
        fun luminanceOf(color: Color): Float = if (night) {
            val filtered = NightVisionFilter.filter(color.red, color.green, color.blue)
            NightVisionFilter.relativeLuminance(filtered[0], filtered[1], filtered[2])
        } else {
            NightVisionFilter.relativeLuminance(color.red, color.green, color.blue)
        }
        return NightVisionFilter.contrastRatio(luminanceOf(foreground), luminanceOf(background))
    }
}
