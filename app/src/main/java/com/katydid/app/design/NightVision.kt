package com.katydid.app.design

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas

/**
 * Stealth: the whole screen collapsed to low-glare monochrome red.
 *
 * ## Why this is a filter and not a second palette
 *
 * The brief is that *everything* collapses to shades of red — including the
 * category colours, deliberately, because on a night-vision screen a blue
 * camera dot and an orange plate-reader dot are supposed to stop being
 * different hues and become different **brightnesses**.
 *
 * A second set of colour tokens could not promise that. Every hard-coded
 * colour anywhere in the tree — a Canvas stroke, a chip border, the katydid
 * art, a bitmap — would have to be found and duplicated, and the first one
 * missed would glow in full colour on a screen whose entire purpose is not to.
 * Drawing the subtree into a layer and filtering it is the only version of
 * this that *cannot* leak.
 *
 * ## What the matrix does
 *
 * Each pixel's Rec.709 relative luminance is computed and emitted as red, with
 * small green and blue terms so the result is a legible salmon rather than a
 * harsh saturated primary. Luminance is the right input precisely because it
 * is what survives: a bright amber chip and a mid blue dot land at different
 * red brightnesses, in the same order a dark-adapted eye would rank them.
 *
 * Red is the convention for a reason — the human rod cell is least sensitive
 * at the red end, so a red-only screen preserves dark adaptation.
 *
 * ## Consequences worth knowing
 *
 * The katydid mark is filtered too. Everywhere else the rule is that the art
 * never recolours and only its halo carries state — here the art goes red with
 * the rest of the screen, because an unfiltered logo would be the one bright
 * non-red object left, which is exactly what stealth exists to avoid.
 */
private val NightVisionMatrix: ColorMatrix = ColorMatrix(
    floatArrayOf(
        // Red channel: luminance, lifted slightly so text stays legible.
        NightVisionFilter.LUMA_R * NightVisionFilter.RED_GAIN,
        NightVisionFilter.LUMA_G * NightVisionFilter.RED_GAIN,
        NightVisionFilter.LUMA_B * NightVisionFilter.RED_GAIN,
        0f,
        0f,
        // Green and blue: just enough to desaturate toward salmon.
        NightVisionFilter.LUMA_R * NightVisionFilter.GREEN_GAIN,
        NightVisionFilter.LUMA_G * NightVisionFilter.GREEN_GAIN,
        NightVisionFilter.LUMA_B * NightVisionFilter.GREEN_GAIN,
        0f,
        0f,
        NightVisionFilter.LUMA_R * NightVisionFilter.BLUE_GAIN,
        NightVisionFilter.LUMA_G * NightVisionFilter.BLUE_GAIN,
        NightVisionFilter.LUMA_B * NightVisionFilter.BLUE_GAIN,
        0f,
        0f,
        // Alpha untouched.
        0f, 0f, 0f, 1f, 0f,
    ),
)

/**
 * The same filter as plain arithmetic, so what it does to legibility can be
 * MEASURED rather than looked at.
 *
 * The matrix above is the thing that actually runs, and it is built from these
 * constants, so the two cannot drift apart. This object exists because the
 * interesting question about a whole-screen colour filter is not "is it red"
 * but "can you still read the warning", and that is a contrast ratio - a
 * number, computable on a JVM with no device attached.
 *
 * Everything here works in non-linear sRGB channel values in 0..1, which is
 * what a `ColorMatrix` operates on, and converts to linear light only for the
 * WCAG relative-luminance calculation in [relativeLuminance].
 */
object NightVisionFilter {

    /** Rec.709 luminance weights - what the matrix collapses colour down to. */
    const val LUMA_R = 0.2126f
    const val LUMA_G = 0.7152f
    const val LUMA_B = 0.0722f

    /** Channel gains applied to that luminance. Red carries it; G and B desaturate. */
    const val RED_GAIN = 1.10f
    const val GREEN_GAIN = 0.33f
    const val BLUE_GAIN = 0.30f

    /** Rec.709 luminance of a non-linear sRGB triple - the matrix's input. */
    fun luma(r: Float, g: Float, b: Float): Float = LUMA_R * r + LUMA_G * g + LUMA_B * b

    /** The filtered triple, clamped to the displayable range as the GPU clamps it. */
    fun filter(r: Float, g: Float, b: Float): FloatArray {
        val y = luma(r, g, b)
        return floatArrayOf(
            (y * RED_GAIN).coerceIn(0f, 1f),
            (y * GREEN_GAIN).coerceIn(0f, 1f),
            (y * BLUE_GAIN).coerceIn(0f, 1f),
        )
    }

    /** WCAG relative luminance: linearise each channel, then weight. */
    fun relativeLuminance(r: Float, g: Float, b: Float): Float {
        fun lin(c: Float): Float =
            if (c <= 0.04045f) c / 12.92f else Math.pow(((c + 0.055f) / 1.055f).toDouble(), 2.4)
                .toFloat()
        return LUMA_R * lin(r) + LUMA_G * lin(g) + LUMA_B * lin(b)
    }

    /** WCAG contrast ratio between two relative luminances, brighter first. */
    fun contrastRatio(a: Float, b: Float): Float {
        val hi = maxOf(a, b)
        val lo = minOf(a, b)
        return (hi + 0.05f) / (lo + 0.05f)
    }
}

/**
 * Draws this subtree through the night-vision filter when [enabled].
 *
 * Returns the receiver unchanged when disabled, so the ordinary path costs
 * nothing: no extra layer is allocated and no filter is applied.
 *
 * The content is rendered into an offscreen layer first — that is what makes
 * the filter apply to the composite rather than to each draw call separately,
 * so overlapping translucent elements collapse the same way the eye would see
 * them.
 */
fun Modifier.nightVision(enabled: Boolean): Modifier =
    if (!enabled) {
        this
    } else {
        this.drawWithContent {
            drawIntoCanvas { canvas ->
                // One Paint for the process, not one per frame: a Paint owns a
                // native peer, and at night this ran on every draw of the whole
                // app - dozens of times a second while the scan is busy.
                canvas.saveLayer(Rect(Offset.Zero, size), NightVisionPaint)
                drawContent()
                canvas.restore()
            }
        }
    }

/** The filter paint, built once. Immutable after construction; main thread only. */
private val NightVisionPaint: Paint by lazy {
    Paint().apply { colorFilter = ColorFilter.colorMatrix(NightVisionMatrix) }
}
