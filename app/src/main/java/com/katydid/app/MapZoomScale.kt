package com.katydid.app

import kotlin.math.log2

/**
 * The two maps do not agree on what "zoom 14" means.
 *
 * osmdroid here runs without `isTilesScaledToDpi`, so its world is
 * `256 * 2^z` **physical** pixels. MapLibre's world is `512 * density * 2^z`.
 * On a Pixel at density 2.625 that is a factor of `2 * 2.625 = 5.25`, or
 * `log2(5.25) = 2.39` zoom levels - so the same number is nearly two and a
 * half levels closer in on the new map.
 *
 * This mattered because [MapBounds.zoom] feeds real thresholds:
 * [MapTiles.STREET_ZOOM] decides whether "Save this area" is offered,
 * `needsSave` decides whether the app thinks it has street detail, and the
 * cluster cell size is derived from `floor(zoom)`. Publishing a MapLibre zoom
 * into fields calibrated for osmdroid silently shifted every one of them.
 *
 * ## The rule
 *
 * **[MapBounds.zoom] is always on the osmdroid scale.** Not because that
 * scale is better, but because every existing threshold is already expressed
 * in it, and re-calibrating those constants would move behaviour the owner
 * has already tested on the phone. The new map converts on the way out and
 * on the way in; nothing else in the app needs to know.
 */
internal object MapZoomScale {

    /**
     * The offset between the scales: `log2(2 * density)`.
     *
     * Density is the only variable - the 2 comes from MapLibre's 512 px tile
     * against osmdroid's 256 px tile.
     */
    fun offset(density: Float): Double = log2(2.0 * density)

    /** osmdroid zoom -> MapLibre zoom. Used when handing the new map a camera. */
    fun libreFromOsm(osmZoom: Double, density: Float): Double = osmZoom - offset(density)

    /** MapLibre zoom -> osmdroid zoom. Used when the new map publishes. */
    fun osmFromLibre(libreZoom: Double, density: Float): Double = libreZoom + offset(density)

    /**
     * Width of the viewport in degrees of longitude, from a zoom on each
     * scale, for a viewport [widthPx] physical pixels wide.
     *
     * Only used by the tests, which assert the two maps show the same slice
     * of the world for converted zooms. Kept here rather than in the test so
     * the formulas sit next to the conversion they justify.
     */
    fun osmWidthDegrees(osmZoom: Double, widthPx: Int): Double =
        360.0 * widthPx / (256.0 * Math.pow(2.0, osmZoom))

    fun libreWidthDegrees(libreZoom: Double, widthPx: Int, density: Float): Double =
        360.0 * widthPx / (512.0 * density * Math.pow(2.0, libreZoom))
}

/**
 * Which map produced a viewport.
 *
 * Tagging the report is what makes "ignore the other map's rectangle" a
 * derivation rather than a race. Clearing bounds from an effect when the
 * switch flips could wipe the incoming map's FIRST report - MapLibre
 * publishes once at construction, and whether that lands before or after the
 * effect is not ordered.
 */
internal enum class MapSource { OSM, LIBRE }
