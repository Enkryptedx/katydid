package com.katydid.maptest

import android.app.Activity
import android.graphics.PointF
import android.os.Bundle
import android.os.Debug
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.TextView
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
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonOptions
import org.maplibre.android.style.sources.GeoJsonSource
import kotlin.math.roundToInt

/**
 * "Katydid Map Test" - Part 2: cameras, clustering, filters, night mode and a
 * performance readout on top of the Part 1 offline map.
 *
 * Part 1 proved the thing that mattered: a bundled PMTiles archive renders with
 * no network permission, confirmed in airplane mode on a real Pixel. Everything
 * here is built on that and changes none of it - [MapLibre.setConnected] is
 * still called before any MapView exists, and all five permissions stay
 * stripped.
 *
 * ## Why one source per camera kind
 *
 * MapLibre clusters per source. A single clustered source holding all 197,993
 * points would let one family's cluster swallow another's, and with plate
 * readers at ~74% of the dataset the plate reader would win nearly every time -
 * a traffic camera would simply vanish under an orange dot. Seven sources means
 * seven independent cluster trees, so a camera is never hidden by a different
 * kind. The real app solved the identical problem by keying its cluster cell map
 * on `(kind, cell)` rather than `cell`; this is the same fix in MapLibre's
 * vocabulary.
 *
 * ## Style switching re-adds everything
 *
 * MapLibre drops all runtime sources and layers when the style changes, so
 * [applyCameraLayers] runs again on every style load - day or night. Treating
 * the style swap as "just a recolour" would silently lose every camera pin.
 */
class MapTestActivity : Activity() {

    private lateinit var mapView: MapView
    private lateinit var status: TextView
    private lateinit var readout: TextView
    private lateinit var tapInfo: TextView
    private lateinit var filterRow: LinearLayout
    private lateinit var filterRow2: LinearLayout
    private lateinit var nightButton: Button

    private var map: MapLibreMap? = null
    private var cameras: CameraLoader.Result? = null
    private var night = false

    /** Kinds currently switched on. Survives a style swap. */
    private val enabled = CameraKind.entries.toMutableSet()

    private val main = Handler(Looper.getMainLooper())

    // ---- Frame rate, measured by the MAP not the UI thread ----------------
    //
    // v0.3 counted Choreographer callbacks, which tick at display rate whether
    // or not MapLibre drew anything - it reported ~60fps on a map that was not
    // rendering. MapLibre's own listener fires once per completed map frame, so
    // this is the renderer's rate.
    //
    // The callback also hands over render and placement times in milliseconds,
    // which is more useful than fps alone: it separates "drawing is slow" from
    // "label placement is slow", and with 198k clustered points placement is the
    // likelier suspect.
    private var frames = 0
    private var fpsWindowStartMs = 0L
    private var lastFps = 0
    private var lastRenderMs = 0.0
    private var lastPlacementMs = 0.0

    private val frameListener =
        object : MapView.OnDidFinishRenderingFrameListener {
            override fun onDidFinishRenderingFrame(
                fully: Boolean,
                renderTimeMs: Double,
                placementTimeMs: Double,
            ) {
                frames++
                lastRenderMs = renderTimeMs
                lastPlacementMs = placementTimeMs
                val now = SystemClock.elapsedRealtime()
                if (fpsWindowStartMs == 0L) fpsWindowStartMs = now
                val elapsed = now - fpsWindowStartMs
                if (elapsed >= 1000L) {
                    lastFps = (frames * 1000.0 / elapsed).roundToInt()
                    frames = 0
                    fpsWindowStartMs = now
                    refreshReadout()
                }
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        MapLibre.getInstance(this)
        // Part 1 fix, kept: ACCESS_NETWORK_STATE is stripped, so MapLibre must
        // never ask the system for connectivity. Before any MapView exists.
        MapLibre.setConnected(false)

        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_map_test)

        status = findViewById(R.id.status)
        readout = findViewById(R.id.readout)
        tapInfo = findViewById(R.id.tapInfo)
        filterRow = findViewById(R.id.filterRow)
        filterRow2 = findViewById(R.id.filterRow2)
        nightButton = findViewById(R.id.nightButton)

        status.text = getString(R.string.status_loading)
        tapInfo.text = getString(R.string.tap_hint)
        buildFilterRow()

        nightButton.setOnClickListener { toggleNight() }

        mapView = findViewById(R.id.mapView)
        mapView.onCreate(savedInstanceState)

        mapView.addOnDidFailLoadingMapListener { error ->
            status.text = getString(R.string.status_failed, error ?: "unknown")
        }

        // Camera data is parsed off the main thread; 197,993 points through
        // JsonReader is not a thing to do during onCreate.
        Thread {
            val loaded = runCatching { CameraLoader.load(this) }.getOrNull()
            main.post {
                cameras = loaded
                map?.getStyle { style -> applyCameraLayers(style) }
                refreshReadout()
            }
        }.start()

