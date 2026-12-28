package com.katydid.app

import android.annotation.SuppressLint
import android.graphics.PointF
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.Layer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.RasterLayer
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonOptions
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.android.style.sources.RasterSource
import org.maplibre.android.style.sources.TileSet
import java.io.File
import kotlin.math.roundToInt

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

    /**
     * Below this zoom the per-kind bubbles are replaced by ONE combined
     * bubble per area. Seven overlapping per-kind bubbles over a city at
     * national zoom is unreadable, and that is exactly the zoom at which the
     * user is asking "is there anything near this city at all".
     */
    const val COMBINED_MAX_ZOOM = 7.0

    /** Source id carrying every kind at once, for the combined bubble. */
    const val ALL_SOURCE = "cam-all"

    fun sourceId(kind: CameraKind) = "cam-${kind.name}"
    fun clusterLayer(kind: CameraKind) = "cam-${kind.name}-cluster"
    fun countLayer(kind: CameraKind) = "cam-${kind.name}-count"
    fun pointLayer(kind: CameraKind) = "cam-${kind.name}-point"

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
 * The "New map (test)" switch, plus whatever the new map is reporting.
 *
 * Drawn as a plain pill rather than a Material Switch so it needs no
 * MaterialTheme and cannot restyle the rest of the screen. It is deliberately
 * unmistakable: this is a test control, and somebody looking at the map a week
 * from now should be able to tell at a glance which renderer they are seeing.
 */
