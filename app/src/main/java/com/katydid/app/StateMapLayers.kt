package com.katydid.app

import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.Layer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.VectorSource
import org.maplibre.android.maps.Style
import java.io.File

/**
 * How a downloaded state archive is drawn on the new map.
 *
 * ## What is drawn
 *
 * Roads (four classes, small to large so the big ones paint last), road
 * names along the carriageway, towns, water (polygons and lines) and parks,
 * from the Protomaps basemap schema the archives carry. Layer and field
 * names and the `kind` vocabulary were read out of a real Kentucky tile, not
 * guessed: roads are `highway` / `major_road` / `minor_road` / `path`,
 * landuse parks are `park` / `nature_reserve` / `forest` / `wood` / `grass` /
 * `cemetery` / `golf_course`, water is `water` / `lake` / `river` / `canal`.
 *
 * ## Where it sits
 *
 * Every state's layers are inserted directly above the saved-area tint, which
 * puts them above the saved raster and the US overview and below the place
 * labels, the camera pins and the location dot. So: state map, then saved
 * areas, then the US overview - cameras and the dot always on top.
 *
 * ## Several states, no seam
 *
 * Each state is its own source cut to its boundary with `--region`, which
 * includes every tile the boundary touches. Two neighbours therefore share
 * their border tiles, and the same tile drawn twice with the same style is
 * one picture - no gap and no visible join. Earth and water are given the
 * overview's exact colours for the same reason: where a state ends the
 * overview shows through, and two shades of one thing would draw a line.
 *
 * ## Night
 *
 * The dark red palette the overview uses, with small roads deliberately
 * brighter and wider than their day weight relative to the background, so a
 * residential street is findable on a dim screen. The night palette never
 * reaches for white: the brightest line is the highway.
 *
 * ## No internet
 *
 * The source is `pmtiles://file://…` inside the app's own storage; MapLibre is
 * told it is offline before any view exists. Nothing here can fetch.
 */
object StateMapLayers {

    /** Font stack bundled in assets. */
    private val FONT = arrayOf("Noto Sans Regular")

    /** Layer directly BELOW which a state's layers are inserted. */
    const val ANCHOR_ABOVE = NewMap.SAVED_TINT_LAYER

    /** Where a town name may sit relative to its point, in order of preference. */
    val PLACE_ANCHORS: Array<String> = arrayOf(
        Property.TEXT_ANCHOR_TOP, Property.TEXT_ANCHOR_BOTTOM, Property.TEXT_ANCHOR_LEFT, Property.TEXT_ANCHOR_RIGHT,
        Property.TEXT_ANCHOR_TOP_LEFT, Property.TEXT_ANCHOR_TOP_RIGHT, Property.TEXT_ANCHOR_BOTTOM_LEFT, Property.TEXT_ANCHOR_BOTTOM_RIGHT,
    )

    fun sourceId(code: String) = "state-$code"

    /** The ids one state contributes, in draw order (first = bottom). */
    fun layerIds(code: String): List<String> = LAYER_SUFFIXES.map { "state-$code-$it" }

    /** Draw order within a state. Fills, then lines small-to-large, then labels. */
    val LAYER_SUFFIXES: List<String> = listOf(
        "earth",
        "park",
        "water",
        "water-line",
        "road-path",
        "road-minor",
        "road-major",
        "road-highway",
        "road-label",
        "place",
    )

    /** Everything colour and width, so day and night are one shape. */
    data class Palette(
        val earth: String,
        val park: String,
        val water: String,
        val waterLine: String,
        val roadPath: String,
        val roadMinor: String,
        val roadMajor: String,
        val roadHighway: String,
        /** Extra width on minor roads at night, in px, added at every zoom. */
        val minorRoadBoost: Float,
        val roadLabel: String,
        val roadLabelHalo: String,
        val place: String,
        val placeHalo: String,
    )

    /** Earth and water are the overview's colours verbatim (style-app.json). */
    val DAY = Palette(
        earth = "#f5f2ee",
        park = "#d6e8c8",
        water = "#a7cde8",
        waterLine = "#79b4d8",
        roadPath = "#c9c2b8",
        roadMinor = "#ffffff",
        roadMajor = "#f3dc8a",
        roadHighway = "#e8a95c",
        minorRoadBoost = 0f,
        roadLabel = "#4a4540",
        roadLabelHalo = "#ffffff",
        place = "#2b2f33",
        placeHalo = "#ffffff",
    )

    /** Earth and water are the overview's night colours verbatim (style-app-night.json). */
    val NIGHT = Palette(
        earth = "#160709",
        park = "#1E0C0A",
        water = "#24090D",
        waterLine = "#3A1117",
        roadPath = "#4A1A1F",
        // Small roads carry the night map: brighter than the major roads'
        // day-equivalent contrast, and widened by minorRoadBoost.
        roadMinor = "#7A2A31",
        roadMajor = "#A33A41",
        roadHighway = "#D9565C",
        minorRoadBoost = 0.6f,
        roadLabel = "#C9757B",
        roadLabelHalo = "#0A0405",
        place = "#C9757B",
        placeHalo = "#0A0405",
    )

