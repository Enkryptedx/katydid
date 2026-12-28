package com.katydid.maptest

import android.os.Bundle
import android.app.Activity
import org.maplibre.android.MapLibre
import org.maplibre.android.maps.MapView

/**
 * "Katydid Map Test" - Part 1: does MapLibre Native render a bundled PMTiles
 * archive with no network permission at all?
 *
 * That is the whole question. There are deliberately no camera pins, no
 * clusters, no filter, no night mode and no FPS readout here - those are Part 2
 * and adding them now would blur what this build proves.
 *
 * ## What makes the offline claim checkable
 *
 * The manifest removes INTERNET (and the four other permissions the MapLibre
 * AAR contributes). With no INTERNET permission the process cannot open a
 * socket, so if Louisville draws, it drew from `assets/louisville.pmtiles` and
 * nothing else. The claim rests on `aapt dump permissions`, not on trust.
 *
 * ## API surface
 *
 * Only calls verified against the 11.13.5 AAR with `javap` before writing:
 * [MapLibre.getInstance], [MapView.onCreate] and the lifecycle forwards, and
 * `setStyle(String)`. The initial camera lives in `style.json` as `center`/
 * `zoom` rather than being set through `CameraUpdateFactory`, which keeps this
 * file down to signatures that were actually confirmed.
 *
 * Plain [Activity] and a View layout, not Compose: the real app is Compose, but
 * a prototype answering one rendering question does not need it, and MapView is
 * a View anyway.
 */
class MapTestActivity : Activity() {

    private lateinit var mapView: MapView

    override fun onCreate(savedInstanceState: Bundle?) {
        // Must run before the MapView is inflated.
        MapLibre.getInstance(this)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_map_test)

        mapView = findViewById(R.id.mapView)
        mapView.onCreate(savedInstanceState)
        mapView.getMapAsync { map ->
            // asset:// resolves inside the APK. The style's own `sources`
            // entry points at pmtiles://asset://louisville.pmtiles, which is
            // the path MapLibre added in #4602 and which byte-range reads the
            // archive instead of inflating it.
            map.setStyle("asset://style.json")
        }
    }

    // MapView holds a GL surface and a render thread; every one of these has to
    // be forwarded or the map leaks or renders blank on resume.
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