        mapView.getMapAsync { ready ->
            map = ready

            // ITEM 1: set the camera in CODE. Part 1 relied on the style's
            // `center`/`zoom`, and the map opened on the whole world - the
            // style hints are advisory and MapLibre did not apply them.
            ready.cameraPosition = CameraPosition.Builder()
                .target(LatLng(LOUISVILLE_LAT, LOUISVILLE_LON))
                .zoom(11.0)
                .build()

            // ITEM 2: MapLibre draws its compass, logo and attribution itself,
            // so they are not children of the inset-padded root layout and need
            // their own margins. Values clear the status block at the top and
            // the filter block at the bottom.
            val density = resources.displayMetrics.density
            fun px(dp: Int) = (dp * density).roundToInt()
            ready.uiSettings.apply {
                setCompassMargins(px(12), px(96), px(12), px(12))
                setLogoMargins(px(8), px(8), px(8), px(150))
                setAttributionMargins(px(92), px(8), px(8), px(150))
            }

            ready.addOnMapClickListener { point -> onMapTapped(ready, point) }

            ready.setStyle(styleAsset()) { style ->
                status.text = getString(R.string.status_loaded)
                applyCameraLayers(style)
            }
        }
    }

    private fun styleAsset() = if (night) "asset://style-night.json" else "asset://style.json"

    private fun toggleNight() {
        night = !night
        nightButton.text = getString(if (night) R.string.night_off else R.string.night_on)
        val current = map ?: return
        // Re-applies camera layers in the callback: a style swap drops them.
        current.setStyle(styleAsset()) { style ->
            status.text = getString(R.string.status_loaded)
            applyCameraLayers(style)
        }
    }

    /**
     * Adds one clustered source and three layers per kind.
     *
     * Layer order is deliberate: clusters first, then counts, then single
     * points, so an individual pin is never buried under a cluster bubble.
     *
     * All of it goes BELOW the `places` label layer. In v0.4 the camera
     * layers were appended to the end of the style, which put 198k circles on
     * top of every label - textIgnorePlacement stopped the counts from
     * *evicting* city names from the collision index, but it could not stop
     * the opaque bubbles from being painted over them. Collision and draw
     * order are two different problems and v0.4 only fixed the first.
     */
    private fun applyCameraLayers(style: Style) {
        val data = cameras ?: return
        // Insert below city names. addLayerBelow puts each new layer directly
        // under `places`, i.e. above the previously inserted one, so the
        // relative order within the camera group is preserved and ALPR still
        // finishes on top.
        val below = if (style.getLayer(PLACES_LAYER) != null) PLACES_LAYER else null
        fun put(layer: Layer) {
            if (below != null) style.addLayerBelow(layer, below) else style.addLayer(layer)
        }
        // ITEM 4: plate readers last, so their layers sit ABOVE every other
        // family and can never be covered. Within MapLibre, draw order for
        // CircleLayers is purely the order they are added - circles do not
        // take part in collision detection, so there is no nudging available
        // (see the note in onMapTapped). Every family is still drawn.
        val drawOrder = CameraKind.entries.filter { it != CameraKind.ALPR } + CameraKind.ALPR
        for (kind in drawOrder) {
            val geoJson = data.geoJsonByKind[kind] ?: continue
            val sourceId = "cam-${kind.name}"
            if (style.getSource(sourceId) != null) continue

            style.addSource(
                GeoJsonSource(
                    sourceId,
                    geoJson,
                    GeoJsonOptions()
                        .withCluster(true)
                        .withClusterRadius(48)
                        .withClusterMaxZoom(14)
                        .withClusterMinPoints(2),
                )
            )

            val colour = kind.colorArgb
            val visible = if (kind in enabled) "visible" else "none"

            // Cluster bubbles.
            put(
                CircleLayer("cam-${kind.name}-cluster", sourceId).withProperties(
                    PropertyFactory.circleColor(colour),
                    PropertyFactory.circleOpacity(0.75f),
                    PropertyFactory.circleRadius(
                        Expression.interpolate(
                            Expression.linear(), Expression.get("point_count"),
                            Expression.stop(2, 10f),
                            Expression.stop(50, 16f),
                            Expression.stop(500, 24f),
                        )
                    ),
                    PropertyFactory.circleStrokeColor("#1A1A1A"),
                    PropertyFactory.circleStrokeWidth(1.2f),
                    PropertyFactory.visibility(visible),
                ).withFilter(Expression.has("point_count"))
            )

            // Cluster counts.
            put(
                SymbolLayer("cam-${kind.name}-count", sourceId).withProperties(
                    PropertyFactory.textField(Expression.toString(Expression.get("point_count"))),
                    PropertyFactory.textFont(arrayOf("Noto Sans Regular")),
                    PropertyFactory.textSize(11f),
                    PropertyFactory.textColor("#101418"),
                    PropertyFactory.textAllowOverlap(true),
                    // ITEM 2: counts must not consume label slots. Without
                    // this, the cluster-count symbols sit above `places` in
                    // draw order and win collision, so "Louisville" and
                    // "Jeffersonville" lost their placement and vanished at
                    // zoom 11. textIgnorePlacement takes the counts out of the
                    // collision index entirely: they still draw, but they no
                    // longer block city names.
                    PropertyFactory.textIgnorePlacement(true),
                    PropertyFactory.visibility(visible),
                ).withFilter(Expression.has("point_count"))
            )

            // Individual cameras.
            put(
                CircleLayer("cam-${kind.name}-point", sourceId).withProperties(
                    PropertyFactory.circleColor(colour),
                    PropertyFactory.circleRadius(5.0f),
                    PropertyFactory.circleStrokeColor("#0F172A"),
                    PropertyFactory.circleStrokeWidth(1.4f),
                    PropertyFactory.visibility(visible),
                ).withFilter(Expression.not(Expression.has("point_count")))
            )
        }
        refreshReadout()
    }

