package com.katydid.maptest

import android.content.Context
import android.util.JsonReader
import android.os.SystemClock

/**
 * Loads the bundled `cameras-us.json` and splits it into one GeoJSON
 * FeatureCollection per [CameraKind].
 *
 * ## Why one collection per kind
 *
 * MapLibre clusters per source. Putting all 197,993 points in a single
 * clustered source would let one family's cluster swallow another's - a plate
 * reader sitting on top of a traffic camera would hide it, and at ALPR's 74%
 * share of the dataset the plate reader would win almost every time. Seven
 * sources means seven independent cluster trees, so a camera can never be
 * hidden by a different kind. (The real app solved the same problem in
 * `clusterInBounds` by keying its cell map on `(kind, cell)` rather than
 * `cell`.)
 *
 * ## Streaming, not a document tree
 *
 * [JsonReader] rather than `JSONArray`: the file is ~9.6 MB and a tree of
 * ~198k objects would spike memory for no benefit. Same choice the real app
 * makes in `CameraIndex.parse`.
 *
 * GeoJSON is built as text per kind. MapLibre's `GeoJsonSource(String, String)`
 * takes raw GeoJSON, which avoids constructing 198k `Feature` objects only to
 * have them serialised again.
 */
object CameraLoader {

    /** One kind's points plus the stats the on-screen readout needs. */
    class Result(
        val geoJsonByKind: Map<CameraKind, String>,
        val countByKind: Map<CameraKind, Int>,
        val total: Int,
        val loadMillis: Long,
    )

    fun load(context: Context, assetName: String = "cameras-us.json"): Result {
        val startedAt = SystemClock.elapsedRealtime()

        // One builder per kind, each an open GeoJSON FeatureCollection.
        val builders = HashMap<CameraKind, StringBuilder>(CameraKind.entries.size)
        val counts = HashMap<CameraKind, Int>(CameraKind.entries.size)
        for (kind in CameraKind.entries) {
            builders[kind] = StringBuilder(1 shl 16).append(
                """{"type":"FeatureCollection","features":["""
            )
            counts[kind] = 0
        }

        var total = 0

        context.assets.open(assetName).use { stream ->
            JsonReader(stream.reader(Charsets.UTF_8)).use { reader ->
                reader.beginArray()
                while (reader.hasNext()) {
                    var latitude = Double.NaN
                    var longitude = Double.NaN
                    var rawType: String? = null

                    reader.beginObject()
                    while (reader.hasNext()) {
                        when (reader.nextName()) {
                            "lat" -> latitude = reader.nextDouble()
                            "lon" -> longitude = reader.nextDouble()
                            "type" -> rawType = reader.nextString()
                            else -> reader.skipValue()
                        }
                    }
                    reader.endObject()

                    if (latitude.isNaN() || longitude.isNaN()) continue

                    // The real app's classifier, copied verbatim. See CameraKind.kt.
                    val kind = classifyCameraType(rawType)
                    val builder = builders.getValue(kind)
                    if (counts.getValue(kind) > 0) builder.append(',')
                    // `k` carries the kind so a tap can name it without a
                    // second lookup. No raw `type` string is stored: it is not
                    // needed to draw or to answer "what is this?".
                    builder.append("""{"type":"Feature","properties":{"k":"""")
                        .append(kind.name)
                        .append(""""},"geometry":{"type":"Point","coordinates":[""")
                        .append(longitude)
                        .append(',')
                        .append(latitude)
                        .append("]}}")
                    counts[kind] = counts.getValue(kind) + 1
                    total++
                }
                reader.endArray()
            }
        }

        val geoJson = HashMap<CameraKind, String>(CameraKind.entries.size)
        for (kind in CameraKind.entries) {
            geoJson[kind] = builders.getValue(kind).append("]}").toString()
        }

        return Result(
            geoJsonByKind = geoJson,
            countByKind = counts,
            total = total,
            loadMillis = SystemClock.elapsedRealtime() - startedAt,
        )
    }
}