    fun palette(night: Boolean): Palette = if (night) NIGHT else DAY

    /** Which `kind` values each layer draws. Read from a real tile. */
    val PARK_KINDS = listOf("park", "nature_reserve", "forest", "wood", "grass", "cemetery", "golf_course", "garden", "playground", "pitch")
    val WATER_KINDS = listOf("water", "lake", "river", "canal", "reservoir", "stream", "ocean")

    /**
     * Road width in px by zoom, per class. Exponential so each zoom step
     * roughly multiplies; the numbers are the ones the eye accepts for a
     * phone screen at arm's length.
     */
    private fun roadWidth(z10: Float, z14: Float, z16: Float, boost: Float): Expression =
        Expression.interpolate(
            Expression.exponential(1.4f),
            Expression.zoom(),
            Expression.stop(10, z10 + boost),
            Expression.stop(14, z14 + boost),
            Expression.stop(16, z16 + boost),
        )

    private fun kindIn(values: List<String>): Expression =
        Expression.`in`(Expression.get("kind"), Expression.literal(values.toTypedArray()))

    private fun polygons(): Expression = Expression.`in`(
        Expression.geometryType(),
        Expression.literal(arrayOf("Polygon", "MultiPolygon")),
    )

    private fun lines(): Expression = Expression.`in`(
        Expression.geometryType(),
        Expression.literal(arrayOf("LineString", "MultiLineString")),
    )

    /** The layers for one state, in draw order, against [sourceId]. */
    fun buildLayers(code: String, palette: Palette): List<Layer> {
        val src = sourceId(code)
        fun id(suffix: String) = "state-$code-$suffix"
        val boost = palette.minorRoadBoost
        return listOf(
            FillLayer(id("earth"), src).withSourceLayer("earth")
                .withProperties(PropertyFactory.fillColor(palette.earth)),

            FillLayer(id("park"), src).withSourceLayer("landuse")
                .withFilter(kindIn(PARK_KINDS))
                .withProperties(PropertyFactory.fillColor(palette.park)),

            FillLayer(id("water"), src).withSourceLayer("water")
                .withFilter(Expression.all(polygons(), kindIn(WATER_KINDS)))
                .withProperties(PropertyFactory.fillColor(palette.water)),

            LineLayer(id("water-line"), src).withSourceLayer("water")
                .withFilter(lines())
                .withProperties(
                    PropertyFactory.lineColor(palette.waterLine),
                    PropertyFactory.lineWidth(roadWidth(0.6f, 1.4f, 2.4f, 0f)),
                ),

            LineLayer(id("road-path"), src).withSourceLayer("roads")
                .withFilter(Expression.eq(Expression.get("kind"), "path"))
                .withProperties(
                    PropertyFactory.lineColor(palette.roadPath),
                    PropertyFactory.lineWidth(roadWidth(0.3f, 0.9f, 1.6f, 0f)),
                    PropertyFactory.lineDasharray(arrayOf(2f, 1.5f)),
                ),

            LineLayer(id("road-minor"), src).withSourceLayer("roads")
                .withFilter(Expression.eq(Expression.get("kind"), "minor_road"))
                .withProperties(
                    PropertyFactory.lineColor(palette.roadMinor),
                    PropertyFactory.lineWidth(roadWidth(0.5f, 1.8f, 4.0f, boost)),
                    PropertyFactory.lineCap("round"),
                    PropertyFactory.lineJoin("round"),
                ),

            LineLayer(id("road-major"), src).withSourceLayer("roads")
                .withFilter(Expression.eq(Expression.get("kind"), "major_road"))
                .withProperties(
                    PropertyFactory.lineColor(palette.roadMajor),
                    PropertyFactory.lineWidth(roadWidth(1.0f, 2.8f, 5.5f, 0f)),
                    PropertyFactory.lineCap("round"),
                    PropertyFactory.lineJoin("round"),
                ),

            LineLayer(id("road-highway"), src).withSourceLayer("roads")
                .withFilter(Expression.eq(Expression.get("kind"), "highway"))
                .withProperties(
                    PropertyFactory.lineColor(palette.roadHighway),
                    PropertyFactory.lineWidth(roadWidth(1.6f, 3.6f, 7.0f, 0f)),
                    PropertyFactory.lineCap("round"),
                    PropertyFactory.lineJoin("round"),
                ),

            SymbolLayer(id("road-label"), src).withSourceLayer("roads")
                .withFilter(
                    Expression.all(
                        Expression.has("name"),
                        kindIn(listOf("highway", "major_road", "minor_road")),
                    ),
                )
                .withProperties(
                    PropertyFactory.textField(Expression.get("name")),
                    PropertyFactory.textFont(FONT),
                    PropertyFactory.textSize(
                        Expression.interpolate(
                            Expression.linear(), Expression.zoom(),
                            Expression.stop(12, 9f), Expression.stop(16, 13f),
                        ),
                    ),
                    PropertyFactory.symbolPlacement("line"),
                    PropertyFactory.textRotationAlignment("map"),
                    PropertyFactory.textMaxAngle(30f),
                    PropertyFactory.textColor(palette.roadLabel),
                    PropertyFactory.textHaloColor(palette.roadLabelHalo),
                    PropertyFactory.textHaloWidth(1.2f),
                ),

            SymbolLayer(id("place"), src).withSourceLayer("places")
                .withFilter(Expression.eq(Expression.get("kind"), "locality"))
                .withProperties(
                    PropertyFactory.textField(Expression.coalesce(Expression.get("name"), Expression.literal(""))),
                    PropertyFactory.textFont(FONT),
                    PropertyFactory.textSize(
                        Expression.interpolate(
                            Expression.linear(), Expression.get("population_rank"),
                            Expression.stop(5, 10f), Expression.stop(15, 17f),
                        ),
                    ),
                    // Bigger places win the collision fight.
                    PropertyFactory.symbolSortKey(
                        Expression.subtract(Expression.literal(20), Expression.coalesce(Expression.get("population_rank"), Expression.literal(0))),
                    ),
                    PropertyFactory.textColor(palette.place),
                    PropertyFactory.textHaloColor(palette.placeHalo),
                    PropertyFactory.textHaloWidth(1.6f),
                    // A name that finds a bubble, a count or the location
                    // dot in its way MOVES rather than disappears: it tries
                    // each anchor in turn and takes the first free one.
                    PropertyFactory.textVariableAnchor(PLACE_ANCHORS),
                    PropertyFactory.textRadialOffset(0.9f),
                    PropertyFactory.textJustify(Property.TEXT_JUSTIFY_AUTO),
                ),
        ).also { built ->
            check(built.map { it.id } == layerIds(code)) { "layer order drifted from LAYER_SUFFIXES" }
        }
    }

