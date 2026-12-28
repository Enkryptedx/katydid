package com.katydid.maptest

import android.app.Activity
import android.graphics.PointF
import android.os.Bundle
import android.os.Debug
import android.os.Handler
import android.os.Looper
import android.view.Choreographer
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
    private lateinit var nightButton: Button

    private var map: MapLibreMap? = null
    private var cameras: CameraLoader.Result? = null
    private var night = false

    /** Kinds currently switched on. Survives a style swap. */
    private val enabled = CameraKind.entries.toMutableSet()

    private val main = Handler(Looper.getMainLooper())

    // ---- FPS sampling -----------------------------------------------------
    private var frames = 0
    private var fpsWindowStartNanos = 0L
    private var lastFps = 0

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            frames++
            if (fpsWindowStartNanos == 0L) fpsWindowStartNanos = frameTimeNanos
            val elapsed = frameTimeNanos - fpsWindowStartNanos
            if (elapsed >= 1_000_000_000L) {
                lastFps = (frames * 1_000_000_000.0 / elapsed).roundToInt()
                frames = 0
                fpsWindowStartNanos = frameTimeNanos
                refreshReadout()
            }
            Choreographer.getInstance().postFrameCallback(this)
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
     */
    private fun applyCameraLayers(style: Style) {
        val data = cameras ?: return
        for (kind in CameraKind.entries) {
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
            style.addLayer(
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
            style.addLayer(
                SymbolLayer("cam-${kind.name}-count", sourceId).withProperties(
                    PropertyFactory.textField(Expression.toString(Expression.get("point_count"))),
                    PropertyFactory.textFont(arrayOf("Noto Sans Regular")),
                    PropertyFactory.textSize(11f),
                    PropertyFactory.textColor("#101418"),
                    PropertyFactory.textAllowOverlap(true),
                    PropertyFactory.visibility(visible),
                ).withFilter(Expression.has("point_count"))
            )

            // Individual cameras.
            style.addLayer(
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

    /** ITEM 10: one checkbox per kind, tinted like its pins. */
    private fun buildFilterRow() {
        for (kind in CameraKind.entries) {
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
            filterRow.addView(box)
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
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    override fun onPause() {
        Choreographer.getInstance().removeFrameCallback(frameCallback)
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
    }
}
