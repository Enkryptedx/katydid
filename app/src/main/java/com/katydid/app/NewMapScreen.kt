package com.katydid.app

import android.annotation.SuppressLint
import android.graphics.Color as AndroidColor
import android.graphics.PointF
import android.graphics.RectF
import android.location.Location
import android.util.JsonWriter
import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import com.katydid.app.design.LocalNightMode
import com.katydid.app.design.NightPalette
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.BackgroundLayer
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.Layer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.PropertyValue
import org.maplibre.android.style.layers.RasterLayer
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonOptions
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.android.style.sources.RasterSource
import org.maplibre.android.style.sources.TileSet
import org.maplibre.geojson.Feature
import org.maplibre.geojson.Point
import java.io.File
import java.io.StringWriter
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The MapLibre map, Stage 2A.
 *
 * Deliberately NOT a replacement yet: it sits behind the "New map (test)"
 * switch, off by default, and the osmdroid map is untouched. Both can be
 * composed in the same build so the two can be compared on one phone.
 *
 * ## What is in 2A
 *
 * The bundled U.S. overview, the user's existing saved areas as a raster
 * layer, camera pins, per-kind clusters, one combined bubble per area at
 * national zoom, the filters, tap-to-identify, and the full lifecycle.
 *
 * ## What is deliberately absent (2B)
 *
 * Location dot, GPS status, the alert banner, zoom buttons, night mode and
 * the credits line. The old map keeps doing all of those.
 *
 * ## The network rule
 *
 * [MapLibre.setConnected] is set to false before any MapView is constructed,
 * and the style declares exactly one source - a file inside the APK. The
 * saved-area raster source points at `file://`, which is the phone's own
 * storage. Nothing here can open a socket, which is checked on the finished
 * APK rather than asserted here.
 */
object NewMap {

    /** Layer the camera layers are inserted below, so labels stay on top. */
    const val PLACES_LAYER = "us-places"

    /** The two basemap styles. Same sources, same layer ids, same order. */
    const val STYLE_DAY = "asset://style-app.json"
    const val STYLE_NIGHT = "asset://style-app-night.json"

    /**
     * Which style to load.
     *
     * The night style is a real STYLE, not a filter over the day one. MapLibre
     * renders to a surface, outside the view hierarchy's draw pass, so the
     * app-wide night filter cannot reach it - a filtered Compose tree with an
     * unfiltered bright map in the middle of it is what "apply the filter at
     * the root" would have produced here.
     */
    fun styleUri(night: Boolean): String = if (night) STYLE_NIGHT else STYLE_DAY

    /**
     * How far the camera pins and the location dot are dimmed at night.
     *
     * They are drawn by MapLibre from colour literals, so they do not go
     * through the night filter either. Dimming rather than recolouring: the
     * pins must keep telling the kinds apart, and the dataset's own colours are
     * what do that.
     */
    const val NIGHT_PIN_OPACITY = 0.55f

    /** Opacity of the saved raster tiles at night. */
    const val NIGHT_RASTER_OPACITY = 0.38f

    /** How far the saved tiles' brightness is pulled down at night. */
    const val NIGHT_RASTER_BRIGHTNESS_MAX = 0.42f

    /** Saved tiles are desaturated toward the red basemap at night. */
    const val NIGHT_RASTER_SATURATION = -0.55f

    /** The dot at night: a dim red rather than a bright blue beacon. */
    const val ME_LIVE_NIGHT = "#C2434B"
    const val ME_STALE_NIGHT = "#6B4A4D"

    /**
     * Below this zoom the per-kind bubbles are replaced by ONE combined
     * bubble per area. Seven overlapping per-kind bubbles over a city at
     * national zoom is unreadable, and that is exactly the zoom at which the
     * user is asking "is there anything near this city at all".
     */
    const val COMBINED_MAX_ZOOM = 7.0

    /** Source id carrying every kind at once, for the combined bubble. */
    const val ALL_SOURCE = "cam-all"

    /** Lone, unclustered cameras on the combined source at national zoom. */
    const val ALL_POINT_LAYER = "cam-all-point"

    /** The user's own position: source and its three layers. */
    const val ME_SOURCE = "me"
    const val ME_ACCURACY_LAYER = "me-accuracy"
    const val ME_DOT_LAYER = "me-dot"

    /**
     * An invisible symbol the size of the dot, on the same source. Circle
     * layers take no part in label placement, so a town name could sit
     * right under the blue dot (seen at Brownsburg). This symbol claims
     * the dot's box in the placement pass, and every label placed after it
     * - state towns, national cities - steps aside. Nothing is drawn: the
     * text is a single space with zero opacity.
     */
    const val ME_CLAIM_LAYER = "me-claim"

    /** The arrow shown instead of the dot while moving with a known course. */
    const val ME_ARROW_LAYER = "me-arrow"
    const val ME_ARROW_IMAGE = "me-arrow-image"

    /** Live blue, and the grey used when the fix has gone stale. */
    const val ME_LIVE = "#1F6FEB"
    const val ME_STALE = "#8A9199"

    /**
     * Minimum points before supercluster makes a cluster. MUST be >= 2.
     *
     * At 1, a lone point becomes a "cluster" of num_points 1 whose id is
     * (i << 5) + zoom + 1 - an index into the cluster table rather than the
     * point array - and getTile then reads features[c.id] out of bounds.
     * That is a segfault, reproduced at tile zoom 7 on the real dataset.
     */
    const val COMBINED_CLUSTER_MIN_POINTS = 2

    /**
     * Half-size of the tap box, in dp.
     *
     * A single camera draws as a 5 px circle. Asking for an exact hit on that
     * with a fingertip is asking the user to be a mouse, so the query is a
     * box around the touch rather than the point itself.
     */
    const val TAP_SLOP_DP = 18f

    fun sourceId(kind: CameraKind) = "cam-${kind.name}"
    fun clusterLayer(kind: CameraKind) = "cam-${kind.name}-cluster"
    fun countLayer(kind: CameraKind) = "cam-${kind.name}-count"
    fun pointLayer(kind: CameraKind) = "cam-${kind.name}-point"

    /** The combined source's own two layers. */
    const val ALL_CLUSTER_LAYER = "cam-all-cluster"
    const val ALL_COUNT_LAYER = "cam-all-count"

    /**
     * A national CELL that no cluster reached but that holds more than one
     * camera: drawn as a small bubble with its count, like a cluster, so a
     * group of cameras is never shown as a single pin.
     */
    const val ALL_CELL_LAYER = "cam-all-cell"
    const val ALL_CELL_COUNT_LAYER = "cam-all-cell-count"

    /**
     * Every layer the app adds to the basemap, in no particular order.
     *
     * Enumerated once, here, because "re-add every source and layer after the
     * style swap" is only checkable against a list of what there is. A layer
     * added without being named here is a layer nothing will notice the loss
     * of - which is the failure mode a style swap has.
     */
    fun appLayerIds(): List<String> = buildList {
        add(ALL_CLUSTER_LAYER)
        add(ALL_COUNT_LAYER)
        add(ALL_CELL_LAYER)
        add(ALL_CELL_COUNT_LAYER)
        add(ALL_POINT_LAYER)
        for (kind in CameraKind.entries) {
            add(clusterLayer(kind))
            add(countLayer(kind))
            add(pointLayer(kind))
        }
        add(ME_ACCURACY_LAYER)
        add(ME_DOT_LAYER)
        add(ME_CLAIM_LAYER)
        add(ME_ARROW_LAYER)
        add(SAVED_RASTER_LAYER)
        add(SAVED_TINT_LAYER)
        add(PlacesPins.PICKED_LAYER)
        add(PlacesPins.DISC_LAYER)
    }

    /** Every source the app adds. */
    fun appSourceIds(): List<String> = buildList {
        add(ALL_SOURCE)
        for (kind in CameraKind.entries) add(sourceId(kind))
        add(ME_SOURCE)
        add(SAVED_SOURCE)
        add(PlacesPins.SOURCE)
    }

    /** The per-kind sources stop generating tiles here; the renderer overzooms past it. */
    const val SOURCE_MAX_ZOOM = 16

    /** The national cell source is only ever drawn at zoom <= 7. */
    const val NATIONAL_SOURCE_MAX_ZOOM = 9

    /** The saved-tile raster, which predates the per-kind naming scheme. */
    const val SAVED_SOURCE = "saved-tiles"
    const val SAVED_RASTER_LAYER = "saved-raster"

    /**
     * The dark red wash over the saved tiles at night.
     *
     * Sits directly above the raster, which puts it below the pins, clusters,
     * count labels and the location dot - every one of those is inserted below
     * the basemap's label layer, which is above this.
     */
    const val SAVED_TINT_LAYER = "saved-night-tint"

    /** The camera circle layers, which are the ones dimmed at night. */
    fun pinLayerIds(): List<String> = buildList {
        add(ALL_CLUSTER_LAYER)
        add(ALL_CELL_LAYER)
        add(ALL_POINT_LAYER)
        for (kind in CameraKind.entries) {
            add(clusterLayer(kind))
            add(pointLayer(kind))
        }
    }

    /** The count labels drawn on top of the cluster bubbles. */
    fun countLayerIds(): List<String> = buildList {
        add(ALL_COUNT_LAYER)
        add(ALL_CELL_COUNT_LAYER)
        for (kind in CameraKind.entries) add(countLayer(kind))
    }

    /** The source a camera layer draws from, by layer id. */
    fun sourceForLayer(layerId: String): String {
        for (kind in CameraKind.entries) {
            if (layerId == clusterLayer(kind) || layerId == countLayer(kind) || layerId == pointLayer(kind)) return sourceId(kind)
        }
        return ALL_SOURCE
    }

    /**
     * A count as label text with thousands separators: 148,984 not 148984.
     * MapLibre's number-format expression, en-US grouping.
     */
    fun countText(count: Expression): Expression =
        Expression.numberFormat(
            count,
            Expression.NumberFormatOption.locale(Expression.literal("en-US")),
            Expression.NumberFormatOption.maxFractionDigits(Expression.literal(0)),
        )

    /** Per-kind cluster property name on the combined source. */
    fun clusterCountProperty(kind: CameraKind) = "n_${kind.name}"

    /**
     * Opening view: the continental U.S.
     *
     * The osmdroid map sets only [Tuning.INITIAL_ZOOM] and lets its tile
     * system settle the centre. MapLibre has no equivalent default, so the
     * centre is stated here rather than left to the library - v0.2 of the
     * prototype opened on the whole world for exactly this reason.
     */
    const val US_CENTRE_LAT = 39.83
    const val US_CENTRE_LON = -98.58
}

/**
 * The pin colour for a kind.
 *
 * Mirrors `lensColorOf` in MainActivity, which is private to that file. The
 * colours themselves live in [Tuning] and are read from there, so the two maps
 * cannot drift apart on colour - only on how they are looked up.
 */
