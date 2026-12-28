package com.katydid.app

import com.katydid.app.design.NightVisionFilter

/**
 * How the saved street tiles are made dark RED at night, and still readable.
 *
 * ## Why opacity, brightness and saturation were not enough
 *
 * vc67 dimmed the saved raster with `rasterOpacity`, `rasterBrightnessMax` and
 * `rasterSaturation`. All three only ever remove: they can take a sheet of
 * paper-white OpenStreetMap tiles down to GREY, which is what Charlie saw - a
 * grey rectangle sitting in a dark red map, over the one area he had chosen to
 * save. None of those properties can add a hue, and
 * [org.maplibre.android.style.layers.PropertyFactory] in MapLibre 11.13.5 has
 * no `raster-color` ramp to map luminance onto a colour with, so the hue has to
 * come from a layer drawn over the top.
 *
 * ## The order matters, and it is not the obvious one
 *
 * A dark red wash over the tiles as they are would make them red and
 * unreadable: the road names baked into those PNGs are DARK text on a light
 * background, so darkening the whole thing drives the text and its background
 * toward each other. Measured, a wash heavy enough to reach the target colour
 * left the labels at about 1.6:1 - below the 3:1 floor and, in practice,
 * invisible.
 *
 * So the tiles are INVERTED first. [BRIGHTNESS_MIN] is deliberately greater
 * than [BRIGHTNESS_MAX], which MapLibre's raster shader evaluates as
 * `out = min + in * (max - min)` - a descending ramp. White land becomes
 * near-black, dark road labels become light. The tile is then already dark,
 * so the wash only has to supply hue rather than darkness, and the labels come
 * out LIGHTER than what surrounds them instead of being crushed into it.
 *
 * Inverting also fixes the thing Charlie did not report: on the old treatment
 * the labels were dark-on-dark, which is why road names were unreadable even
 * before the tiles went red.
 *
 * ## Everything here is in non-linear sRGB 0..1
 *
 * That is what the raster shader and a layer composite both work in. Only
 * [NightVisionFilter.relativeLuminance] converts to linear light, and only to
 * compute a WCAG ratio.
 */
object NightRaster {

    /** Fully desaturated, so the tiles carry no hue of their own into the wash. */
    const val SATURATION = -1f

    /**
     * The ramp endpoints. MIN > MAX on purpose - see the class note. White goes
     * to [BRIGHTNESS_MAX] and black to [BRIGHTNESS_MIN].
     *
     * 0.85 rather than 1.0 because a pure inversion makes the road labels the
     * brightest thing on the whole screen, which is the glare night mode exists
     * to remove, and the warning band has to stay brightest.
     */
    const val BRIGHTNESS_MIN = 0.85f
    const val BRIGHTNESS_MAX = 0.02f

    /** The tiles are no longer faded - they are dark on their own terms now. */
    const val OPACITY = 1.0f

    /** The wash drawn over the tiles, as sRGB 0..1. `#2A0A0E`. */
    val TINT = floatArrayOf(0x2A / 255f, 0x0A / 255f, 0x0E / 255f)

    /** Hex form, for the MapLibre layer. */
    const val TINT_HEX = "#2A0A0E"

    /**
     * How strongly the wash is applied.
     *
     * The one number that trades colour against legibility: every point of it
     * pulls the labels and their background closer together. 0.45 is what lands
     * the tile background inside the target band while keeping the labels above
     * 3:1, and [NightRasterTest] asserts both rather than trusting this
     * sentence.
     */
    const val TINT_OPACITY = 0.45f

    /** The target band Charlie gave for how a saved tile should end up reading. */
    val TARGET_DARKEST = floatArrayOf(0x16 / 255f, 0x07 / 255f, 0x09 / 255f)
    val TARGET_LIGHTEST = floatArrayOf(0x24 / 255f, 0x09 / 255f, 0x0D / 255f)

    /** WCAG floor for the road names baked into the tiles. */
    const val LABEL_CONTRAST_FLOOR = 3.0f

    /**
     * Representative pixels from a real OpenStreetMap raster tile.
     *
     * Taken from the standard osm.org carto style, which is what
     * [OfflineTileProvider] saved: land is the beige `#F2EFE9`, a road casing
     * is white, and a road NAME is the near-black `#333333` that carto sets
     * for highway labels. These are the inputs the measurements below are
     * meaningful against - measuring against an invented mid-grey would prove
     * nothing about the tiles the user actually has on disk.
     */
    const val TILE_LAND = 0xF2 / 255f
    const val TILE_ROAD_FILL = 1.0f
    const val TILE_LABEL = 0x33 / 255f

    /**
     * One greyscale channel value through the brightness ramp.
     *
     * The raster is fully desaturated first, so all three channels carry the
     * same value and one number describes the pixel.
     */
    fun ramp(value: Float): Float =
        (BRIGHTNESS_MIN + value * (BRIGHTNESS_MAX - BRIGHTNESS_MIN)).coerceIn(0f, 1f)

    /**
     * A tile pixel as the user finally sees it: desaturated, ramped, then the
     * wash composited over it.
     *
     * Returns sRGB 0..1. Nothing further is applied - the MapLibre surface is
     * deliberately outside the app's night filter, so this IS the final colour.
     */
    fun composite(tileValue: Float): FloatArray {
        val grey = ramp(tileValue)
        return FloatArray(3) { channel ->
            grey * (1f - TINT_OPACITY) + TINT[channel] * TINT_OPACITY
        }
    }

    /** WCAG contrast between a baked road name and the tile around it. */
    fun labelContrast(): Float {
        val label = composite(TILE_LABEL)
        val background = composite(TILE_LAND)
        return NightVisionFilter.contrastRatio(
            NightVisionFilter.relativeLuminance(label[0], label[1], label[2]),
            NightVisionFilter.relativeLuminance(background[0], background[1], background[2]),
        )
    }
}
