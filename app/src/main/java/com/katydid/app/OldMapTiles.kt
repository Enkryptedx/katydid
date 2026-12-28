package com.katydid.app

import com.katydid.app.design.NightVisionFilter

/**
 * How the OLD map's tiles are treated at night.
 *
 * ## Why this is the important one
 *
 * The old osmdroid map is still the default - the MapLibre map is behind a test
 * switch that is off on every launch - and the map is the largest area on the
 * screen. So this is the single biggest light source in the app, and vc69 left
 * it glowing.
 *
 * ## What was wrong
 *
 * vc68 multiplied every channel by 0.42. A multiply can only ever darken
 * proportionally, so paper-white land (0.95) came out at 0.40 - still
 * mid-bright - and the night filter then collapsed that to its luminance and
 * emitted it as RED. Mid-bright red across the whole screen is precisely the
 * glare night mode exists to remove, and it drowned the warning band.
 *
 * ## Two filters in series, so the measurement has to cover both
 *
 * osmdroid draws into the ordinary view canvas, which means it sits INSIDE
 * `nightVisionOverlay`. A tile pixel therefore goes through:
 *
 *  1. this [MATRIX], an Android `ColorMatrixColorFilter` on the tiles overlay;
 *  2. the app's night filter, which collapses the result to luminance and
 *     emits `(1.10Y, 0.33Y, 0.30Y)`.
 *
 * Measuring after step 1 alone is how a "dark" tile value turns into a bright
 * red screen. Everything in this file is measured after BOTH, which is what
 * [composite] does.
 *
 * ## The inversion
 *
 * [SCALE] is NEGATIVE. The matrix evaluates `out = SCALE * in + OFFSET`, so
 * white land lands near black and the dark road labels baked into the tiles
 * come out light - the same trick the new map's raster uses, and for the same
 * two reasons: it makes the sheet dark instead of merely dimmer, and it puts
 * the labels on the bright side of their own background instead of the dark
 * side.
 *
 * The slope is the one number worth arguing about, and it is a trade rather
 * than a preference. A steeper slope separates roads from land better - they
 * are only 0.05 apart in the source - but it also brightens the labels, and the
 * labels must stay clearly dimmer than a warning. [SCALE] and [OFFSET] are the
 * pair that satisfied all four of Charlie's targets at once; there were 144
 * such pairs and this is the one with the widest road separation.
 */
object OldMapTiles {

    /**
     * Slope of the tile remap. Negative inverts.
     *
     * Note this is in 0..1 units. Android's `ColorMatrix` multiplies 0..255
     * values, so the slope carries over unchanged but [OFFSET] has to be
     * scaled - see [offset255].
     */
    const val SCALE = -0.82f

    /** Intercept, in 0..1 units. `out = SCALE * in + OFFSET`. */
    const val OFFSET = 0.87f

    /** [OFFSET] in the 0..255 units an Android `ColorMatrix` adds. */
    fun offset255(): Float = OFFSET * 255f

    /**
     * Representative pixels from a real OpenStreetMap carto tile.
     *
     * The same source as [NightRaster]'s, because they are the same tiles - the
     * old map renders them directly and the new map reads them back as a raster
     * source. Measuring against an invented mid-grey would prove nothing about
     * what is on the user's screen.
     */
    const val LAND = 0xF2 / 255f

    /** Highway label text: carto's near-black `#333333`. */
    const val LABEL = 0x33 / 255f

    /** A minor road's casing, `#C6C6C6` - the edge that makes a road a road. */
    const val ROAD_CASING = 0xC6 / 255f

    /** Target band for how land should finally read. */
    val TARGET_DARKEST = floatArrayOf(0x16 / 255f, 0x07 / 255f, 0x09 / 255f)
    val TARGET_LIGHTEST = floatArrayOf(0x24 / 255f, 0x09 / 255f, 0x0D / 255f)

    /** WCAG floor for the baked-in road names. */
    const val LABEL_CONTRAST_FLOOR = 3.0f

    /**
     * Minimum perceptual lightness gap for "a road is visible against land".
     *
     * NOT a WCAG ratio. At these luminances WCAG's `+0.05` offset dominates the
     * arithmetic - a road and the land around it can be three times apart in
     * linear light and still compute to 1.2:1, which reads as "invisible" when
     * it plainly is not. CIE L* is built for perceptual difference and behaves
     * correctly in near-black, so road separation is measured in ΔL*. A gap of
     * 3 is comfortably above the ~1 that is just noticeable across a large
     * area.
     */
    const val ROAD_LIGHTNESS_GAP = 3.0f

    /** One channel through the tile matrix, clamped as the hardware clamps it. */
    fun remap(value: Float): Float = (SCALE * value + OFFSET).coerceIn(0f, 1f)

    /**
     * A grey tile value as the user finally sees it, after BOTH filters.
     *
     * OSM's land, labels and road casings are all near-neutral, so one channel
     * describes them; the night filter collapses to luminance regardless, which
     * is why a single value is enough even for the coloured features.
     */
    fun composite(tileValue: Float): FloatArray {
        val remapped = remap(tileValue)
        // The night filter computes the pixel's own luminance, and a grey's
        // luminance is itself (the Rec.709 weights sum to 1), so passing the
        // remapped grey straight in is exactly what the real pipeline does.
        return NightVisionFilter.filter(remapped, remapped, remapped)
    }

    /** Relative luminance of a tile value after both filters. */
    fun luminanceOf(tileValue: Float): Float {
        val c = composite(tileValue)
        return NightVisionFilter.relativeLuminance(c[0], c[1], c[2])
    }

    /** CIE L* for a relative luminance, for the road-visibility measure. */
    fun lightness(relativeLuminance: Float): Float {
        val t = relativeLuminance
        return if (t > 0.008856f) {
            116f * Math.cbrt(t.toDouble()).toFloat() - 16f
        } else {
            903.3f * t
        }
    }

    /** WCAG contrast between a baked road name and the land around it. */
    fun labelContrast(): Float = NightVisionFilter.contrastRatio(
        luminanceOf(LABEL),
        luminanceOf(LAND),
    )

    /** Perceptual lightness gap between a road casing and land. */
    fun roadLightnessGap(): Float =
        lightness(luminanceOf(ROAD_CASING)) - lightness(luminanceOf(LAND))
}
