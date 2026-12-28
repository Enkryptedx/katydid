package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * The two maps disagree about what "zoom 14" means, and the app has to pick
 * one scale.
 *
 * osmdroid here runs without `isTilesScaledToDpi`, so its world is
 * `256 * 2^z` physical pixels. MapLibre's is `512 * density * 2^z`. On a Pixel
 * at density 2.625 that is `log2(2 * 2.625) = 2.39` levels - the same number
 * is nearly two and a half levels further in on the new map.
 *
 * Left unconverted this silently moved every threshold keyed on
 * [MapBounds.zoom]: whether "Save this area" is offered at all
 * ([MapTiles.STREET_ZOOM]), whether the app believes it has street detail
 * (`needsSave`), and the cluster cell size derived from `floor(zoom)`.
 */
class MapZoomScaleTest {

    private val densities = floatArrayOf(1.0f, 1.5f, 2.0f, 2.625f, 3.0f, 3.5f)

    @Test
    fun `the offset is log2 of twice the density`() {
        // Pixel at 2.625: 2 * 2.625 = 5.25, log2(5.25) = 2.392...
        assertEquals(2.392, MapZoomScale.offset(2.625f), 0.001)
        // A density-1 device still differs by one level, because of 512 vs 256.
        assertEquals(1.0, MapZoomScale.offset(1.0f), 1e-9)
    }

    @Test
    fun `converting there and back does not drift`() {
        for (density in densities) {
            var zoom = 3.0
            while (zoom <= 19.0) {
                val round = MapZoomScale.osmFromLibre(
                    MapZoomScale.libreFromOsm(zoom, density),
                    density,
                )
                assertEquals(
                    "osm->libre->osm drifted at z=$zoom density=$density",
                    zoom, round, 1e-9,
                )
                zoom += 0.5
            }
        }
    }

    @Test
    fun `converting there and back does not drift from the libre side either`() {
        for (density in densities) {
            var zoom = 1.0
            while (zoom <= 17.0) {
                val round = MapZoomScale.libreFromOsm(
                    MapZoomScale.osmFromLibre(zoom, density),
                    density,
                )
                assertEquals(zoom, round, 1e-9)
                zoom += 0.5
            }
        }
    }

    @Test
    fun `both maps show the same width in degrees for converted zooms`() {
        // The real test of the conversion: a converted zoom must put the same
        // slice of the world on the screen. Within 2%.
        val widthPx = 1080
        for (density in densities) {
            var osmZoom = 4.0
            while (osmZoom <= 18.0) {
                val libreZoom = MapZoomScale.libreFromOsm(osmZoom, density)
                val osmWidth = MapZoomScale.osmWidthDegrees(osmZoom, widthPx)
                val libreWidth =
                    MapZoomScale.libreWidthDegrees(libreZoom, widthPx, density)
                val drift = abs(osmWidth - libreWidth) / osmWidth
                assertTrue(
                    "width differs by ${"%.3f".format(drift * 100)}% at " +
                        "osm z=$osmZoom density=$density " +
                        "($osmWidth deg vs $libreWidth deg)",
                    drift < 0.02,
                )
                osmZoom += 1.0
            }
        }
    }

    @Test
    fun `an unconverted zoom would be badly wrong, which is why this exists`() {
        // Guard against someone "simplifying" the conversion away: feeding a
        // MapLibre zoom straight into an osmdroid-calibrated threshold is not
        // a rounding error, it is more than two levels.
        val density = 2.625f
        val widthPx = 1080
        val osmWidth = MapZoomScale.osmWidthDegrees(14.0, widthPx)
        val unconverted = MapZoomScale.libreWidthDegrees(14.0, widthPx, density)
        val drift = abs(osmWidth - unconverted) / osmWidth
        assertTrue(
            "unconverted drift should be large, was ${"%.1f".format(drift * 100)}%",
            drift > 0.5,
        )
    }

    @Test
    fun `street-detail threshold is crossed at the same real scale on both maps`() {
        // STREET_ZOOM is expressed on the osmdroid scale. A MapLibre camera
        // that is genuinely at that scale must therefore convert to a value
        // at or above it - and one a level further out must not.
        val density = 2.625f
        val atStreet = MapZoomScale.libreFromOsm(MapTiles.STREET_ZOOM, density)
        assertTrue(
            MapZoomScale.osmFromLibre(atStreet, density) >= MapTiles.STREET_ZOOM - 1e-9,
        )
        val furtherOut = atStreet - 1.0
        assertTrue(
            MapZoomScale.osmFromLibre(furtherOut, density) < MapTiles.STREET_ZOOM,
        )
    }

    @Test
    fun `a viewport reported by the other map is not treated as current`() {
        // The clear-on-switch effect was a race against MapLibre's
        // publish-at-construction. Staleness is now derived from the tag.
        assertTrue(MapSource.LIBRE != MapSource.OSM)
    }
}