private fun lensHex(kind: CameraKind): String {
    val colour = when (kind) {
        CameraKind.ALPR -> Tuning.LensAlpr
        CameraKind.CAMERA -> Tuning.LensCamera
        CameraKind.GUNSHOT -> Tuning.LensGunshot
        CameraKind.SPEED -> Tuning.LensSpeed
        CameraKind.RED_LIGHT -> Tuning.LensRedLight
        CameraKind.TRAFFIC -> Tuning.LensTraffic
        CameraKind.OTHER -> Tuning.LensOther
    }
    return String.format("#%06X", colour.toArgb() and 0xFFFFFF)
}

/**
 * Builds one GeoJSON FeatureCollection per kind, plus one holding everything.
 *
 * Built as strings rather than `Feature` objects: at ~198k points a tree of
 * GeoJSON objects costs far more than the text, and MapLibre parses the text
 * natively anyway.
 */
/**
 * The camera GeoJSON: one per-kind collection holding every camera exactly
 * once, plus a small NATIONAL collection of cells for the zoomed-out bubble.
 *
 * ## Why two shapes, and why this is "loaded once"
 *
 * The map used to hold every camera twice: once across seven per-kind
 * sources (the coloured clusters) and once more in a combined source for
 * the one-bubble-per-area national view - 199,517 points, eight native
 * supercluster indexes, 461 MB. Folding everything into ONE source with
 * per-kind cluster counts was tried first and measured WORSE (813 MB):
 * supercluster keeps a property map on every cluster node at every zoom,
 * and seven per-kind counters through zoom 14 is millions of maps.
 *
 * So each camera lives in exactly one per-kind source, as before, and the
 * national source no longer holds cameras at all: it holds CELLS. Cameras
 * are binned into [NATIONAL_CELL_DEG] squares per kind; a cell carries its
 * kind, its count, and - only when it holds exactly one camera - that
 * camera's row index, so an isolated camera at national zoom is still a
 * tappable pin. A few tens of thousands of cells clustered to zoom 7 costs
 * a fraction of 199,517 points, and the bubble shows the same number: the
 * cluster property sums cell counts instead of counting points.
 */
internal fun buildGeoJson(index: CameraIndex): Pair<Map<CameraKind, String>, String> {
    // Written with a real JSON writer, NOT by hand-placing quotes.
    //
    // The hand-written version shipped broken: the fragment
    //   """{"type":"Feature","properties":{"t":"""
    // looks like it ends with `"t":"`, but the value's opening quote is
    // swallowed by the closing triple-quote, so every per-kind feature
    // emitted {"t":ALPR"} - invalid JSON. MapLibre rejected the whole source,
    // which made every pin and cluster above the combined zoom silently
    // disappear. JsonWriter cannot make that mistake.
    val writers = CameraKind.entries.associateWith {
        val out = StringWriter(1 shl 14)
        out to JsonWriter(out).apply { beginFeatureCollection() }
    }
    // (kind, cellLat, cellLon) -> running sums for the national cells.
    val cells = HashMap<Long, NationalCell>()

    index.forEachCamera { row, lat, lon, kind, rawType ->
        // The ROW INDEX is what a tap uses to find this camera again.
        // Coordinates cannot do it: queryRenderedFeatures returns tile-
        // quantised positions, which do not equal the dataset's values.
        writers.getValue(kind).second.pointFeature(lat, lon) { w ->
            w.name("i").value(row)
            if (rawType != null) w.name("t").value(rawType)
        }
        val key = nationalCellKey(kind, lat, lon)
        val cell = cells.getOrPut(key) { NationalCell(kind) }
        cell.add(row, lat, lon)
    }

    val perKind = writers.mapValues { (_, pair) ->
        val (out, writer) = pair
        writer.endFeatureCollection()
        writer.close()
        out.toString()
    }

    // Sized up front. A StringWriter that grows doubles its array and holds the
    // old one while copying, and on a phone with a small heap that is what ran
    // the app out of memory on launch: this one string was ~17 million
    // characters. The zeros left out below are the other half of the saving.
    val nationalOut = StringWriter(64 + cells.size * NATIONAL_CELL_CHARS)
    val national = JsonWriter(nationalOut).apply { beginFeatureCollection() }
    for (cell in cells.values) {
        national.pointFeature(roundedDegrees(cell.meanLat), roundedDegrees(cell.meanLon)) { w ->
            w.name("kind").value(cell.kind.name)
            w.name("n").value(cell.count)
            // The count under its own kind's name, for the cluster sums ("+"
            // over n_KIND). A cell holds one kind only, so the other kinds are
            // absent rather than written as 0; the cluster expression reads
            // absent as 0.
            w.name(NewMap.clusterCountProperty(cell.kind)).value(cell.count)
            if (cell.count == 1) w.name("i").value(cell.onlyRow)
        }
    }
    national.endFeatureCollection()
    national.close()
    return perKind to nationalOut.toString()
}

/** Side of a national cell, degrees. ~2 km; well under the 60 px cluster radius at zoom 7 (~70 km). */
internal const val NATIONAL_CELL_DEG = 0.02

/** Room for one national cell's feature as text. A little over the longest. */
internal const val NATIONAL_CELL_CHARS = 170

/** Five decimals, about a meter. A mean otherwise prints up to 17 digits. */
internal fun roundedDegrees(value: Double): Double = Math.round(value * 100_000.0) / 100_000.0

internal fun nationalCellKey(kind: CameraKind, lat: Double, lon: Double): Long {
    val cy = Math.floor((lat + 90.0) / NATIONAL_CELL_DEG).toLong()
    val cx = Math.floor((lon + 180.0) / NATIONAL_CELL_DEG).toLong()
    return (kind.ordinal.toLong() shl 40) or (cy shl 20) or cx
}

internal class NationalCell(val kind: CameraKind) {
    var count = 0
    var onlyRow = -1
    private var sumLat = 0.0
    private var sumLon = 0.0
    val meanLat: Double get() = sumLat / count
    val meanLon: Double get() = sumLon / count
    fun add(row: Int, lat: Double, lon: Double) {
        count++
        onlyRow = if (count == 1) row else -1
        sumLat += lat
        sumLon += lon
    }
}

private fun JsonWriter.beginFeatureCollection() {
    beginObject()
    name("type").value("FeatureCollection")
    name("features")
    beginArray()
}

private fun JsonWriter.endFeatureCollection() {
    endArray()
    endObject()
    flush()
}

/** One GeoJSON Point feature, with whatever properties [props] writes. */
private inline fun JsonWriter.pointFeature(
    latitude: Double,
    longitude: Double,
    props: (JsonWriter) -> Unit,
) {
    beginObject()
    name("type").value("Feature")
    name("properties")
    beginObject()
    props(this)
    endObject()
    name("geometry")
    beginObject()
    name("type").value("Point")
    name("coordinates")
    beginArray()
    value(longitude)
    value(latitude)
    endArray()
    endObject()
    endObject()
}

/**
 * A cheap structural check that a generated collection is at least shaped
 * like GeoJSON before MapLibre is asked to parse it.
 *
 * Not a validator - the JSON writer guarantees well-formedness now. This is a
 * tripwire for the class of bug that shipped: a source that is silently
 * rejected renders as an empty map, which reads as "no cameras here".
 */
internal fun looksLikeFeatureCollection(json: String): Boolean {
    if (json.isEmpty()) return false
    val trimmed = json.trim()
    return trimmed.startsWith("{") && trimmed.endsWith("}") &&
        trimmed.contains("\"FeatureCollection\"") &&
        trimmed.contains("\"features\"")
}

/** What a tap landed on. */
private sealed interface Tapped {
    data class Single(val selection: CameraSelection) : Tapped
    data object Cluster : Tapped
}

/**
 * The user's position as GeoJSON: the dot, plus a ring approximating the
 * accuracy circle.
 *
 * The ring is a real polygon in metres rather than a styled circle, because
 * `circle-radius` is in SCREEN pixels - a pixel circle would claim the same
 * accuracy at every zoom, which is the one thing an accuracy indicator must
 * never do.
 */
/** Writes where the map is to this phone's private prefs. Called on pause and dispose, never per move. */
internal fun rememberPosition(context: android.content.Context, map: MapLibreMap) {
    val density = context.resources.displayMetrics.density
    map.cameraPosition.target?.let { t ->
        MapStartRule.remember(
            context,
            MapCameraPosition(t.latitude, t.longitude, MapZoomScale.osmFromLibre(map.cameraPosition.zoom, density)),
        )
    }
}

/**
 * The arrow that replaces the dot while moving: a filled chevron pointing
 * up, white outline so it reads on any road colour. Drawn once, added to
 * the style as an image, rotated by the fix's bearing with map alignment
 * so it turns with the map (and so points straight up while heading-up).
 */
internal fun meArrowBitmap(density: Float, fill: Int): android.graphics.Bitmap {
    val px = (Tuning.LOCATION_DOT_RADIUS_DP * 3.2f * density).toInt().coerceAtLeast(24)
    val bmp = android.graphics.Bitmap.createBitmap(px, px, android.graphics.Bitmap.Config.ARGB_8888)
    val c = android.graphics.Canvas(bmp)
    val path = android.graphics.Path().apply {
        moveTo(px / 2f, px * 0.08f)
        lineTo(px * 0.88f, px * 0.92f)
        lineTo(px / 2f, px * 0.70f)
        lineTo(px * 0.12f, px * 0.92f)
        close()
    }
    val outline = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.STROKE; strokeWidth = px * 0.10f; color = android.graphics.Color.WHITE
        strokeJoin = android.graphics.Paint.Join.ROUND
    }
    val body = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { style = android.graphics.Paint.Style.FILL; color = fill }
    c.drawPath(path, outline); c.drawPath(path, body)
    return bmp
}

internal fun meGeoJson(fix: Location?, course: DriveCamera.Course? = null): String {
    // Same rule as buildGeoJson: a real writer, never hand-placed quotes.
    val out = StringWriter(2048)
    JsonWriter(out).use { w ->
        w.beginFeatureCollection()
        if (fix != null) {
            val lat = fix.latitude
            val lon = fix.longitude
            // The course may come from the fix or from the last two fixes (see DriveCamera.courseFrom).
            val c = course ?: DriveCamera.Course(if (fix.hasSpeed()) fix.speed else 0f, if (fix.hasBearing()) fix.bearing else null, fix.hasBearing())
            w.pointFeature(lat, lon) {
                it.name("bearing").value(c.bearingDeg?.toDouble() ?: 0.0)
                it.name("moving").value(c.hasBearing && c.speedMps >= DriveCamera.MIN_SPEED_MPS)
            }
            val accuracy = if (fix.hasAccuracy()) fix.accuracy.toDouble() else 0.0
            if (accuracy > 1.0) {
                val latDeg = accuracy / 111_320.0
                val lonDeg =
                    accuracy / (111_320.0 * cos(Math.toRadians(lat)).coerceAtLeast(1e-6))
                w.beginObject()
                w.name("type").value("Feature")
                w.name("properties").beginObject().name("ring").value(true).endObject()
                w.name("geometry").beginObject()
                w.name("type").value("Polygon")
                w.name("coordinates").beginArray().beginArray()
                val steps = 48
                for (i in 0..steps) {
                    val angle = 2.0 * Math.PI * i / steps
                    w.beginArray()
                        .value(lon + lonDeg * cos(angle))
                        .value(lat + latDeg * sin(angle))
                        .endArray()
                }
                w.endArray().endArray()
                w.endObject()
                w.endObject()
            }
        }
        w.endFeatureCollection()
    }
    return out.toString()
}

