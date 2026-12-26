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
        0.2126f * 1.10f, 0.7152f * 1.10f, 0.0722f * 1.10f, 0f, 0f,
        // Green and blue: just enough to desaturate toward salmon.
        0.2126f * 0.33f, 0.7152f * 0.33f, 0.0722f * 0.33f, 0f, 0f,
        0.2126f * 0.30f, 0.7152f * 0.30f, 0.0722f * 0.30f, 0f, 0f,
        // Alpha untouched.
        0f, 0f, 0f, 1f, 0f,
    ),
)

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
                val paint = Paint().apply {
                    colorFilter = ColorFilter.colorMatrix(NightVisionMatrix)
                }
                canvas.saveLayer(Rect(Offset.Zero, size), paint)
                drawContent()
                canvas.restore()
            }
        }
    }