@Composable
fun NewMapSwitch(
    enabled: Boolean,
    readout: String,
    tapInfo: String?,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .background(
                if (enabled) Color(0xE61F6FEB) else Color(0xCC101418),
                RoundedCornerShape(10.dp),
            )
            .clickable { onToggle() }
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Text(
            text = if (enabled) "New map (test): ON" else "New map (test): off",
            color = Color(0xFFFFFFFF),
            fontSize = 12.sp,
        )
        if (enabled && readout.isNotEmpty()) {
            Text(text = readout, color = Color(0xFFD7E3F4), fontSize = 11.sp)
        }
        if (enabled && tapInfo != null) {
            Text(text = tapInfo, color = Color(0xFFFFFFFF), fontSize = 11.sp)
        }
    }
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
private fun buildGeoJson(index: CameraIndex): Pair<Map<CameraKind, String>, String> {
    val perKind = CameraKind.entries.associateWith { StringBuilder(1 shl 16) }
    val all = StringBuilder(1 shl 20)
    val firstOf = HashMap<CameraKind, Boolean>()
    CameraKind.entries.forEach { firstOf[it] = true }
    var firstAll = true

    CameraKind.entries.forEach { kind ->
        perKind.getValue(kind).append("""{"type":"FeatureCollection","features":[""")
    }
    all.append("""{"type":"FeatureCollection","features":[""")

    index.forEachCamera { lat, lon, kind ->
        val target = perKind.getValue(kind)
        if (firstOf[kind] == true) firstOf[kind] = false else target.append(',')
        target.append("""{"type":"Feature","properties":{},"geometry":{"type":"Point","coordinates":[""")
            .append(lon).append(',').append(lat).append("]}}")

        if (firstAll) firstAll = false else all.append(',')
        // The combined source carries the kind, so one cluster can report how
        // many of each type it holds and the filters can still apply.
        all.append("""{"type":"Feature","properties":{"kind":"""").append(kind.name)
            .append(""""},"geometry":{"type":"Point","coordinates":[""")
            .append(lon).append(',').append(lat).append("]}}")
    }

    // Positional, not `getValue(kind = it)`: Map.getValue's parameter is
    // named `key`, and the mismatch sent Kotlin looking at Compose's
    // State.getValue delegate operators instead - which is what the
    // "None of the following candidates is applicable" error was about.
    CameraKind.entries.forEach { perKind.getValue(it).append("]}") }
    all.append("]}")
    return perKind.mapValues { it.value.toString() } to all.toString()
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
private fun enabledSum(enabled: Set<CameraKind>): Expression {
    val terms = CameraKind.entries
        .filter { it in enabled }
        .map { Expression.toNumber(Expression.get(NewMap.clusterCountProperty(it))) }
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
 * @param onReadout one line of debug state for the test switch's caption.
 */
@SuppressLint("ClickableViewAccessibility")
@Composable
fun NewMapScreen(
    index: CameraIndex?,
    enabled: Set<CameraKind>,
    savedRevision: Int,
    onSelect: (String?) -> Unit,
    onReadout: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    // Before ANY MapView exists. With ACCESS_NETWORK_STATE present in this app
    // the library would not crash, but the point is that it must never ask the
    // network a question in the first place.
    val mapView = remember {
        MapLibre.getInstance(context)
        MapLibre.setConnected(false)
        MapView(context)
    }

    var libreMap by remember { mutableStateOf<MapLibreMap?>(null) }
    var styleRef by remember { mutableStateOf<Style?>(null) }

    // ---- frame counting -------------------------------------------------
    //
    // The v0.5 readout refreshed only when a frame ARRIVED, so a map that had
    // stopped rendering kept showing its last value - "60 fps" while perfectly
    // idle. That cannot distinguish a busy map from a frozen one, which is the
    // exact question idle battery drain turns on. A once-per-second timer
    // reads and clears the counter instead, so no frames in the last second
    // reports 0 rather than the stale number.
    val frameCount = remember { java.util.concurrent.atomic.AtomicInteger(0) }
    val frameListener = remember {
        MapView.OnDidFinishRenderingFrameListener { _, _, _ -> frameCount.incrementAndGet() }
    }

    LaunchedEffect(Unit) {
        var lastTick = SystemClock.elapsedRealtime()
        while (true) {
            delay(1000)
            val now = SystemClock.elapsedRealtime()
            val frames = frameCount.getAndSet(0)
            val elapsed = (now - lastTick).coerceAtLeast(1L)
            lastTick = now
            val fps = (frames * 1000.0 / elapsed).roundToInt()
            val zoom = libreMap?.cameraPosition?.zoom
            onReadout(
                buildString {
                    append("fps ").append(fps)
                    if (frames == 0) append(" (idle)")
                    if (zoom != null) append("  z").append(String.format("%.1f", zoom))
                    append("  ").append(index?.size ?: 0).append(" cameras")
                },
            )
        }
    }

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
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        mapView.addOnDidFinishRenderingFrameListener(frameListener)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            mapView.removeOnDidFinishRenderingFrameListener(frameListener)
            mapView.onPause()
            mapView.onStop()
            mapView.onDestroy()
        }
    }

    AndroidView(
        factory = {
            mapView.getMapAsync { map ->
                libreMap = map
                map.cameraPosition = CameraPosition.Builder()
                    .target(LatLng(NewMap.US_CENTRE_LAT, NewMap.US_CENTRE_LON))
                    .zoom(Tuning.INITIAL_ZOOM)
                    .build()
                map.setStyle(Style.Builder().fromUri("asset://style-app.json")) { style ->
                    styleRef = style
                    addSavedAreaRaster(style, context.filesDir)
                }
                map.addOnMapClickListener { point ->
                    val screen = map.projection.toScreenLocation(point)
                    onSelect(describeTap(map, screen))
                    true
                }
            }
            mapView
        },
        modifier = modifier,
    )

    // Camera layers land once the style and the dataset are both ready.
    LaunchedEffect(styleRef, index) {
        val style = styleRef ?: return@LaunchedEffect
        val data = index ?: return@LaunchedEffect
        if (style.getSource(NewMap.ALL_SOURCE) != null) return@LaunchedEffect
        addCameraLayers(style, data)
    }

    // Filters: visibility per kind, and the combined bubble's sum expression.
    LaunchedEffect(styleRef, enabled, index) {
        val style = styleRef ?: return@LaunchedEffect
        applyFilters(style, enabled)
    }

    // A newly saved area has to appear without restarting the app.
    LaunchedEffect(styleRef, savedRevision) {
        val style = styleRef ?: return@LaunchedEffect
        (style.getSource("saved-tiles") as? RasterSource)?.let {
            // Raster tiles are keyed by path; MapLibre re-reads them when the
            // layer is toggled, which is cheaper than rebuilding the source.
            style.getLayer("saved-raster")?.setProperties(PropertyFactory.visibility("none"))
            style.getLayer("saved-raster")?.setProperties(PropertyFactory.visibility("visible"))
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
private fun addSavedAreaRaster(style: Style, filesDir: File) {
    if (style.getSource("saved-tiles") != null) return
    val dir = File(filesDir, MapTiles.SAVED_DIR)
    val template = "file://${dir.absolutePath}/{z}/{x}/{y}${MapTiles.SAVED_EXT}"
    // TileSet is a Kotlin class, so these are properties - setScheme(...) is
    // only the JVM accessor name and does not resolve from Kotlin.
    val tileSet = TileSet("2.2.0", template).apply {
        scheme = "xyz"
        minZoom = MapTiles.SAVED_MIN_ZOOM.toFloat()
        maxZoom = MapTiles.SAVED_MAX_ZOOM.toFloat()
    }
    style.addSource(RasterSource("saved-tiles", tileSet, 256))
    // Above the coarse overview, below the labels: a saved city covers the
    // rough base but never hides a place name.
    style.addLayerBelow(
        RasterLayer("saved-raster", "saved-tiles")
            .withProperties(PropertyFactory.rasterOpacity(1.0f)),
        NewMap.PLACES_LAYER,
    )
}

/** Adds the per-kind clustered sources and the combined national-zoom source. */
private fun addCameraLayers(style: Style, index: CameraIndex) {
    val (perKind, allJson) = buildGeoJson(index)

    // ---- combined source: ONE bubble per area at national zoom -----------
    //
    // clusterProperties make this possible: each cluster carries a count per
    // kind, so the bubble can show the total of only the ENABLED kinds
    // without the source being rebuilt when a filter changes.
    val allOptions = GeoJsonOptions()
        .withCluster(true)
        .withClusterRadius(60)
        .withClusterMaxZoom(COMBINED_CLUSTER_MAX_ZOOM)
        .withClusterMinPoints(1)
    CameraKind.entries.forEach { kind ->
        allOptions.withClusterProperty(
            NewMap.clusterCountProperty(kind),
            Expression.literal("+"),
            Expression.switchCase(
                Expression.eq(Expression.get("kind"), Expression.literal(kind.name)),
                Expression.literal(1),
                Expression.literal(0),
            ),
        )
    }
    style.addSource(GeoJsonSource(NewMap.ALL_SOURCE, allJson, allOptions))

    style.addLayerBelow(
        CircleLayer("cam-all-cluster", NewMap.ALL_SOURCE).withProperties(
            PropertyFactory.circleColor("#1F6FEB"),
            PropertyFactory.circleOpacity(0.78f),
            PropertyFactory.circleStrokeColor("#101418"),
            PropertyFactory.circleStrokeWidth(1.2f),
        ).apply { maxZoom = NewMap.COMBINED_MAX_ZOOM.toFloat() },
        NewMap.PLACES_LAYER,
    )
    style.addLayerBelow(
        SymbolLayer("cam-all-count", NewMap.ALL_SOURCE).withProperties(
            PropertyFactory.textFont(arrayOf("Noto Sans Regular")),
            PropertyFactory.textSize(12f),
            PropertyFactory.textColor("#FFFFFF"),
            PropertyFactory.textAllowOverlap(true),
            PropertyFactory.textIgnorePlacement(true),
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
                    .withClusterMinPoints(2),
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
                PropertyFactory.textField(Expression.toString(Expression.get("point_count"))),
                PropertyFactory.textFont(arrayOf("Noto Sans Regular")),
                PropertyFactory.textSize(11f),
                PropertyFactory.textColor("#101418"),
                PropertyFactory.textAllowOverlap(true),
                // Counts must not evict city names from label placement.
                PropertyFactory.textIgnorePlacement(true),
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
    style.getLayer("cam-all-count")?.let { layer ->
        layer.setProperties(PropertyFactory.textField(Expression.toString(sum)))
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
        layer.setFilter(Expression.gt(sum, Expression.literal(0)))
    }
    (style.getLayer("cam-all-count") as? SymbolLayer)?.setFilter(
        Expression.gt(sum, Expression.literal(0)),
    )
}

/**
 * What was tapped, as a line of text.
 *
 * Queries the rendered features rather than hit-testing by hand: MapLibre
 * already knows what it drew where, and asking it is both shorter and correct
 * at every zoom.
 */
private fun describeTap(map: MapLibreMap, screen: PointF): String? {
    val perKindPoint = CameraKind.entries.map { NewMap.pointLayer(it) }
    val perKindCluster = CameraKind.entries.map { NewMap.clusterLayer(it) }

    val points = map.queryRenderedFeatures(screen, *perKindPoint.toTypedArray())
    if (points.isNotEmpty()) {
        val layerKind = CameraKind.entries.firstOrNull { kind ->
            map.queryRenderedFeatures(screen, NewMap.pointLayer(kind)).isNotEmpty()
        }
        val label = layerKind?.label ?: "Camera"
        return if (points.size > 1) "$label - ${points.size} here" else label
    }

    val clusters = map.queryRenderedFeatures(screen, *perKindCluster.toTypedArray())
    if (clusters.isNotEmpty()) {
        val count = clusters.firstNotNullOfOrNull { feature ->
            feature.getNumberProperty("point_count")?.toInt()
        }
        return if (count != null) "$count cameras here - zoom in" else "Cluster - zoom in"
    }

    val combined = map.queryRenderedFeatures(screen, "cam-all-cluster")
    if (combined.isNotEmpty()) return "Area total - zoom in to split by type"

    return null
}