/**
 * Sum of the enabled kinds' per-cluster counts.
 *
 * This is what makes the combined bubble respect the filters WITHOUT
 * rebuilding the source. Supercluster computes `n_ALPR`, `n_CAMERA` and so on
 * for every cluster when the source is created; this expression then adds up
 * only the ones currently switched on. Toggling a filter rebuilds an
 * expression, not 198k points.
 */
internal fun enabledSum(enabled: Set<CameraKind>): Expression {
    val terms = CameraKind.entries
        .filter { it in enabled }
        .map { Expression.toNumber(Expression.coalesce(Expression.get(NewMap.clusterCountProperty(it)), Expression.literal(0))) }
    return when (terms.size) {
        0 -> Expression.literal(0)
        1 -> terms[0]
        else -> Expression.sum(*terms.toTypedArray())
    }
}

/**
 * Host for the MapLibre map.
 *
 * @param index the parsed camera dataset, or null before it has loaded.
 * @param enabled the kinds currently switched on in the filter row.
 * @param onSelect reports a tapped camera or cluster upward.
 */
// internal, not public: it takes MapBounds and MapCameraPosition, which are
// internal to this module. Nothing outside the app composes this map.
@SuppressLint("ClickableViewAccessibility")
@Composable
internal fun NewMapScreen(
    index: CameraIndex?,
    enabled: Set<CameraKind>,
    savedRevision: Int,
    /**
     * Downloaded state maps. Drawn above the saved areas and the overview,
     * below places, cameras and the dot - see [StateMapLayers]. Null means
     * the host did not wire them (tests), and nothing is drawn.
     */
    stateMaps: StateMapsState? = null,
    /** Shared position - the same state the old map and the banner use. */
    userLocation: Location?,
    /** Age of that fix, so a stale one can be drawn as stale. */
    fixAgeMs: Long?,
    /** Bumped by the locate button; re-centres on the current fix. */
    locateRequest: Int,
    /** Compose zoom buttons drive the camera through this. */
    zoomControls: MapZoomControls,
    /**
     * Where to open, so switching maps lands on the same place at the same
     * zoom instead of jumping back to the whole United States.
     */
    startCamera: MapCameraPosition?,
    /** Follow state, owned by the activity so it survives tabs and the screen. */
    follow: DriveCamera.Follow = DriveCamera.Follow.START,
    onFollowChange: (DriveCamera.Follow) -> Unit = {},
    /** The setting: turn the map so the way you are going is up. */
    headingUp: Boolean = false,
    /** The heading the map shows now, for the compass button. */
    onHeadingChange: (Double) -> Unit = {},
    onSelect: (CameraSelection?) -> Unit,
    /**
     * How many camera marks (lone pins + cluster bubbles) are drawn in the
     * viewport right now, counted from what MapLibre says it rendered. The
     * "N cameras in view" pill says this beside the count when it differs.
     */
    onDotsDrawn: (Int) -> Unit = {},
    /**
     * Reports a map or source failure, or null when healthy.
     *
     * A failed source renders nothing, which is visually identical to "there
     * are no cameras here" - and that is the single most dangerous thing this
     * app can show. The invalid-GeoJSON bug did exactly that: every per-kind
     * source was rejected and the map looked clean and empty. It must say so
     * instead.
     */
    onSourceError: (String?) -> Unit,
    /**
     * The visible rectangle, published on every camera idle.
     *
     * Without this the "in view" count, the clusters and needsSave were all
     * computed from whatever the OLD map last reported - so with the new map
     * showing, the pill described a viewport nobody was looking at.
     */
    onBounds: (MapBounds) -> Unit,
    onCamera: (MapCameraPosition) -> Unit,
    /** Which places to draw. Null draws none (tests). */
    places: PlacesOnMap? = null,
    /** A tapped place pin. */
    onPlace: (PlacesIndex.Place) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val night = LocalNightMode.current.enabled

    // Before ANY MapView exists. With ACCESS_NETWORK_STATE present in this app
    // the library would not crash, but the point is that it must never ask the
    // network a question in the first place.
    val mapView = remember {
        MapLibre.getInstance(context)
        MapLibre.setConnected(false)
        MapView(context).apply {
            // What MapLibre shows BEFORE a style has loaded, and between a
            // style being discarded and the next one being ready. The default
            // is near-white, which is a full-screen white flash on every launch
            // and on every day/night swap - on a dark-adapted eye that is the
            // single worst frame the app can draw, and it lands exactly when
            // the user has just asked for less light.
            //
            // Black, not the night basemap's colour: it is also what shows
            // behind a DAY style while that loads, and black reads as "not
            // drawn yet" in both modes rather than as a wrong-coloured map.
            setBackgroundColor(AndroidColor.BLACK)
        }
    }

    var libreMap by remember { mutableStateOf<MapLibreMap?>(null) }

    // Session-only: has the map been centred on a fix, has the user moved
    // it, is a Locate tap waiting for a fix. See MapStartRule.
    var startState by remember {
        mutableStateOf(MapStartRule.State(hasFix = false, centredOnce = false, userMoved = false, locatePending = false))
    }
    var styleRef by remember { mutableStateOf<Style?>(null) }

    // The heading the map is turned to right now (0 = north up). Session
    // state: a fresh open starts north-up and turns on the first moving fix.
    var heading by remember { mutableStateOf(0.0) }
    // The zoom the user means (MapLibre scale); null until the first move.
    // See DriveCamera "zoom". Set by the first move, + / -, and a pinch.
    var intendedZoom by remember { mutableStateOf<Double?>(null) }
    // The fix the location button has just moved to, so the follow effect does not move twice.
    var movedForFix by remember { mutableStateOf<Location?>(null) }
    // The previous fix seen (following or not), for a course when the fix carries no bearing.
    var lastSeenFix by remember { mutableStateOf<Location?>(null) }
    var lastCourse by remember { mutableStateOf<DriveCamera.Course?>(null) }
    val followNow by rememberUpdatedState(follow)
    val headingUpNow by rememberUpdatedState(headingUp)

    /**
     * The dataset the sources on the map were actually built from.
     *
     * Row indices in the feature properties are indices INTO THIS, so a tap
     * must resolve against the very same dataset the sources carry - not
     * against whatever the composable was last passed.
     *
     * It is a State rather than a captured value because the click listener
     * is registered ONCE, when the map is created. Capturing the `index`
     * parameter there froze it at that instant: if the dataset had not
     * downloaded yet the listener held null forever and every tap did
     * nothing, and after a refresh it held the OLD index, so row numbers from
     * the new sources were read against the old dataset - silently returning
     * the wrong camera.
     *
     * Set in the same breath as the source data below, so the two cannot
     * drift apart.
     */
    val sourceIndex = remember { mutableStateOf<CameraIndex?>(null) }

    // The places the pins were built from, by key, for the same reason: a tap
    // must resolve against what is drawn. And a counter that moves each time
    // the camera comes to rest, which is when the pins are looked up again.
    val drawnPlaces = remember { mutableStateOf<Map<String, PlacesIndex.Place>>(emptyMap()) }
    var cameraRests by remember { mutableStateOf(0) }
    val placesNow by rememberUpdatedState(places)
    val onPlaceNow by rememberUpdatedState(onPlace)

    // (The per-second fps readout that lived here is gone with the test
    // line it fed: a one-second timer formatting a string for nothing is
    // exactly the kind of idle work item 3 is about.)

    // ---- full lifecycle --------------------------------------------------
    //
    // MapLibre needs every one of these. osmdroid tolerated fewer, which is
    // why this is written out rather than copied from the old map: a missed
    // onStop leaks the renderer thread, and a missed onDestroy leaks the
    // native map.
    DisposableEffect(lifecycleOwner, mapView) {
        mapView.onCreate(null)
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> {
                    // The app is going to the background: this is when the
                    // position is remembered (on this phone only).
                    libreMap?.let { rememberPosition(context, it) }
                    mapView.onPause()
                }
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        // The dot count is read from what was RENDERED, and the camera-idle
        // listener fires before the tiles have landed - so a freshly opened
        // map said "6 cameras in view" with no dot count while four marks were
        // on screen, and idle never fired again. DidBecomeIdle fires once the
        // renderer has nothing left to draw: tiles in, sources parsed. Count
        // then too. Cheap: one rendered-features query per idle.
        val idleListener = MapView.OnDidBecomeIdleListener {
            libreMap?.let { map -> onDotsDrawn(countDrawnDots(map)) }
        }
        mapView.addOnDidBecomeIdleListener(idleListener)
        val failureListener = MapView.OnDidFailLoadingMapListener { reason ->
            onSourceError(reason ?: "map failed to load")
        }
        mapView.addOnDidFailLoadingMapListener(failureListener)
        onDispose {
            // The map is closing (tab switch, style swap, release): remember where it was.
            libreMap?.let { rememberPosition(context, it) }
            lifecycleOwner.lifecycle.removeObserver(observer)
            mapView.removeOnDidBecomeIdleListener(idleListener)
            mapView.removeOnDidFailLoadingMapListener(failureListener)
            mapView.onPause()
            mapView.onStop()
            mapView.onDestroy()
        }
    }

    AndroidView(
        factory = {
            mapView.getMapAsync { map ->
                libreMap = map
                // startCamera.zoom is on the OSMDROID scale, like every zoom
                // value that crosses this boundary. Convert on the way in.
                val density = context.resources.displayMetrics.density
                // Where to open before any fix: the position handed over
                // from the other map, else the one remembered on this phone
                // from last time, else the US. See MapStartRule.
                val start = MapStartRule.startPosition(startCamera, MapStartRule.remembered(context))
                map.cameraPosition = CameraPosition.Builder()
                    .target(
                        LatLng(
                            start?.latitude ?: NewMap.US_CENTRE_LAT,
                            start?.longitude ?: NewMap.US_CENTRE_LON,
                        ),
                    )
                    .zoom(
                        MapZoomScale.libreFromOsm(
                            start?.zoom ?: Tuning.INITIAL_ZOOM,
                            density,
                        ),
                    )
                    .build()
                // A handed-over position means the user already had this
                // place on the other map; do not pull them off it on the
                // first fix.
                if (startCamera != null) startState = startState.copy(centredOnce = true)

                // The user's own gestures mark the map as "moved", after
                // which no fix may move it. API-driven moves (our own
                // animateCamera) do not count.
                var gestureInFlight = false
                map.addOnCameraMoveStartedListener { reason ->
                    if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) {
                        startState = startState.copy(userMoved = true)
                        gestureInFlight = true
                        // A drag is the user taking the map: stop following.
                        if (followNow.following) onFollowChange(DriveCamera.onUserMoved(followNow))
                    }
                }
                // A pinch sets the intended zoom to wherever the fingers left it.
                map.addOnCameraIdleListener {
                    if (gestureInFlight) {
                        gestureInFlight = false
                        intendedZoom = map.cameraPosition.zoom
                    }
                }

                // No logo and no attribution button on the map: they sat on
                // camera bubbles. The credit line under the map carries the
                // same names, always visible.
                map.uiSettings.isLogoEnabled = false
                map.uiSettings.isAttributionEnabled = false
                map.uiSettings.isCompassEnabled = false

                // ROTATION AND TILT OFF, so the published rectangle is the
                // truth.
                //
                // MapLibre's visibleRegion.latLngBounds is an AXIS-ALIGNED box.
                // On a rotated map that box is drawn around the rotated
                // viewport quad, so it covers corners the user cannot see and
                // the "in view" count silently over-reports - worse with tilt,
                // where the far edge runs to the horizon. osmdroid does not
                // rotate either, so switching this off also keeps the two maps
                // describing the same thing.
                //
                // Pinch-zoom is unaffected: scaling keeps the viewport
                // axis-aligned, and publishing on idle means the rectangle is
                // read after the gesture settles rather than mid-pinch.
                map.uiSettings.isRotateGesturesEnabled = false
                map.uiSettings.isTiltGesturesEnabled = false
                // Same centre shift as the old map: the camera's target is
                // measured inside this padding, so a recentre lands the dot
                // left of the locate / zoom column, never under it.
                map.setPadding(0, 0, (MapControlLayout.CONTROL_COLUMN_DP * density).toInt(), 0)

                // Publish the viewport whenever it settles. Idle rather than
                // every frame: the count is quantised by zoom step anyway, and
                // recomputing over 198k points mid-pinch would be wasted work.
                fun publish() {
                    // ignorePadding = true: the padded strip (under the control
                    // column, above the arrow) is still on screen, and what is
                    // on screen is what "in view" means.
                    val visible = map.projection.getVisibleRegion(true)
                    val region = visible.latLngBounds
                    val position = map.cameraPosition
                    val osmZoom = MapZoomScale.osmFromLibre(position.zoom, density)
                    // Turned map: the box is bigger than the screen, so hand
                    // over the real corners as well.
                    val fl = visible.farLeft; val fr = visible.farRight; val nr = visible.nearRight; val nl = visible.nearLeft
                    val quad = if (DriveCamera.normalize(position.bearing) != 0.0 && fl != null && fr != null && nr != null && nl != null) {
                        ViewQuad.of(
                            fl.latitude to fl.longitude,
                            fr.latitude to fr.longitude,
                            nr.latitude to nr.longitude,
                            nl.latitude to nl.longitude,
                        )
                    } else {
                        null
                    }
                    onHeadingChange(DriveCamera.normalize(position.bearing))
                    onBounds(
                        MapBounds(
                            south = region.latitudeSouth,
                            north = region.latitudeNorth,
                            west = region.longitudeWest,
                            east = region.longitudeEast,
                            zoom = osmZoom,
                            quad = quad,
                        ),
                    )
                    onCamera(
                        MapCameraPosition(
                            latitude = position.target?.latitude ?: NewMap.US_CENTRE_LAT,
                            longitude = position.target?.longitude ?: NewMap.US_CENTRE_LON,
                            zoom = osmZoom,
                        ),
                    )
                }
                map.addOnCameraIdleListener {
                    publish()
                    cameraRests++
                    onDotsDrawn(countDrawnDots(map))
                    // No disk write here: while following, idle fires every
                    // couple of seconds for half an hour. The position is
                    // saved when the map goes away or the app goes to the
                    // background - see the lifecycle observer.
                }
                // Once at startup: an idle listener does not fire until the
                // camera actually moves, so without this the first viewport is
                // never reported and the pill stays blank until the user pans.
                publish()
                // The style is NOT loaded here any more. It is loaded by the
                // effect below, keyed on night mode, so the first load and
                // every later swap go down exactly one code path - see the
                // comment there for why that matters.
                val slopPx = NewMap.TAP_SLOP_DP * context.resources.displayMetrics.density
                map.addOnMapClickListener { point ->
                    val screen = map.projection.toScreenLocation(point)
                    // Read at TAP time, not at registration time.
                    val hit = cameraAt(map, screen, slopPx, sourceIndex.value)
                    // A single camera wins over a place, and a place wins over
                    // a bubble, which is only a region.
                    if (hit !is Tapped.Single) {
                        val place = PlacesPins.placeAt(map, screen, slopPx, drawnPlaces.value)
                        if (place != null) {
                            if (followNow.following) onFollowChange(DriveCamera.onUserMoved(followNow))
                            onSelect(null)
                            onPlaceNow(place)
                            return@addOnMapClickListener true
                        }
                    }
                    // A tap on empty map puts away the one place sent here.
                    if (hit == null) placesNow?.picked = null
                    // A tap on a camera or a bubble is the user looking at
                    // something else: stop following.
                    if (hit != null && followNow.following) onFollowChange(DriveCamera.onUserMoved(followNow))
                    when (hit) {
                        is Tapped.Single -> onSelect(hit.selection)
                        is Tapped.Cluster -> {
                            // A cluster is a region, not a camera: zoom into
                            // it rather than pretending to describe one of
                            // the cameras inside. Same behaviour as the old
                            // map's CLUSTER_TAP_ZOOM_STEP.
                            onSelect(null)
                            map.animateCamera(
                                CameraUpdateFactory.newLatLngZoom(
                                    point,
                                    map.cameraPosition.zoom + Tuning.CLUSTER_TAP_ZOOM_STEP,
                                ),
                            )
                        }
                        null -> onSelect(null)
                    }
                    true
                }
            }
            mapView
        },
        modifier = modifier,
    )

    // ---- the basemap style, day or night --------------------------------
    //
    // ONE path for the first load and for every swap. Loading the style in the
    // map factory and swapping it somewhere else would be two code paths that
    // have to agree about what gets re-added afterwards, and the second one is
    // where everything goes missing: a MapLibre style swap discards EVERY
    // source and layer the app added - all seven camera sources, the combined
    // source, the cluster and point layers, the accuracy ring, the location
    // dot and the saved-tile raster. Nothing survives it.
    //
    // What makes that safe here is that all of those are added by effects keyed
    // on `styleRef`, so publishing a new style re-runs every one of them. The
    // ordering is deliberate:
    //
    //  1. styleRef = null, so an effect mid-flight sees the style it captured
    //     is no longer current and drops its results rather than writing them
    //     into a style that is being torn down.
    //  2. the raster is re-added inside the load callback, before publication,
    //     because the layers the app inserts are positioned relative to the
    //     style's OWN layers and those only exist once it has loaded.
    //  3. styleRef = style last. That single assignment is what re-adds the
    //     cameras, the filters, the dot and the ring.
    //
    // `sourceIndex` is republished by the camera effect in the same breath as
    // the data, so a tap after a swap can never read row numbers against a
    // dataset the new sources were not built from.
    LaunchedEffect(libreMap, night) {
        val map = libreMap ?: return@LaunchedEffect
        styleRef = null
        map.setStyle(Style.Builder().fromUri(NewMap.styleUri(night))) { style ->
            addSavedAreaRaster(style, context.filesDir, night)
            // Added in both modes and switched off in day, rather than added
            // only at night: a style swap would otherwise have to remember to
            // create it, and a missing layer is harder to notice than an
            // invisible one.
            addSavedAreaNightTint(style)
            // Downloaded state maps go in here, before publication, for the
            // same reason the raster does: they are positioned relative to the
            // tint layer, which only exists once the style has loaded.
            stateMaps?.let { maps -> StateMapLayers.sync(style, maps.store, night) { maps.mapFailedToOpen(it) } }
            styleRef = style
        }
    }

    // A newly downloaded or deleted state map has to appear or vanish without
    // restarting the app. sync() is idempotent per style, so re-running it on
    // the revision bump only adds or removes the state that changed.
    LaunchedEffect(styleRef, stateMaps?.installedRevision, night) {
        val style = styleRef ?: return@LaunchedEffect
        val maps = stateMaps ?: return@LaunchedEffect
        StateMapLayers.sync(style, maps.store, night) { maps.mapFailedToOpen(it) }
    }

    // ---- the user's own position ---------------------------------------
    //
    // Our own layer, fed by the shared location. Deliberately NOT
    // LocationComponent: its default engine pulls in Play Services location,
    // which this app does not ship and must not start shipping for a dot.
    LaunchedEffect(styleRef, userLocation, fixAgeMs, night, lastCourse) {
        val style = styleRef ?: return@LaunchedEffect
        val json = meGeoJson(userLocation, lastCourse)
        val source = style.getSource(NewMap.ME_SOURCE) as? GeoJsonSource
        if (source == null) {
            style.addSource(GeoJsonSource(NewMap.ME_SOURCE, json))
            // Accuracy ring first, dot on top, both ABOVE the cameras so the
            // user can always find themselves in a field of pins.
            style.addLayerBelow(
                FillLayer(NewMap.ME_ACCURACY_LAYER, NewMap.ME_SOURCE).withProperties(
                    PropertyFactory.fillColor(NewMap.ME_LIVE),
                    PropertyFactory.fillOpacity(0.16f),
                ).withFilter(Expression.eq(Expression.get("ring"), Expression.literal(true))),
                NewMap.PLACES_LAYER,
            )
            style.addLayerBelow(
                CircleLayer(NewMap.ME_DOT_LAYER, NewMap.ME_SOURCE).withProperties(
                    PropertyFactory.circleColor(NewMap.ME_LIVE),
                    PropertyFactory.circleRadius(Tuning.LOCATION_DOT_RADIUS_DP),
                    // A white ring on a night map is the brightest pixel on
                    // the screen, and it is around the one thing the user
                    // already knows the position of.
                    PropertyFactory.circleStrokeColor(
                        if (night) "#2A1013" else "#FFFFFF",
                    ),
                    PropertyFactory.circleStrokeWidth(Tuning.LOCATION_DOT_OUTLINE_DP),
                ).withFilter(Expression.all(Expression.not(Expression.has("ring")), Expression.neq(Expression.get("moving"), true))),
                NewMap.PLACES_LAYER,
            )
            // The arrow: same point, shown only while moving with a course
            // (the dot is hidden then). icon-rotate is the GPS bearing and
            // the alignment is MAP, so it turns with the map - straight up
            // while heading-up, pointing the way you are going when north-up.
            style.addImage(NewMap.ME_ARROW_IMAGE, meArrowBitmap(context.resources.displayMetrics.density, android.graphics.Color.parseColor(if (night) NewMap.ME_LIVE_NIGHT else NewMap.ME_LIVE)))
            style.addLayerBelow(
                SymbolLayer(NewMap.ME_ARROW_LAYER, NewMap.ME_SOURCE).withProperties(
                    PropertyFactory.iconImage(NewMap.ME_ARROW_IMAGE),
                    PropertyFactory.iconRotate(Expression.toNumber(Expression.get("bearing"))),
                    PropertyFactory.iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
                    PropertyFactory.iconAllowOverlap(true),
                    PropertyFactory.iconIgnorePlacement(true),
                    PropertyFactory.iconOpacity(if (night) NewMap.NIGHT_PIN_OPACITY else 1f),
                ).withFilter(Expression.all(Expression.not(Expression.has("ring")), Expression.eq(Expression.get("moving"), true))),
                NewMap.PLACES_LAYER,
            )
            // Placement runs in layer order, so the claim must sit BELOW
            // every label layer that should avoid the dot: the state
            // towns/roads (if a state is loaded already) as well as the
            // national places. Below the first state label if there is one.
            val firstLabel = style.layers.firstOrNull { it.id.endsWith("-road-label") || it.id.endsWith("-place") }?.id
                ?: NewMap.PLACES_LAYER
            style.addLayerBelow(
                SymbolLayer(NewMap.ME_CLAIM_LAYER, NewMap.ME_SOURCE).withProperties(
                    PropertyFactory.textField(" "),
                    PropertyFactory.textFont(arrayOf("Noto Sans Regular")),
                    // Big enough that its box covers the dot and its ring.
                    PropertyFactory.textSize(Tuning.LOCATION_DOT_RADIUS_DP * 2.6f),
                    PropertyFactory.textOpacity(0f),
                    PropertyFactory.textAllowOverlap(true),
                    PropertyFactory.textIgnorePlacement(false),
                ).withFilter(Expression.not(Expression.has("ring"))),
                firstLabel,
            )
        } else {
            source.setGeoJson(json)
        }
        // A stale fix must LOOK stale. Grey, not blue: the dot is the single
        // most trusted thing on the screen, and a confident blue dot on a
        // position the phone stopped updating is a lie told in colour.
        val stale = fixAgeMs != null && fixAgeMs > Tuning.FIX_STALE_AFTER_MS
        val tint = when {
            night && stale -> NewMap.ME_STALE_NIGHT
            night -> NewMap.ME_LIVE_NIGHT
            stale -> NewMap.ME_STALE
            else -> NewMap.ME_LIVE
        }
        // The stale/live distinction is kept at night, not flattened: a
        // confident dot on a position the phone stopped updating is a lie told
        // in colour, and it is still a lie in red.
        (style.getLayer(NewMap.ME_DOT_LAYER) as? CircleLayer)?.setProperties(
            PropertyFactory.circleColor(tint),
            PropertyFactory.circleOpacity(if (night) NewMap.NIGHT_PIN_OPACITY else 1f),
        )
        // A stale fix is never followed and must not look like a live one:
        // the arrow gives way to the (grey) dot.
        (style.getLayer(NewMap.ME_ARROW_LAYER) as? SymbolLayer)?.setProperties(
            PropertyFactory.visibility(if (stale) Property.NONE else Property.VISIBLE),
        )
        (style.getLayer(NewMap.ME_DOT_LAYER) as? CircleLayer)?.setFilter(
            if (stale) Expression.not(Expression.has("ring"))
            else Expression.all(Expression.not(Expression.has("ring")), Expression.neq(Expression.get("moving"), true)),
        )
        (style.getLayer(NewMap.ME_ACCURACY_LAYER) as? FillLayer)
            ?.setProperties(PropertyFactory.fillColor(tint))
    }

    /**
     * One eased move to the fix. Zoom: street zoom the first time (or when
     * the location button was tapped), the current zoom after that. Bearing:
     * whatever [DriveCamera.headingFor] says, turned the short way round.
     * While heading-up the camera target sits in the lower third (top
     * padding), so the road ahead fills the screen; north-up keeps the dot
     * in the middle. The right padding keeps it clear of the buttons either way.
     */
    // The course is worked out on EVERY fix, following or not, so the
    // arrow keeps turning (and turns back into a dot when you stop) after a
    // drag. A repeated fix - same position and time - is not a new sample:
    // it keeps the course it had, rather than reading "no movement" from
    // itself and dropping the arrow.
    LaunchedEffect(userLocation) {
        val fix = userLocation ?: return@LaunchedEffect
        val prev = lastSeenFix
        if (prev != null && prev.time == fix.time && prev.latitude == fix.latitude && prev.longitude == fix.longitude) return@LaunchedEffect
        lastCourse = DriveCamera.courseFrom(
            prev?.latitude, prev?.longitude, prev?.time,
            fix.latitude, fix.longitude, fix.time,
            speedMps = if (fix.hasSpeed()) fix.speed else 0f,
            bearingDeg = if (fix.hasBearing()) fix.bearing else null,
            hasBearing = fix.hasBearing(),
            bearingAccuracyDeg = if (fix.hasBearingAccuracy()) fix.bearingAccuracyDegrees else null,
        )
        lastSeenFix = fix
    }

    fun moveTo(map: MapLibreMap, fix: Location, firstTime: Boolean) {
        val density = context.resources.displayMetrics.density
        val course = lastCourse ?: DriveCamera.Course(if (fix.hasSpeed()) fix.speed else 0f, null, false)
        val wanted = DriveCamera.headingFor(course, headingUpNow, heading)
        heading = wanted
        // Debug builds only, and only when the tester has created the flag
        // file: one line per move, so a drive can be checked after the fact.
        if (BuildConfig.DEBUG) {
            val flag = java.io.File(context.filesDir, "debug-follow")
            if (flag.exists()) {
                runCatching {
                    java.io.File(context.filesDir, "debug-follow.log").appendText(
                        "%d t=%d spd=%.1f hasSpd=%b brg=%s hasBrg=%b | course spd=%.1f brg=%s has=%b | headingUp=%b held->%.0f camBrg=%.0f first=%b\n".format(
                            System.currentTimeMillis() / 1000, fix.time / 1000, fix.speed, fix.hasSpeed(), fix.bearing, fix.hasBearing(),
                            course.speedMps, course.bearingDeg, course.hasBearing, headingUpNow, wanted, map.cameraPosition.bearing, firstTime,
                        ),
                    )
                }
            }
        }
        val right = (MapControlLayout.CONTROL_COLUMN_DP * density).toInt()
        val top = if (headingUpNow) (mapView.height * DriveCamera.HEADING_UP_TOP_PADDING).toInt() else 0
        map.setPadding(0, top, right, 0)
        // Never the camera's current zoom: that is whatever a half-finished
        // animation reads. The first move sets the intended zoom; later
        // moves ease to it, so two fixes 300 ms apart cannot freeze it.
        val zoom = if (firstTime || intendedZoom == null) DriveCamera.firstZoom(density).also { intendedZoom = it } else intendedZoom!!
        map.easeCamera(
            CameraUpdateFactory.newCameraPosition(
                CameraPosition.Builder()
                    .target(LatLng(fix.latitude, fix.longitude))
                    .zoom(zoom)
                    .bearing(DriveCamera.easeTargetBearing(map.cameraPosition.bearing, wanted))
                    .tilt(0.0)
                    .build(),
            ),
            DriveCamera.EASE_MS,
        )
        startState = startState.copy(centredOnce = true, locatePending = false)
    }

    // The location button: follow again and go there now. With no fix yet,
    // remember that it was asked for; the follow effect below goes there
    // when the fix arrives.
    LaunchedEffect(locateRequest) {
        if (locateRequest == 0) return@LaunchedEffect
        val fix = userLocation
        val map = libreMap
        if (fix == null || map == null || styleRef == null) {
            // No fix / map yet: the follow effect goes there when they exist.
            startState = startState.copy(locatePending = true)
            onFollowChange(DriveCamera.onLocateTap(followNow))
            return@LaunchedEffect
        }
        // ONE move. The follow effect also re-runs when follow.following
        // flips to true; movedForFix tells it this fix is already done.
        moveTo(map, fix, firstTime = true)
        movedForFix = fix
        onFollowChange(DriveCamera.onLocateTap(followNow))
    }

    // FOLLOWING. Every fresh fix moves the camera while following is on;
    // never a stale one, and never after the user dragged (following is off
    // then, until the button). The first move is at street zoom, like the
    // old map's runOnFirstFix; later moves keep the zoom the user chose.
    // Keyed on styleRef too: a camera move started before the style has
    // loaded is lost when the style lands (seen on the emulator - following
    // on, map still on the US), so the first move waits for the style.
    LaunchedEffect(userLocation, libreMap, styleRef, follow.following, headingUp) {
        val fix = userLocation ?: return@LaunchedEffect
        val map = libreMap ?: return@LaunchedEffect
        if (styleRef == null) return@LaunchedEffect
        // The location button already moved for this very fix.
        if (movedForFix === fix && !startState.locatePending) return@LaunchedEffect
        val firstTime = startState.locatePending || !startState.centredOnce
        // The FIRST centre uses the last known fix even if it is old - that
        // is where the user was, and the old map opened there too. After
        // that, only a fresh fix may move the map (DriveCamera.mayMove).
        val age = if (firstTime) 0L else (fixAgeMs ?: 0L)
        if (!DriveCamera.mayMove(follow, age, Tuning.FIX_STALE_AFTER_MS)) return@LaunchedEffect
        moveTo(map, fix, firstTime)
    }

    // North-up chosen while turned: ease back to 0 and drop the top padding
    // (the dot returns to the middle) without waiting for the next fix.
    LaunchedEffect(headingUp, libreMap) {
        val map = libreMap ?: return@LaunchedEffect
        if (!headingUp && heading != 0.0) {
            heading = 0.0
            val density = context.resources.displayMetrics.density
            map.setPadding(0, 0, (MapControlLayout.CONTROL_COLUMN_DP * density).toInt(), 0)
            map.easeCamera(CameraUpdateFactory.bearingTo(DriveCamera.easeTargetBearing(map.cameraPosition.bearing, 0.0)), DriveCamera.EASE_MS)
        }
    }

    // Compose zoom buttons drive this map while it is the one showing.
    DisposableEffect(libreMap, zoomControls) {
        val map = libreMap
        if (map != null) {
            // + and - zoom around the camera target - the dot, while
            // following - and do NOT stop following (DriveCamera.onZoomButton).
            // They go through animateCamera (REASON_API_ANIMATION), so the
            // gesture listener never sees them either.
            zoomControls.zoomIn = {
                val z = DriveCamera.zoomStep(intendedZoom ?: map.cameraPosition.zoom, inward = true, max = map.maxZoomLevel)
                intendedZoom = z
                map.animateCamera(CameraUpdateFactory.zoomTo(z))
            }
            zoomControls.zoomOut = {
                val z = DriveCamera.zoomStep(intendedZoom ?: map.cameraPosition.zoom, inward = false, min = map.minZoomLevel)
                intendedZoom = z
                map.animateCamera(CameraUpdateFactory.zoomTo(z))
            }
            // "Show on map" from the Places panel. Following stops first, and
            // the first-fix centring counts as done, so the next fix cannot
            // pull the map back off the place.
            zoomControls.moveTo = { latitude, longitude ->
                onFollowChange(DriveCamera.onUserMoved(followNow))
                startState = startState.copy(centredOnce = true, locatePending = false)
                val density = context.resources.displayMetrics.density
                val z = DriveCamera.firstZoom(density)
                intendedZoom = z
                map.setPadding(0, 0, (MapControlLayout.CONTROL_COLUMN_DP * density).toInt(), 0)
                map.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(latitude, longitude), z))
            }
            // Open out (or in) just far enough to hold every one of these.
            zoomControls.fit = fit@{ points ->
                if (points.size < 2) return@fit
                onFollowChange(DriveCamera.onUserMoved(followNow))
                startState = startState.copy(centredOnce = true, locatePending = false)
                val density = context.resources.displayMetrics.density
                map.setPadding(0, 0, (MapControlLayout.CONTROL_COLUMN_DP * density).toInt(), 0)
                val box = LatLngBounds.Builder()
                for ((latitude, longitude) in points) box.include(LatLng(latitude, longitude))
                // Clear of the button on each side and of the pill at the top.
                val side = (48f * density).toInt()
                val top = (72f * density).toInt()
                val wanted = map.getCameraForLatLngBounds(box.build(), intArrayOf(side, top, side, side))
                    ?: return@fit
                val at = wanted.target ?: return@fit
                val z = minOf(wanted.zoom, DriveCamera.firstZoom(density))
                intendedZoom = z
                map.animateCamera(CameraUpdateFactory.newLatLngZoom(at, z))
            }
        }
        onDispose {
            // Cleared so a stale lambda cannot drive a destroyed map after a
            // switch back to osmdroid.
            zoomControls.zoomIn = null
            zoomControls.zoomOut = null
            zoomControls.moveTo = null
            zoomControls.fit = null
        }
    }

    // Camera layers land once the style and the dataset are both ready.
    //
    // buildGeoJson walks 198k points and concatenates several megabytes of
    // text. On the main thread that is a visible freeze - the map is up, the
    // user is already panning, and the UI simply stops. The text is built on
    // Dispatchers.Default and only the (fast) source and layer registration
    // returns to the main thread, which is where MapLibre requires it.
    LaunchedEffect(styleRef, index) {
        val style = styleRef ?: return@LaunchedEffect
        val data = index ?: return@LaunchedEffect
        // NOTE: no early return when the sources already exist.
        //
        // That early return meant a dataset that arrived or refreshed AFTER
        // the sources were first built never reached the map at all - the
        // user pulled a fresh camera list and the map kept drawing the old
        // one, with no indication anything was stale.
        val built = withContext(Dispatchers.Default) { buildGeoJson(data) }
        // Structural check before anything is handed to MapLibre. A source it
        // rejects draws nothing and looks exactly like an empty area, so the
        // failure is caught here where it can still be reported.
        val broken = (built.first.entries.map { it.key.name to it.value } +
            listOf("national" to built.second))
            .firstOrNull { !looksLikeFeatureCollection(it.second) }
        if (broken != null) {
            onSourceError("camera layer ${broken.first} failed to build")
            return@LaunchedEffect
        }
        // The style can be torn down while the build was running.
        if (styleRef !== style) return@LaunchedEffect

        if (style.getSource(NewMap.ALL_SOURCE) == null) {
            addCameraLayers(style, built.first, built.second)
        } else {
            // Already on the map: REPLACE the data rather than skipping. The
            // layers, filters and ordering all stay exactly as they are.
            for (kind in CameraKind.entries) {
                (style.getSource(NewMap.sourceId(kind)) as? GeoJsonSource)
                    ?.setGeoJson(built.first.getValue(kind))
            }
            (style.getSource(NewMap.ALL_SOURCE) as? GeoJsonSource)
                ?.setGeoJson(built.second)
        }
        // Published together with the data, so a tap can never read row
        // numbers against a dataset the sources were not built from.
        sourceIndex.value = data
        applyFilters(style, enabled)
        applyNightDimming(style, night)
    }

    // Place pins: the kinds switched on, inside the visible box, plus the one
    // sent here by "Show on map". Looked up off the main thread, and only when
    // the camera has come to rest or the choice has changed.
    LaunchedEffect(styleRef, libreMap, places?.shown, places?.picked, cameraRests, night) {
        val style = styleRef ?: return@LaunchedEffect
        val map = libreMap ?: return@LaunchedEffect
        val wanted = places ?: return@LaunchedEffect
        val shown = wanted.shown
        val picked = wanted.picked
        val zoom = map.cameraPosition.zoom
        val box = map.projection.visibleRegion.latLngBounds
        var inView = 0
        val built = withContext(Dispatchers.Default) {
            if (shown.isNotEmpty()) PlacesIndex.ensureLoaded(context)
            inView = shown.sumOf {
                PlacesIndex.countInBounds(it, box.latitudeSouth, box.longitudeWest, box.latitudeNorth, box.longitudeEast)
            }
            val found = if (PlacesPinRules.tooMany(inView, zoom)) {
                emptyList()
            } else {
                val limit = PlacesPinRules.limitPerKind(shown.size, inView)
                shown.flatMap {
                    PlacesIndex.inBounds(it, box.latitudeSouth, box.longitudeWest, box.latitudeNorth, box.longitudeEast, limit)
                }
            }
            val all = PlacesPinRules.merge(picked, found)
            all to PlacesPinRules.geoJson(all, picked)
        }
        // The style can be torn down while the lookup was running.
        if (styleRef !== style) return@LaunchedEffect
        wanted.hint = PlacesPinRules.hintFor(shown, inView, zoom)
        // Nothing to draw and nothing drawn yet: leave the style alone.
        if (built.first.isEmpty() && style.getSource(PlacesPins.SOURCE) == null) return@LaunchedEffect
        PlacesPins.draw(style, built.second, night, context.resources.displayMetrics.density)
        drawnPlaces.value = built.first
    }

    // Filters: visibility per kind, and the combined bubble's sum expression.
    //
    // Keyed on night as well, so the dimming is re-applied after a swap even if
    // the dataset has not changed - a style loaded while the camera data was
    // already in hand would otherwise come up at full brightness.
    LaunchedEffect(styleRef, enabled, index, night) {
        val style = styleRef ?: return@LaunchedEffect
        applyFilters(style, enabled)
        applyNightDimming(style, night)
        // A filter change redraws without moving the camera, so the idle
        // listener never fires; count the marks again once the new frame has
        // rendered, or the pill would keep the old dot count.
        libreMap?.let { map ->
            withFrameNanos { }
            withFrameNanos { }
            onDotsDrawn(countDrawnDots(map))
        }
    }

    // A newly saved area has to appear without restarting the app.
    LaunchedEffect(styleRef, savedRevision, night) {
        val style = styleRef ?: return@LaunchedEffect
        (style.getSource(NewMap.SAVED_SOURCE) as? RasterSource)?.let {
            // Raster tiles are keyed by path; MapLibre re-reads them when the
            // layer is toggled, which is cheaper than rebuilding the source.
            val layer = style.getLayer(NewMap.SAVED_RASTER_LAYER)
            layer?.setProperties(PropertyFactory.visibility("none"))
            layer?.setProperties(PropertyFactory.visibility("visible"))
            applyNightDimming(style, night)
        }
    }
}

