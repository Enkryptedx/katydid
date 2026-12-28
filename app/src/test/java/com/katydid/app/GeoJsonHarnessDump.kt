package com.katydid.app

import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Dumps the REAL output of [buildGeoJson] to disk for the browser harness.
 *
 * Not a behavioural test: a bridge. The GeoJSON that MapLibre rejected was
 * produced by Kotlin, so a JavaScript re-implementation would have proved
 * nothing about it - it would have been testing a copy. This writes the exact
 * bytes the app hands to the map, and the harness then loads those files.
 *
 * Skipped (not failed) when the dataset is absent, so a clean checkout still
 * runs the suite.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GeoJsonHarnessDump {

    @Test
    fun `dump the real dataset's GeoJSON for the render harness`() {
        val dataset = File("../data/cameras-us.json")
        assumeTrue("dataset not present; skipping dump", dataset.isFile)

        val index = CameraIndex.parse(dataset)
        val (perKind, combined) = buildGeoJson(index)

        val out = File("/tmp/katydid-harness")
        out.mkdirs()
        for ((kind, json) in perKind) {
            File(out, "cam-${kind.name}.geojson").writeText(json)
        }
        File(out, "cam-all.geojson").writeText(combined)

        val summary = buildString {
            append("cameras=").append(index.size).append('\n')
            for ((kind, json) in perKind) {
                append(kind.name).append(' ').append(json.length).append(" bytes\n")
            }
            append("combined ").append(combined.length).append(" bytes\n")
        }
        File(out, "SUMMARY.txt").writeText(summary)
        println("harness dump written to ${out.absolutePath}\n$summary")
    }
}