    /**
     * One checkbox per kind, tinted like its pins, split across TWO rows.
     *
     * Seven families on one row ran off the right edge at phone width, and the
     * ones past the edge were effectively invisible - a filter you cannot see
     * is a filter you do not know you have. 4 on the first row, 3 on the
     * second.
     */
    private fun buildFilterRow() {
        val perRow = 4
        for ((index, kind) in CameraKind.entries.withIndex()) {
            val box = CheckBox(this).apply {
                text = kind.shortLabel
                isChecked = kind in enabled
                textSize = 11f
                setTextColor(kind.colorArgb)
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 0, (12 * resources.displayMetrics.density).roundToInt(), 0)
                setOnCheckedChangeListener { _, checked ->
                    if (checked) enabled.add(kind) else enabled.remove(kind)
                    setKindVisible(kind, checked)
                }
            }
            (if (index < perRow) filterRow else filterRow2).addView(box)
        }
    }

    private fun setKindVisible(kind: CameraKind, visible: Boolean) {
        val style = map?.style ?: return
        val value = if (visible) "visible" else "none"
        for (suffix in arrayOf("cluster", "count", "point")) {
            style.getLayer("cam-${kind.name}-$suffix")
                ?.setProperties(PropertyFactory.visibility(value))
        }
    }

    /** ITEM 9: tapping a pin names its family; tapping a cluster says how many. */
    private fun onMapTapped(current: MapLibreMap, point: LatLng): Boolean {
        val screen: PointF = current.projection.toScreenLocation(point)
        for (kind in CameraKind.entries) {
            if (kind !in enabled) continue
            val clusters = current.queryRenderedFeatures(screen, "cam-${kind.name}-cluster")
            if (clusters.isNotEmpty()) {
                val count = clusters[0].getNumberProperty("point_count")?.toInt() ?: 0
                tapInfo.text = getString(R.string.tap_cluster, count, kind.shortLabel)
                return true
            }
            val points = current.queryRenderedFeatures(screen, "cam-${kind.name}-point")
            if (points.isNotEmpty()) {
                tapInfo.text = getString(R.string.tap_kind, kind.label)
                return true
            }
        }
        tapInfo.text = getString(R.string.tap_hint)
        return false
    }

    /** ITEM 12: frames per second, heap in use, and camera parse time. */
    private fun refreshReadout() {
        val data = cameras
        val heapKb = Debug.getNativeHeapAllocatedSize() / 1024
        val runtime = Runtime.getRuntime()
        val javaMb = (runtime.totalMemory() - runtime.freeMemory()) / (1024 * 1024)
        val nativeMb = heapKb / 1024
        readout.text = buildString {
            append("fps ").append(lastFps)
            append(" (r ").append(String.format("%.1f", lastRenderMs))
            append("/p ").append(String.format("%.1f", lastPlacementMs)).append(" ms)")
            append("  java ").append(javaMb).append(" MB")
            append("  native ").append(nativeMb).append(" MB")
            if (data != null) {
                append("  cams ").append(data.total)
                append(" in ").append(data.loadMillis).append(" ms")
            } else {
                append("  cams loading…")
            }
        }
    }

    override fun onStart() {
        super.onStart()
        mapView.onStart()
    }

    override fun onResume() {
        super.onResume()
        mapView.onResume()
        mapView.addOnDidFinishRenderingFrameListener(frameListener)
    }

    override fun onPause() {
        mapView.removeOnDidFinishRenderingFrameListener(frameListener)
        mapView.onPause()
        super.onPause()
    }

    override fun onStop() {
        mapView.onStop()
        super.onStop()
    }

    override fun onLowMemory() {
        super.onLowMemory()
        mapView.onLowMemory()
    }

    override fun onDestroy() {
        mapView.onDestroy()
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        mapView.onSaveInstanceState(outState)
    }

    private companion object {
        const val LOUISVILLE_LAT = 38.2527
        const val LOUISVILLE_LON = -85.7585

        /**
         * The city-name layer in both bundled styles. Camera layers are
         * inserted BELOW this, so 198k circles can never be painted over
         * "Louisville". Both styles define it, and the id is asserted
         * identical across them at build time.
         */
        const val PLACES_LAYER = "places"
    }
}