/**
 * The user's existing saved areas, drawn as raster tiles.
 *
 * These are the PNG pyramids the osmdroid map already downloaded, at
 * `filesDir/map-tiles/{z}/{x}/{y}.png`. MapLibre cannot read them as vector
 * data, but it can read them as a raster source - which is what lets an
 * upgrade keep showing the areas somebody saved before the move instead of
 * silently losing them. Nothing is deleted or converted.
 */
private fun addSavedAreaRaster(style: Style, filesDir: File, night: Boolean) {
    if (style.getSource(NewMap.SAVED_SOURCE) != null) return
    val dir = File(filesDir, MapTiles.SAVED_DIR)
    val template = "file://${dir.absolutePath}/{z}/{x}/{y}${MapTiles.SAVED_EXT}"
    // TileSet is a Kotlin class, so these are properties - setScheme(...) is
    // only the JVM accessor name and does not resolve from Kotlin.
    val tileSet = TileSet("2.2.0", template).apply {
        scheme = "xyz"
        minZoom = MapTiles.SAVED_MIN_ZOOM.toFloat()
        maxZoom = MapTiles.SAVED_MAX_ZOOM.toFloat()
    }
    style.addSource(RasterSource(NewMap.SAVED_SOURCE, tileSet, 256))
    // Above the coarse overview, below the labels: a saved city covers the
    // rough base but never hides a place name.
    style.addLayerBelow(
        RasterLayer(NewMap.SAVED_RASTER_LAYER, NewMap.SAVED_SOURCE)
            .withProperties(*savedRasterNightProperties(night)),
        NewMap.PLACES_LAYER,
    )
}

