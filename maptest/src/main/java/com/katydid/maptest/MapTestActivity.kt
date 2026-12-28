package com.katydid.maptest

import android.app.Activity
import android.os.Bundle
import android.widget.TextView
import org.maplibre.android.MapLibre
import org.maplibre.android.maps.MapView

/**
 * "Katydid Map Test" - Part 1: does MapLibre Native render a bundled PMTiles
 * archive with no network permission at all?
 *
 * That is the whole question. No camera pins, clusters, filter, night mode or
 * FPS readout - those are Part 2, and adding them now would blur what this
 * build proves.
 *
 * ## Why setConnected(false) is the first thing that happens
 *
 * [MapView.onStart] registers MapLibre's `ConnectivityReceiver`
 * (`org.maplibre.android.net.ConnectivityReceiver`, confirmed present in the
 * 13.8.1 AAR). That receiver asks the system for the active network, and this
 * APK has **ACCESS_NETWORK_STATE stripped**, so the query can throw
 * SecurityException the moment the activity starts - a crash at launch, before
 * a single tile is drawn.
 *
 * [MapLibre.setConnected] overrides MapLibre's notion of connectivity with a
 * value it does not have to ask the system for. Called immediately after
 * [MapLibre.getInstance] and before the layout is inflated, so it is in place
 * before any MapView exists to start.
 *
 * `false` rather than `true` on purpose: this build genuinely has no network,
 * and telling the renderer so means it never queues a remote fetch it cannot
 * perform. All five permissions stay stripped - the fix is to stop MapLibre
 * asking, not to grant it the permission.
 *
 * ## API surface
 *
 * Every call here was verified against the 13.8.1 AAR with `javap` before
 * being written: [MapLibre.getInstance], [MapLibre.setConnected],
 * `setStyle(String, OnStyleLoaded)`, [MapView.addOnDidFailLoadingMapListener]
 * (callback `onDidFailLoadingMap(String)`), and the lifecycle forwards. The
 * initial camera lives in `style.json` as `center`/`zoom` rather than going
 * through `CameraUpdateFactory`.
 */
class MapTestActivity : Activity() {

    private lateinit var mapView: MapView
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        MapLibre.getInstance(this)
        // Before the layout: see the class note. Must precede any MapView.
        MapLibre.setConnected(false)

        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_map_test)

        status = findViewById(R.id.status)
        status.text = getString(R.string.status_loading)

        mapView = findViewById(R.id.mapView)
        mapView.onCreate(savedInstanceState)

        // Report the real failure string rather than a generic message, so a
        // launch problem on the phone is diagnosable from the screen alone.
        mapView.addOnDidFailLoadingMapListener { error ->
            status.text = getString(R.string.status_failed, error ?: "unknown")
        }

        mapView.getMapAsync { map ->
            // asset:// resolves inside the APK; the style's source points at
            // pmtiles://asset://louisville.pmtiles, which byte-range reads the
            // archive rather than inflating it.
            map.setStyle("asset://style.json") {
                status.text = getString(R.string.status_loaded)
            }
        }
    }

    // MapView owns a GL surface and a render thread; each of these must be
    // forwarded or the map leaks or comes back blank.
    override fun onStart() {
        super.onStart()
        mapView.onStart()
    }

    override fun onResume() {
        super.onResume()
        mapView.onResume()
    }

    override fun onPause() {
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
}