    /**
     * Adds (or refreshes) every installed state on [style].
     *
     * Idempotent per style: a state already present is left alone, a state
     * whose file is gone is removed. Called from the style-load callback and
     * again whenever the installed set changes.
     */
    fun sync(style: Style, store: StateMapStore, night: Boolean, onOpenFailed: (code: String) -> Unit = {}) {
        val palette = palette(night)
        val installed = store.installedCodes().toSet()
        // Remove states that were deleted, and states whose chosen version
        // changed (the source url names the file, so it has to be re-added).
        for (code in StateMapCatalog.allStates.map { it.first }) {
            val source = style.getSource(sourceId(code)) as? VectorSource ?: continue
            val wanted = if (code in installed) store.openable(code)?.using?.file?.absolutePath else null
            val current = source.uri?.removePrefix("pmtiles://file://")
            if (wanted != null && current == wanted) continue
            for (id in layerIds(code).reversed()) style.removeLayer(id)
            style.removeSource(sourceId(code))
        }
        for (code in installed) {
            if (style.getSource(sourceId(code)) != null) continue
            // The chosen version, or the next good one - see StateMapStore.openable.
            val file: File = store.openable(code)?.using?.file ?: continue
            // The open check. A file that is not a readable PMTiles archive
            // is reported (the store marks that version bad and the next
            // sync falls back) instead of being handed to the renderer,
            // which would draw nothing and say nothing.
            if (!StateMapStore.looksLikePmtiles(file)) {
                onOpenFailed(code)
                continue
            }
            style.addSource(VectorSource(sourceId(code), "pmtiles://file://${file.absolutePath}"))
            // Directly above the saved-area tint: above the saved raster and the
            // overview, below places, cameras and the dot. Each addLayerAbove
            // uses the previous id, so the group keeps its internal order.
            var anchor = ANCHOR_ABOVE
            for (layer in buildLayers(code, palette)) {
                if (layer.id.endsWith("-road-label") || layer.id.endsWith("-place")) {
                    // Labels go ABOVE the camera bubbles and the location
                    // dot's placement claim, below the national places. A
                    // bubble over "Brownsburg" hid the name; the name now
                    // draws on top and, because the counts and the dot
                    // claim their boxes first, the name moves aside and the
                    // number and the dot stay readable.
                    if (style.getLayer(NewMap.PLACES_LAYER) != null) {
                        style.addLayerBelow(layer, NewMap.PLACES_LAYER)
                    } else {
                        style.addLayer(layer)
                    }
                } else {
                    if (style.getLayer(anchor) != null) {
                        style.addLayerAbove(layer, anchor)
                    } else {
                        style.addLayerBelow(layer, NewMap.PLACES_LAYER)
                    }
                    anchor = layer.id
                }
            }
        }
    }
}