/**
 * How the saved street tiles are drawn, day or night.
 *
 * These are ordinary OpenStreetMap PNGs - a bright paper-white basemap - and
 * they are the one thing on this map that is not drawn from the style. Left
 * alone at night they would punch a glaring white rectangle through a dark red
 * map, exactly over the area the user cares most about, which is the one place
 * they saved.
 *
 * Three properties rather than opacity alone: opacity fades the tiles toward
 * the background and keeps their internal contrast, brightness pulls the whole
 * range down, and saturation drags their blues and greens toward the red the
 * rest of the map is in. Dropping only the opacity leaves a pale grey haze
 * that still reads as "a light patch".
 */
private fun savedRasterNightProperties(night: Boolean): Array<PropertyValue<*>> = if (night) {
    arrayOf(
        PropertyFactory.rasterOpacity(NightRaster.OPACITY),
        PropertyFactory.rasterSaturation(NightRaster.SATURATION),
        // MIN ABOVE MAX, deliberately. MapLibre's raster shader evaluates
        // `out = min + in * (max - min)`, so a descending ramp INVERTS the
        // tile: paper-white land goes near-black and the dark road names baked
        // into the PNG come out light. That is what makes them readable at all
        // - and it is why the wash over the top only has to supply hue instead
        // of darkness, which is what was crushing the labels before.
        PropertyFactory.rasterBrightnessMin(NightRaster.BRIGHTNESS_MIN),
        PropertyFactory.rasterBrightnessMax(NightRaster.BRIGHTNESS_MAX),
    )
} else {
    // Identity. Day colours must not change, so every property set above is
    // explicitly returned to its default rather than left wherever night put
    // it - a half-restored raster is how a day map ends up subtly inverted.
    arrayOf(
        PropertyFactory.rasterOpacity(1.0f),
        PropertyFactory.rasterSaturation(0f),
        PropertyFactory.rasterBrightnessMin(0f),
        PropertyFactory.rasterBrightnessMax(1.0f),
    )
}

/**
 * Adds the dark red wash that gives the saved tiles their hue.
 *
 * ## Why a layer and not a property
 *
 * `rasterOpacity`, `rasterBrightnessMax` and `rasterSaturation` can only ever
 * REMOVE light, so the best they can do to white tiles is grey - which is
 * exactly what Charlie saw, a grey rectangle in a dark red map over the one
 * area he had saved. MapLibre 11.13.5 has no `raster-color` ramp to map
 * luminance onto a colour with, so the hue has to be composited over the top.
 *
 * ## Where it sits
 *
 * Directly above the saved raster, which puts it BELOW the camera pins, the
 * cluster bubbles, the count labels and the location dot - all of those are
 * inserted below the basemap's own label layer, which is above this. So the
 * wash tints the tiles and the basemap under them and touches nothing the app
 * draws on top.
 *
 * It does tint the basemap as well, which is a `BackgroundLayer`'s nature -
 * it covers the viewport. That is acceptable here and was checked: the night
 * basemap is already dark red, so the wash shifts it slightly without changing
 * what it is. Tinting the raster alone would need per-tile geometry the new
 * map does not have.
 */
private fun addSavedAreaNightTint(style: Style) {
    if (style.getLayer(NewMap.SAVED_TINT_LAYER) != null) return
    style.addLayerAbove(
        BackgroundLayer(NewMap.SAVED_TINT_LAYER).withProperties(
            PropertyFactory.backgroundColor(NightRaster.TINT_HEX),
            PropertyFactory.backgroundOpacity(0f),
            PropertyFactory.visibility("none"),
        ),
        NewMap.SAVED_RASTER_LAYER,
    )
}

/**
 * Dims the camera pins and their count labels at night.
 *
 * MapLibre draws these from colour literals the dataset's own palette fixes, so
 * the app-wide night filter never sees them - a surface renders outside the
 * view hierarchy's draw pass. Without this the pins stay at full brightness on
 * a dark red map: a field of bright blue and orange dots, which is both the
 * glare night mode exists to remove and a loss of the ordering the mode is
 * built on.
 *
 * Dimmed, not recoloured. The pin colours are what tell a plate reader from a
 * speed camera, and collapsing them to one red would take that away on the one
 * screen whose job is to show it.
 */
private fun applyNightDimming(style: Style, night: Boolean) {
    val opacity = if (night) NewMap.NIGHT_PIN_OPACITY else 1f
    for (id in NewMap.pinLayerIds()) {
        (style.getLayer(id) as? CircleLayer)?.setProperties(
            PropertyFactory.circleOpacity(opacity),
            PropertyFactory.circleStrokeOpacity(opacity),
        )
    }
    for (id in NewMap.countLayerIds()) {
        (style.getLayer(id) as? SymbolLayer)?.setProperties(
            PropertyFactory.textOpacity(opacity),
        )
    }
    (style.getLayer(NewMap.SAVED_RASTER_LAYER) as? RasterLayer)
        ?.setProperties(*savedRasterNightProperties(night))
    // The wash that actually makes the tiles RED. Without it the three raster
    // properties above can only ever reach grey, which is what they did.
    (style.getLayer(NewMap.SAVED_TINT_LAYER) as? BackgroundLayer)?.setProperties(
        PropertyFactory.backgroundColor(NightRaster.TINT_HEX),
        PropertyFactory.backgroundOpacity(if (night) NightRaster.TINT_OPACITY else 0f),
        PropertyFactory.visibility(if (night) "visible" else "none"),
    )
}

/**
 * Adds the national cell source, the per-kind camera sources, and every
 * camera layer. See [buildGeoJson] for why the national source holds cells
 * rather than cameras.
 *
 * Takes the already-built GeoJSON rather than the index: the building is the
 * slow part and belongs off the main thread, while this must run on it.
 */
private fun addCameraLayers(
    style: Style,
    perKind: Map<CameraKind, String>,
    nationalJson: String,
) {
    // ---- national source: cells, clustered to zoom 7 -----------------------
    //
    // clusterProperties sum each kind's cell counts, so a bubble can show the
    // total of only the ENABLED kinds without the source being rebuilt when a
    // filter changes. clusterMinPoints MUST be >= 2.
    //
    // With 1, native supercluster turns a lone point into a "cluster" of
    // num_points 1 whose id is (i << 5) + zoom + 1 - an index into the cluster
    // table, not into the point array. getTile then reads features[c.id] out
    // of bounds and the process segfaults. Reproduced at tile zoom 7 on the
    // real dataset. This is a crash, not a rendering artefact.
    val allOptions = GeoJsonOptions()
        .withCluster(true)
        .withClusterRadius(60)
        .withClusterMaxZoom(COMBINED_CLUSTER_MAX_ZOOM)
        .withClusterMinPoints(NewMap.COMBINED_CLUSTER_MIN_POINTS)
        .withMaxZoom(NewMap.NATIONAL_SOURCE_MAX_ZOOM)
    CameraKind.entries.forEach { kind ->
        allOptions.withClusterProperty(
            NewMap.clusterCountProperty(kind),
            Expression.literal("+"),
            Expression.toNumber(Expression.coalesce(Expression.get(NewMap.clusterCountProperty(kind)), Expression.literal(0))),
        )
    }
    style.addSource(GeoJsonSource(NewMap.ALL_SOURCE, nationalJson, allOptions))

    // One bubble per area (a supercluster cluster of cells).
    style.addLayerBelow(
        CircleLayer(NewMap.ALL_CLUSTER_LAYER, NewMap.ALL_SOURCE).withProperties(
            PropertyFactory.circleColor("#1F6FEB"),
            PropertyFactory.circleOpacity(0.78f),
            PropertyFactory.circleStrokeColor("#101418"),
            PropertyFactory.circleStrokeWidth(1.2f),
        ).apply { maxZoom = NewMap.COMBINED_MAX_ZOOM.toFloat() },
        NewMap.PLACES_LAYER,
    )
    style.addLayerBelow(
        SymbolLayer(NewMap.ALL_COUNT_LAYER, NewMap.ALL_SOURCE).withProperties(
            PropertyFactory.textFont(arrayOf("Noto Sans Regular")),
            PropertyFactory.textSize(12f),
            PropertyFactory.textColor("#FFFFFF"),
            // A halo in the bubble's own colour, so a place name drawn over
            // the bubble never blends with the number.
            PropertyFactory.textHaloColor("#1F6FEB"),
            PropertyFactory.textHaloWidth(1.4f),
            // allow-overlap: a count is never hidden by a bubble or a name.
            // ignore-placement FALSE: the count CLAIMS its box, so place
            // labels placed after it (they sit above in the layer order)
            // see it and step aside. With ignore-placement true the names
            // could not know the numbers were there and drew over them.
            PropertyFactory.textAllowOverlap(true),
            PropertyFactory.textIgnorePlacement(false),
        ).apply { maxZoom = NewMap.COMBINED_MAX_ZOOM.toFloat() },
        NewMap.PLACES_LAYER,
    )

    // A cell that no cluster reached but holds several cameras: a small
    // bubble with the count, so a group is never drawn as one pin. Its count
    // and size follow the enabled kinds, set in applyFilters.
    style.addLayerBelow(
        CircleLayer(NewMap.ALL_CELL_LAYER, NewMap.ALL_SOURCE).withProperties(
            PropertyFactory.circleColor("#1F6FEB"),
            PropertyFactory.circleOpacity(0.78f),
            PropertyFactory.circleStrokeColor("#101418"),
            PropertyFactory.circleStrokeWidth(1.2f),
        ).apply { maxZoom = NewMap.COMBINED_MAX_ZOOM.toFloat() },
        NewMap.PLACES_LAYER,
    )
    style.addLayerBelow(
        SymbolLayer(NewMap.ALL_CELL_COUNT_LAYER, NewMap.ALL_SOURCE).withProperties(
            PropertyFactory.textFont(arrayOf("Noto Sans Regular")),
            PropertyFactory.textSize(11f),
            PropertyFactory.textColor("#FFFFFF"),
            // A halo in the bubble's own colour, so a place name drawn over
            // the bubble never blends with the number.
            PropertyFactory.textHaloColor("#1F6FEB"),
            PropertyFactory.textHaloWidth(1.4f),
            // allow-overlap: a count is never hidden by a bubble or a name.
            // ignore-placement FALSE: the count CLAIMS its box, so place
            // labels placed after it (they sit above in the layer order)
            // see it and step aside. With ignore-placement true the names
            // could not know the numbers were there and drew over them.
            PropertyFactory.textAllowOverlap(true),
            PropertyFactory.textIgnorePlacement(false),
        ).apply { maxZoom = NewMap.COMBINED_MAX_ZOOM.toFloat() },
        NewMap.PLACES_LAYER,
    )

    // Lone cameras at national zoom: a cell of exactly one camera that no
    // cluster reached. Drawn as a pin in its kind's colour, tappable by row.
    // Filtered through `kind`, never through the sums - see lonePointFilter.
    style.addLayerBelow(
        CircleLayer(NewMap.ALL_POINT_LAYER, NewMap.ALL_SOURCE).withProperties(
            PropertyFactory.circleColor(kindColourExpression()),
            PropertyFactory.circleRadius(5.0f),
            PropertyFactory.circleStrokeColor("#0F172A"),
            PropertyFactory.circleStrokeWidth(1.4f),
        ).apply { maxZoom = NewMap.COMBINED_MAX_ZOOM.toFloat() },
        NewMap.PLACES_LAYER,
    )

    // ---- per-kind sources, ALPR last so plate readers stay on top --------
    val drawOrder = CameraKind.entries.filter { it != CameraKind.ALPR } + CameraKind.ALPR
    for (kind in drawOrder) {
        val source = NewMap.sourceId(kind)
        style.addSource(
            GeoJsonSource(
                source,
                perKind.getValue(kind),
                GeoJsonOptions()
                    .withCluster(true)
                    .withClusterRadius(48)
                    .withClusterMaxZoom(14)
                    .withClusterMinPoints(2)
                    // Tiles are never needed past the cluster ceiling plus a
                    // couple of levels of overzoom; the default of 18 kept
                    // more tile data than it drew.
                    .withMaxZoom(NewMap.SOURCE_MAX_ZOOM),
            ),
        )
        val colour = lensHex(kind)

        style.addLayerBelow(
            CircleLayer(NewMap.clusterLayer(kind), source).withProperties(
                PropertyFactory.circleColor(colour),
                PropertyFactory.circleOpacity(0.75f),
                PropertyFactory.circleRadius(
                    Expression.interpolate(
                        Expression.linear(), Expression.get("point_count"),
                        Expression.stop(2, 10f),
                        Expression.stop(50, 16f),
                        Expression.stop(500, 24f),
                    ),
                ),
                PropertyFactory.circleStrokeColor("#1A1A1A"),
                PropertyFactory.circleStrokeWidth(1.2f),
            ).withFilter(Expression.has("point_count"))
                .apply { minZoom = NewMap.COMBINED_MAX_ZOOM.toFloat() },
            NewMap.PLACES_LAYER,
        )
        style.addLayerBelow(
            SymbolLayer(NewMap.countLayer(kind), source).withProperties(
                PropertyFactory.textField(NewMap.countText(Expression.get("point_count"))),
                PropertyFactory.textFont(arrayOf("Noto Sans Regular")),
                PropertyFactory.textSize(11f),
                PropertyFactory.textColor("#101418"),
                PropertyFactory.textHaloColor(colour),
                PropertyFactory.textHaloWidth(1.2f),
                PropertyFactory.textAllowOverlap(true),
                // The count claims its box so a town name moves aside;
                // see the national count layer for the full note.
                PropertyFactory.textIgnorePlacement(false),
            ).withFilter(Expression.has("point_count"))
                .apply { minZoom = NewMap.COMBINED_MAX_ZOOM.toFloat() },
            NewMap.PLACES_LAYER,
        )
        style.addLayerBelow(
            CircleLayer(NewMap.pointLayer(kind), source).withProperties(
                PropertyFactory.circleColor(colour),
                PropertyFactory.circleRadius(5.0f),
                PropertyFactory.circleStrokeColor("#0F172A"),
                PropertyFactory.circleStrokeWidth(1.4f),
            ).withFilter(Expression.not(Expression.has("point_count")))
                .apply { minZoom = NewMap.COMBINED_MAX_ZOOM.toFloat() },
            NewMap.PLACES_LAYER,
        )
    }
}

private const val COMBINED_CLUSTER_MAX_ZOOM = 7

/**
 * Per-kind colour as a style expression, keyed off the `kind` property.
 *
 * Used by the lone-camera layer on the combined source, where one layer has to
 * paint seven different families.
 */
private fun kindColourExpression(): Expression {
    val cases = mutableListOf<Expression>()
    cases += Expression.get("kind")
    for (kind in CameraKind.entries) {
        cases += Expression.literal(kind.name)
        cases += Expression.literal(lensHex(kind))
    }
    cases += Expression.literal(lensHex(CameraKind.OTHER))  // fallback
    return Expression.match(*cases.toTypedArray())
}

/**
 * Filter for the lone-camera layer: unclustered AND of an enabled kind.
 *
 * Deliberately NOT expressed through the cluster sums. An unclustered feature
 * has no `n_*` property at all, so any filter built on those sums evaluates to
 * zero for exactly these cameras and hides them - which is the bug this layer
 * exists to fix.
 */
internal fun lonePointFilter(enabled: Set<CameraKind>): Expression {
    // Every filter off means draw nothing, not draw everything.
    if (enabled.isEmpty()) return Expression.literal(false)
    val anyEnabledKind = Expression.any(
        *enabled.map { kind ->
            Expression.eq(Expression.get("kind"), Expression.literal(kind.name))
        }.toTypedArray(),
    )
    return Expression.all(
        Expression.not(Expression.has("point_count")),
        // A national cell is a pin only when it holds exactly one camera.
        Expression.eq(Expression.toNumber(Expression.coalesce(Expression.get("n"), Expression.literal(1))), Expression.literal(1)),
        anyEnabledKind,
    )
}

/** Applies the filter row to both the per-kind layers and the combined bubble. */
private fun applyFilters(style: Style, enabled: Set<CameraKind>) {
    for (kind in CameraKind.entries) {
        val visibility = if (kind in enabled) "visible" else "none"
        listOf(
            NewMap.clusterLayer(kind),
            NewMap.countLayer(kind),
            NewMap.pointLayer(kind),
        ).forEach { id ->
            style.getLayer(id)?.setProperties(PropertyFactory.visibility(visibility))
        }
    }

    // The combined bubble shows the total of the ENABLED kinds only, and
    // disappears entirely where that total is zero - otherwise switching every
    // filter off would still leave bubbles sitting over the map.
    val sum = enabledSum(enabled)
    // Lone cameras filter on their own kind, never on the cluster sums.
    (style.getLayer(NewMap.ALL_POINT_LAYER) as? CircleLayer)
        ?.setFilter(lonePointFilter(enabled))
    style.getLayer("cam-all-count")?.let { layer ->
        layer.setProperties(PropertyFactory.textField(NewMap.countText(sum)))
    }
    (style.getLayer("cam-all-cluster") as? CircleLayer)?.let { layer ->
        layer.setProperties(
            PropertyFactory.circleRadius(
                Expression.interpolate(
                    Expression.linear(), sum,
                    Expression.stop(1, 12f),
                    Expression.stop(500, 20f),
                    Expression.stop(20000, 30f),
                ),
            ),
        )
        // has(point_count) as well: without it this filter also governed the
        // unclustered features, which is half of how the lone cameras were
        // lost in the first place.
        layer.setFilter(
            Expression.all(
                Expression.has("point_count"),
                Expression.gt(sum, Expression.literal(0)),
            ),
        )
    }
    (style.getLayer("cam-all-count") as? SymbolLayer)?.setFilter(
        Expression.all(
            Expression.has("point_count"),
            Expression.gt(sum, Expression.literal(0)),
        ),
    )

    // Unclustered multi-camera cells: same sums, same gating, smaller bubble.
    val multiCell = Expression.all(
        Expression.not(Expression.has("point_count")),
        Expression.gt(Expression.toNumber(Expression.coalesce(Expression.get("n"), Expression.literal(1))), Expression.literal(1)),
        Expression.gt(sum, Expression.literal(0)),
    )
    (style.getLayer(NewMap.ALL_CELL_LAYER) as? CircleLayer)?.let { layer ->
        layer.setProperties(
            PropertyFactory.circleRadius(
                Expression.interpolate(
                    Expression.linear(), sum,
                    Expression.stop(2, 9f),
                    Expression.stop(50, 14f),
                    Expression.stop(500, 20f),
                ),
            ),
        )
        layer.setFilter(multiCell)
    }
    (style.getLayer(NewMap.ALL_CELL_COUNT_LAYER) as? SymbolLayer)?.let { layer ->
        layer.setProperties(PropertyFactory.textField(NewMap.countText(sum)))
        layer.setFilter(multiCell)
    }
}

/**
 * The number of distinct camera marks on screen: lone pins by row index,
 * clusters by cluster id (a cluster drawn as several per-kind bubbles is one
 * mark). Asked of the renderer, so it counts what was drawn, not what the
 * dataset holds.
 */
private fun countDrawnDots(map: MapLibreMap): Int {
    val w = map.width.toFloat()
    val h = map.height.toFloat()
    if (w <= 0f || h <= 0f) return 0
    val whole = RectF(0f, 0f, w, h)
    // Queried one layer at a time: a returned Feature does not say which
    // source it came from, and the layer id does. Every pin layer maps to
    // exactly one source - see NewMap.sourceForLayer.
    val drawn = ArrayList<DrawnFeature>()
    for (layer in NewMap.pinLayerIds()) {
        val source = NewMap.sourceForLayer(layer)
        val features = runCatching { map.queryRenderedFeatures(whole, layer) }.getOrDefault(emptyList())
        for (f in features) {
            drawn += DrawnFeature(
                sourceId = source,
                clusterId = if (f.hasProperty("cluster_id")) f.getNumberProperty("cluster_id")?.toLong() else null,
                row = if (f.hasProperty("i")) f.getNumberProperty("i")?.toInt() else null,
                position = (f.geometry() as? Point)?.coordinates()?.let { it[0] to it[1] },
            )
        }
    }
    return countDistinctMarks(drawn)
}

/** What the renderer handed back for one feature, reduced to what identifies a mark. */
internal data class DrawnFeature(
    /** The source the feature came from, or the kind when that is all the feature says. */
    val sourceId: String,
    val clusterId: Long?,
    val row: Int?,
    val position: Pair<Double, Double>?,
)

/**
 * Distinct marks among rendered features.
 *
 * A cluster is keyed by (source, cluster_id): supercluster numbers clusters
 * per source, and every camera kind is its own source, so two different
 * clusters - one ALPR, one speed camera - can share an id. Keying on the id
 * alone counted them as one. A lone camera is keyed by row; a national cell
 * (no cluster id, no row) by position. Pure, for the test.
 */
internal fun countDistinctMarks(features: List<DrawnFeature>): Int {
    val seen = HashSet<String>(features.size)
    for (f in features) {
        seen += when {
            f.clusterId != null -> "c:${f.sourceId}:${f.clusterId}"
            f.row != null -> "i:${f.row}"
            else -> "p:${f.position}"
        }
    }
    return seen.size
}

/**
 * What was tapped, as a line of text.
 *
 * Queries the rendered features rather than hit-testing by hand: MapLibre
 * already knows what it drew where, and asking it is both shorter and correct
 * at every zoom.
 */
private fun cameraAt(
    map: MapLibreMap,
    screen: PointF,
    slopPx: Float,
    index: CameraIndex?,
): Tapped? {
    // A box, not the point. A single camera draws as a 5 px circle; requiring
    // an exact hit on that with a fingertip is asking the user to be a mouse.
    val box = RectF(
        screen.x - slopPx, screen.y - slopPx,
        screen.x + slopPx, screen.y + slopPx,
    )
    val perKindPoint = CameraKind.entries.map { NewMap.pointLayer(it) }
    val perKindCluster = CameraKind.entries.map { NewMap.clusterLayer(it) }

    // Individual cameras first: a pin under the finger beats a cluster.
    val points = map.queryRenderedFeatures(box, *perKindPoint.toTypedArray())
    if (points.isNotEmpty()) {
        selectionFrom(points, index)?.let { return Tapped.Single(it) }
    }

    // Lone cameras at national zoom are real cameras too, not an area total.
    val lone = map.queryRenderedFeatures(box, NewMap.ALL_POINT_LAYER)
    if (lone.isNotEmpty()) {
        selectionFrom(lone, index)?.let { return Tapped.Single(it) }
    }

    // Anything else under the finger is a region, so the caller zooms in.
    val clusters = map.queryRenderedFeatures(box, *perKindCluster.toTypedArray())
    if (clusters.isNotEmpty()) return Tapped.Cluster

    val combined = map.queryRenderedFeatures(box, "cam-all-cluster", NewMap.ALL_CELL_LAYER)
    if (combined.isNotEmpty()) return Tapped.Cluster

    return null
}

/**
 * Rebuilds a [CameraSelection] from tapped features.
 *
 * The same type the old map's card is built from, so tapping a camera opens
 * the real card rather than a string invented from the layer name. The raw
 * `type` rides on the feature and is re-classified here through the very same
 * [classifyCameraType] the dataset used, so the card cannot disagree with the
 * pin's colour.
 */
private fun selectionFrom(features: List<Feature>, index: CameraIndex?): CameraSelection? {
    val first = features.firstOrNull() ?: return null
    val rowIndex = first.getNumberProperty("i")?.toInt()

    // Resolved by INDEX, never by coordinate. queryRenderedFeatures hands
    // back tile-quantised positions, so matching them against the dataset
    // missed most of the time - 96% at MapLibre zoom 12 - and the card then
    // claimed "Direction not listed" for cameras whose direction is known.
    // Matching by position also returned whichever row came first at a shared
    // spot, so an ALPR could show a traffic camera's maker.
    // Bound to a non-null local so the lambda below has a stable receiver;
    // `index` is a nullable parameter and does not smart-cast inside it.
    val data = index
    val row = if (data != null && rowIndex != null) data.rowAt(rowIndex) else null
    if (row != null && data != null) {
        // Every count and every coordinate comes from the DATASET row, not
        // from the rendered geometry.
        val stack = features.count { other ->
            val otherRow = other.getNumberProperty("i")?.toInt() ?: return@count false
            data.samePosition(otherRow, row.index)
        }
        return CameraSelection(
            camera = row.camera,
            stackCount = stack.coerceAtLeast(1),
            rowIndex = row.index,
            detailsKnown = true,
        )
    }

    // Fallback: the feature is drawable but its row could not be resolved.
    // The card says "Details unavailable" for this, which is a different
    // claim from "this camera has no direction recorded".
    val point = first.geometry() as? Point ?: return null
    val rawType = first.getStringProperty("t")?.takeIf { it.isNotEmpty() }
    return CameraSelection(
        camera = SurveillanceCamera(
            latitude = point.latitude(),
            longitude = point.longitude(),
            type = rawType,
            kind = classifyCameraType(rawType),
        ),
        stackCount = 1,
        rowIndex = null,
        detailsKnown = false,
    )
}
