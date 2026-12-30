package com.katydid.app

import android.content.Context
import android.location.Location
import android.util.JsonReader
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max

/**
 * The buckets the user can switch on and off.
 *
 * OpenStreetMap's `surveillance:type` is free text and the harvested dataset
 * carries well over thirty distinct spellings (`ALPR`, `alpr`, `ALRP`,
 * `camera;radar`, `gun_shot_detection`, `SC511`, …). Collapsing them here
 * once, at parse time, keeps the free text out of every later scan.
 */
enum class CameraKind(
    val label: String,
    val shortLabel: String,
    /**
     * Whether this kind may raise the proximity alert.
     *
     * False for the two enforcement families. A speed or red-light camera is a
     * fixed, signposted, entirely lawful piece of road furniture - buzzing
     * about one would be noise, and worse, it would train the user to ignore
     * the alert that fires for a plate reader. They are map points for now;
     * proximity comes later with travel mode.
     *
     * False for [TRAFFIC] as well, and for a stronger reason: a road-authority
     * traffic-flow camera is not surveillance of the user in any sense they
     * need warning about. It counts cars and feeds a public webcam page.
     * There are roughly ten thousand of them mapped in the US, overwhelmingly
     * on exactly the highways someone is driving when they would least welcome
     * a buzz, so letting them alert would be the single fastest way to make the
     * alert worthless.
     *
     * [CameraIndex.nearestMeters] is the one place this is enforced, so the
     * banner, the verdict and the haptic all inherit it from a single rule.
     */
    val alerts: Boolean = true,
) {
    ALPR("Plate reader (ALPR)", "plate readers"),
    CAMERA("Camera", "cameras"),
    GUNSHOT("Gunshot detector", "gunshot detectors"),
    SPEED("Speed camera", "speed cameras", alerts = false),
    RED_LIGHT("Red-light camera", "red-light cameras", alerts = false),

    /**
     * Traffic / road-monitoring cameras, kept pointedly separate from both the
     * plate readers and the two enforcement families.
     *
     * The label is long on purpose. "Traffic camera" on its own is exactly the
     * phrase a driver uses for a speed camera, so the word "monitoring" is
     * doing real work: it is the difference between a camera that counts cars
     * and a camera that issues a ticket or records a plate. Most of these are
     * the former, and the honest thing is to say which we mean rather than let
     * the user supply the scarier reading.
     *
     * What this bucket is NOT: the harvester excludes every node whose
     * `surveillance:type` names a plate reader, and every node carrying
     * enforcement tagging, before it will emit one of these. 93% of the
     * traffic-zone nodes in the US are plate readers; they stay [ALPR].
     */
    // "road-monitoring" rather than "DOT": about 9% of these are Canadian
    // municipal cameras (Montreal, Ottawa), and a US state Department of
    // Transportation is the wrong name for a Ville de Montreal camera. The
    // category describes what the camera watches, which is true everywhere,
    // instead of who is presumed to own it.
    TRAFFIC("Traffic / road-monitoring camera", "traffic cams", alerts = false),
    OTHER("Other / unspecified", "other");

    /**
     * The label for a count: "1 camera", "2 cameras". The plural is the
     * stored [shortLabel]; the singular drops the final s, except for kinds
     * whose plural is irregular in English (none here, but the branch is
     * explicit so a future "lens" cannot become "len").
     */
    fun countLabel(count: Int): String = if (count == 1) SINGULAR[this] ?: shortLabel.removeSuffix("s") else shortLabel

    companion object {
        private val SINGULAR: Map<CameraKind, String> by lazy {
            entries.associateWith { k ->
                when (k) {
                    ALPR -> "plate reader"
                    CAMERA -> "camera"
                    GUNSHOT -> "gunshot detector"
                    SPEED -> "speed camera"
                    RED_LIGHT -> "red-light camera"
                    TRAFFIC -> "traffic cam"
                    OTHER -> "other"
                }
            }
        }
    }
}

/**
 * Sorts one raw `surveillance:type` string into a [CameraKind].
 *
 * Order matters: a node tagged `ALPR;camera` is a plate reader that also
 * happens to be a camera, and the plate reader is the part worth warning
 * about, so plate-reader and gunshot matches are tested before the generic
 * camera match.
 *
 * Values that only describe the *zone* (`public`, `private`, `outdoor`,
 * `indoor`) say nothing about the device, so they land in [CameraKind.OTHER]
 * rather than being promoted to a camera we were never told about.
 */
fun classifyCameraType(type: String?): CameraKind {
    val value = type?.lowercase()?.trim()
    if (value.isNullOrEmpty()) return CameraKind.OTHER
    // "alrp" is a recurring transposition in the source data; "anpr" is the
    // British spelling of the same device.
    if (value.contains("alpr") || value.contains("alrp") || value.contains("anpr")) {
        return CameraKind.ALPR
    }
    // Acoustic gunshot detection, across the spellings OSM actually carries
    // plus the near-misses it plausibly will.
    //
    // Measured against the shipped dataset before and after: the five
    // additions below move ZERO existing entries, because none of those
    // spellings is present yet. They are here so the next harvest does not
    // quietly drop a detector into "other" over a hyphen - `shot_spotter`,
    // `gun-shot_detector` and `gunfire_locator` are all one editor's keystroke
    // away from the forms already in the file.
    //
    // Note what is NOT here: a bare "microphone". Two entries carry it, and a
    // microphone is not necessarily a gunshot detector - it could be an
    // intercom or a weather station. Guessing would put two unknown devices
    // into a category that implies acoustic surveillance of a specific kind.
    if (value.contains("gunshot") || value.contains("gun_shot") ||
        value.contains("gun shot") || value.contains("gun-shot") ||
        value.contains("shotspotter") || value.contains("shot_spotter") ||
        value.contains("shot spotter") || value.contains("gunfire") ||
        value.contains("acoustic_detection")
    ) {
        return CameraKind.GUNSHOT
    }
    // The two reserved strings the enforcement harvester emits, and ONLY those.
    //
    // Matching the full `red_light_camera` / `speed_camera` rather than a
    // looser `red_light` or `speed` is deliberate and was checked against the
    // shipped dataset: 377 existing entries carry something speed- or
    // red-light-ish (`red_light`, `Speed Camera`, `camera;radar`, `traffic`),
    // and a looser rule would silently move them out of the buckets they have
    // always been in. Against these exact strings, zero existing entries
    // reclassify - the two rules can only ever catch rows this app's own
    // harvester wrote.
    //
    // Tested before the generic camera rule below, because both strings
    // contain the word "camera" and would otherwise be swallowed by it.
    if (value.contains("red_light_camera")) return CameraKind.RED_LIGHT
    if (value.contains("speed_camera")) return CameraKind.SPEED
    // The reserved string the traffic harvester emits, and ONLY that.
    //
    // Reserving the full `traffic_monitoring_camera` rather than matching a bare
    // "traffic" is the same discipline as the two rules above, and it was
    // measured over the shipped file the same way: 110 existing entries carry
    // something traffic-ish (`traffic` x102, `traffic_detection` x7,
    // `traffic camera` x1), and a looser rule would have moved every one of
    // them out of the bucket it has always been in. Against this exact string,
    // zero existing entries reclassify - verified across all 197,354 rows by
    // `build_traffic_camera_dataset.py --verify-no-reclassify`.
    //
    // Those 110 stay [CameraKind.CAMERA], which is the right answer: their tag
    // says the device watches traffic, but nothing in it rules out a plate
    // reader, and promoting them into a category that never alerts on the
    // strength of one ambiguous word would be a guess with a safety cost.
    //
    // Tested before the generic camera rule below, because the string contains
    // the word "camera" and would otherwise be swallowed by it.
    if (value.contains("traffic_monitoring_camera")) return CameraKind.TRAFFIC
    if (value.contains("camera") || value.contains("webcam") ||
        value.contains("ptz") || value.contains("pan tilt zoom") ||
        value.contains("red_light") || value.contains("traffic")
    ) {
        return CameraKind.CAMERA
    }
    return CameraKind.OTHER
}

/**
 * [CameraKind.alerts] by ordinal.
 *
 * A flat array rather than an enum lookup because [CameraIndex.nearestMeters]
 * touches this once per point on a linear pass over ~200k points, and that pass
 * runs on every viewport settle.
 */
private val KIND_ALERTS: BooleanArray =
    BooleanArray(CameraKind.entries.size) { CameraKind.entries[it].alerts }

/**
 * One mapped surveillance camera, as drawn on the map.
 *
 * This is public OpenStreetMap data, not user data. The user's own position is
 * never stored in any of these types and never leaves the device.
 */
/**
 * The optional extras the newer dataset carries.
 *
 * Both are nullable because the dataset ALREADY on people's phones has
 * neither - it predates the header and the per-row fields entirely. A phone
 * that never refreshes must keep working, so absence is a normal state here
 * rather than an error.
 *
 * Operator is deliberately absent: no operator name ships in the dataset.
 */
/** A dataset row resolved by index: the camera plus its extras. */
data class CameraRow(
    val index: Int,
    val camera: SurveillanceCamera,
    val details: CameraDetails,
)

data class CameraDetails(
    val maker: String?,
    val directions: IntArray?,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CameraDetails) return false
        return maker == other.maker && directions.contentEquals(other.directions)
    }

    override fun hashCode(): Int =
        31 * (maker?.hashCode() ?: 0) + (directions?.contentHashCode() ?: 0)
}

data class SurveillanceCamera(
    val latitude: Double,
    val longitude: Double,
    val type: String?,
    val kind: CameraKind,
)

/**
 * One drawable map item: either a single camera, a stack of coincident
 * cameras, or a cluster standing in for many.
 *
 * [label] is formatted when the cluster is built, off the draw thread, so the
 * draw pass never allocates a string.
 */
data class CameraCluster(
    /** Centroid of the members, which is where the circle is drawn. */
    val latitude: Double,
    val longitude: Double,
    val count: Int,
    val label: String,
    /** The first member: supplies the per-type colour and the tap popup. */
    val representative: SurveillanceCamera,
    /**
     * True when every member sits on effectively the same spot. Those are
     * drawn as one normal per-type pin with an "N here" badge rather than as a
     * cluster circle, because they are not a region worth zooming into - they
     * really are one location with several cameras on it.
     */
    val tight: Boolean,
)

/**
 * One viewport scan: what to draw, plus the true total in view.
 *
 * Both come out of a single pass, because the count is only honest if it is
 * measured over the same filter and the same bounds as the markers.
 */
data class CameraViewport(
    val clusters: List<CameraCluster>,
    val total: Int,
    /** The cluster cap was hit; the total is still exact. */
    val truncated: Boolean,
    /**
     * How many of each kind are in view, counted over the same bounds and the
     * same filter as [total].
     *
     * Exists so the filter panel can say "cameras: 0 in view" rather than
     * leaving the user to conclude the layer is broken when their area simply
     * has none - which is exactly the wrong conclusion to invite in an app
     * about surveillance. A kind switched off reports 0 here, because it is
     * genuinely not in view.
     */
    val perKind: Map<CameraKind, Int>,
)

/** Great-circle distance in metres, via the platform's own implementation. */
fun metersBetween(
    fromLat: Double,
    fromLon: Double,
    toLat: Double,
    toLon: Double,
): Double {
    val out = FloatArray(1)
    Location.distanceBetween(fromLat, fromLon, toLat, toLon, out)
    return out[0].toDouble()
}

private const val METERS_PER_DEGREE_LAT = 111_320.0

/**
 * The downloaded dataset, held as parallel primitive arrays.
 *
 * A list of ~100k boxed objects would cost several times the memory and churn
 * the GC on every scan; three flat arrays stay compact and let the bounding-box
 * prefilter run as plain double comparisons.
 *
 * Every method here is pure local computation. Nothing in this class performs
 * I/O or takes a network call, which is what makes "your location never leaves
 * the device" checkable rather than a claim.
 */
class CameraIndex(
    private val lats: DoubleArray,
    private val lons: DoubleArray,
    private val types: Array<String?>,
    private val kinds: ByteArray,
    /**
     * Index into [makers] per camera, or -1 for none.
     *
     * Defaulted so every existing construction site - and every existing
     * test - keeps compiling and keeps meaning exactly what it meant.
     */
    private val makerIndex: IntArray = IntArray(lats.size) { -1 },
    /** Compass bearings per camera, or null when the data has none. */
    private val directions: Array<IntArray?> = arrayOfNulls(lats.size),
    /** The manufacturer lookup table from the dataset header. */
    private val makers: List<String> = emptyList(),
    /**
     * Whether the FILE this came from carries the details header at all.
     *
     * The distinction the card depends on. A new-format file with no bearing
     * on a given row means "this camera's direction is not recorded"; an
     * old-format file means "this phone's copy predates directions entirely",
     * and the honest answer there is to offer an update rather than to make a
     * claim about the camera.
     *
     * False by default, because the dataset already on people's phones has no
     * header and absence must never be mistaken for knowledge.
     */
    val hasDetails: Boolean = false,
    /**
     * The date the DATA was harvested, read from the file's own header.
     *
     * Null for a file that predates the field. That is the honest answer for
     * an older download: it knows the day it arrived and nothing more, and
     * the day it arrived is not the day the data was gathered.
     */
    val dataDate: String? = null,
) {
    val size: Int get() = lats.size

    /**
     * Walks every camera once: latitude, longitude, kind.
     *
     * Added for the MapLibre map, which needs the points as GeoJSON rather
     * than as pre-built clusters - MapLibre does its own clustering. Kept as a
     * callback instead of exposing the arrays so the parallel-array layout
     * stays an implementation detail and nothing outside can retain or mutate
     * them.
     */
    /**
     * Maker and bearings for the camera at this exact position, or null.
     *
     * Looked up by coordinate because that is all a tapped map feature
     * carries. The dataset rounds to five decimals (~1.1 m), so an exact-ish
     * match is the right test; the epsilon only absorbs float round-tripping
     * through GeoJSON.
     */
    fun detailsAt(latitude: Double, longitude: Double): CameraDetails? {
        for (i in lats.indices) {
            if (abs(lats[i] - latitude) < 1e-6 && abs(lons[i] - longitude) < 1e-6) {
                val maker = makerIndex[i].takeIf { it >= 0 && it < makers.size }
                    ?.let { makers[it] }
                return CameraDetails(maker = maker, directions = directions[i])
            }
        }
        return null
    }

    fun forEachCamera(action: (Int, Double, Double, CameraKind, String?) -> Unit) {
        val kindValues = CameraKind.entries
        for (i in lats.indices) {
            // The ROW INDEX travels with every feature. That index is how a
            // tap finds its camera again - see rowAt.
            action(i, lats[i], lons[i], kindValues[kinds[i].toInt()], types[i])
        }
    }

    /**
     * The camera at a dataset row, resolved by INDEX rather than by position.
     *
     * ## Why not by coordinate
     *
     * `queryRenderedFeatures` returns coordinates that have been through tile
     * encoding, so they are quantised to the tile grid and do NOT equal the
     * dataset's values. Matching within 1e-6 degrees therefore missed most of
     * the time - simulated over 20,000 plate readers, 96% of lookups failed
     * at MapLibre zoom 12, 82% at 13, 30% at 14 - and the card then claimed
     * "Direction not listed" for cameras whose direction is perfectly well
     * known. Worse, a position carrying several rows returned whichever came
     * first, so an ALPR could show a traffic camera's maker.
     *
     * An index is exact, cheap and cannot collide. It also gives the card the
     * row's TRUE coordinates, which matter for the distance line and for
     * centring.
     */
    fun rowAt(index: Int): CameraRow? {
        if (index < 0 || index >= lats.size) return null
        val maker = makerIndex[index].takeIf { it >= 0 && it < makers.size }?.let { makers[it] }
        return CameraRow(
            index = index,
            camera = SurveillanceCamera(
                latitude = lats[index],
                longitude = lons[index],
                type = types[index],
                kind = CameraKind.entries[kinds[index].toInt()],
            ),
            details = CameraDetails(maker = maker, directions = directions[index]),
        )
    }

    /** True when two rows sit on exactly the same dataset coordinates. */
    fun samePosition(a: Int, b: Int): Boolean {
        if (a < 0 || b < 0 || a >= lats.size || b >= lats.size) return false
        return lats[a] == lats[b] && lons[a] == lons[b]
    }

    /**
     * Distance in metres to the nearest camera within [maxMeters], or null if
     * there is none that close.
     *
     * The box fully contains the circle of radius [maxMeters], so the minimum
     * found inside the box is the true nearest whenever it is within range.
     */
    fun nearestMeters(userLat: Double, userLon: Double, maxMeters: Double): Double? {
        val latDelta = maxMeters / METERS_PER_DEGREE_LAT
        val lonDelta = maxMeters / lonMetersPerDegree(userLat)
        var best = Double.MAX_VALUE
        for (index in lats.indices) {
            // Enforcement cameras are mapped and drawn but never alert - see
            // CameraKind.alerts. Skipping them here is what keeps the banner,
            // the verdict and the haptic computed over exactly the same set of
            // points as before these two kinds existed.
            if (!KIND_ALERTS[kinds[index].toInt()]) continue
            if (abs(lats[index] - userLat) > latDelta) continue
            if (longitudeDelta(lons[index], userLon) > lonDelta) continue
            val distance = metersBetween(userLat, userLon, lats[index], lons[index])
            if (distance < best) best = distance
        }
        return if (best <= maxMeters) best else null
    }

    /**
     * Clusters everything inside the current map viewport whose kind is
     * switched on, onto a geographic grid of [cellLatDeg] x [cellLonDeg].
     *
     * The aggregation happens *inside* the scan: points are folded into cell
     * accumulators as they are visited, so a state-wide viewport holding
     * 100k cameras produces a few hundred small cluster objects and never
     * builds a list of 100k. That is the difference between this and handing a
     * clusterer the whole dataset.
     *
     * A plain linear pass over primitive arrays: at ~200k points the
     * comparisons are primitive doubles and a full scan costs a couple of
     * milliseconds, which is cheaper than maintaining a spatial tree that
     * would have to be rebuilt on every dataset refresh. It runs off the main
     * thread on each viewport settle, never per frame.
     */
    fun clusterInBounds(
        south: Double,
        north: Double,
        west: Double,
        east: Double,
        allowed: Set<CameraKind>,
        cellLatDeg: Double,
        cellLonDeg: Double,
        maxClusters: Int,
        /** The turned screen, when the map is not north-up; see MapBounds.quad. */
        quad: ViewQuad? = null,
    ): CameraViewport {
        if (allowed.isEmpty()) {
            return CameraViewport(emptyList(), 0, false, emptyMap())
        }
        // osmdroid reports a box that straddles the antimeridian as west > east.
        val wraps = west > east
        val latCell = if (cellLatDeg > 0.0) cellLatDeg else 1e-7
        val lonCell = if (cellLonDeg > 0.0) cellLonDeg else 1e-7

        // One cell map per kind, so a cell is keyed by (kind, cell) rather
        // than by cell alone.
        //
        // Keying by cell alone is what let a plate reader standing in a cell
        // speak for a camera sharing it: the slot took the FIRST point to land
        // in it as its representative, and since array order is latitude
        // order, which kind won was decided by which happened to sit further
        // south. With ALPR making up three quarters of the dataset, the coin
        // was heavily weighted, and the camera simply vanished under an orange
        // pin. Splitting the grid by kind means each kind always gets its own
        // marker in its own colour, and a cluster's members are now guaranteed
        // to be the same kind as the representative that colours it.
        //
        // An array of maps rather than a composite key: no per-point
        // allocation, and no risk of packing a kind into the 64-bit cell key
        // that already spends 32 bits on the row and 32 on the column.
        val kindCount = CameraKind.entries.size
        val slotOfCell = Array(kindCount) { HashMap<Long, Int>(128) }
        val perKind = IntArray(kindCount)
        var capacity = 256
        var sumLat = DoubleArray(capacity)
        var sumLon = DoubleArray(capacity)
        var minLat = DoubleArray(capacity)
        var maxLat = DoubleArray(capacity)
        var minLon = DoubleArray(capacity)
        var maxLon = DoubleArray(capacity)
        var counts = IntArray(capacity)
        var firstIndex = IntArray(capacity)
        var slots = 0
        var total = 0
        var truncated = false

        for (index in lats.indices) {
            val latitude = lats[index]
            if (latitude < south || latitude > north) continue
            val longitude = lons[index]
            val inside = if (wraps) {
                longitude >= west || longitude <= east
            } else {
                longitude >= west && longitude <= east
            }
            if (!inside) continue
            // The box is the cheap first cut; the turned screen is the truth.
            if (quad != null && !quad.contains(latitude, longitude)) continue
            val kindOrdinal = kinds[index].toInt()
            if (CameraKind.entries[kindOrdinal] !in allowed) continue
            total++
            perKind[kindOrdinal]++

            val key = cellKey(latitude, longitude, latCell, lonCell)
            val existing = slotOfCell[kindOrdinal][key]
            if (existing != null) {
                counts[existing]++
                sumLat[existing] += latitude
                sumLon[existing] += longitude
                if (latitude < minLat[existing]) minLat[existing] = latitude
                if (latitude > maxLat[existing]) maxLat[existing] = latitude
                if (longitude < minLon[existing]) minLon[existing] = longitude
                if (longitude > maxLon[existing]) maxLon[existing] = longitude
                continue
            }
            if (slots >= maxClusters) {
                // Keep counting: the in-view total stays exact even once we
                // stop making new cells.
                truncated = true
                continue
            }
            if (slots == capacity) {
                capacity *= 2
                sumLat = sumLat.copyOf(capacity)
                sumLon = sumLon.copyOf(capacity)
                minLat = minLat.copyOf(capacity)
                maxLat = maxLat.copyOf(capacity)
                minLon = minLon.copyOf(capacity)
                maxLon = maxLon.copyOf(capacity)
                counts = counts.copyOf(capacity)
                firstIndex = firstIndex.copyOf(capacity)
            }
            sumLat[slots] = latitude
            sumLon[slots] = longitude
            minLat[slots] = latitude
            maxLat[slots] = latitude
            minLon[slots] = longitude
            maxLon[slots] = longitude
            counts[slots] = 1
            firstIndex[slots] = index
            slotOfCell[kindOrdinal][key] = slots
            slots++
        }

        val clusters = ArrayList<CameraCluster>(slots)
        for (slot in 0 until slots) {
            val count = counts[slot]
            val tight = (maxLat[slot] - minLat[slot]) <= Tuning.STACK_SPREAD_DEG &&
                (maxLon[slot] - minLon[slot]) <= Tuning.STACK_SPREAD_DEG
            clusters += CameraCluster(
                latitude = sumLat[slot] / count,
                longitude = sumLon[slot] / count,
                count = count,
                // Formatted here, never in the draw loop.
                label = if (count > 1) String.format(Locale.US, "%,d", count) else "",
                representative = cameraAt(firstIndex[slot]),
                tight = tight,
            )
        }
        return CameraViewport(
            clusters = clusters,
            total = total,
            truncated = truncated,
            perKind = CameraKind.entries.associateWith { perKind[it.ordinal] },
        )
    }

    private fun cellKey(
        latitude: Double,
        longitude: Double,
        cellLatDeg: Double,
        cellLonDeg: Double,
    ): Long {
        val row = floor(latitude / cellLatDeg).toLong()
        val column = floor(longitude / cellLonDeg).toLong()
        return (row shl 32) xor (column and 0xFFFFFFFFL)
    }

    private fun cameraAt(index: Int) = SurveillanceCamera(
        latitude = lats[index],
        longitude = lons[index],
        type = types[index],
        kind = CameraKind.entries[kinds[index].toInt()],
    )

    private fun lonMetersPerDegree(latitude: Double): Double =
        max(METERS_PER_DEGREE_LAT * cos(Math.toRadians(latitude)), 1.0)

    /** Wrap-aware, so the Aleutians do not fall off the edge of the filter. */
    private fun longitudeDelta(a: Double, b: Double): Double {
        val raw = abs(a - b)
        return if (raw > 180.0) 360.0 - raw else raw
    }

    companion object {
        /**
         * Streams the array with [JsonReader] rather than building a document
         * tree: the file is a few MB and a tree of ~100k objects would spike
         * memory for no benefit.
         */
        /**
         * The harvest date from the file's header, without reading a single
         * camera row.
         *
         * The header is the first object in the array, so this opens the
         * array, reads that one object and stops - a few hundred bytes rather
         * than twelve megabytes. Parsing the whole file for one field, as the
         * first version did, meant reading the list twice on every start.
         *
         * Null for a file with no date and for an unreadable one, which puts
         * both on exactly the same path as a file that predates the field.
         */
        fun readDataDate(file: File): String? = runCatching {
            file.bufferedReader(Charsets.UTF_8).use { source ->
                JsonReader(source).use { reader ->
                    reader.beginArray()
                    if (!reader.hasNext()) return@use null
                    reader.beginObject()
                    var found: String? = null
                    while (reader.hasNext()) {
                        if (reader.nextName() == "date") {
                            found = reader.nextString()
                        } else {
                            reader.skipValue()
                        }
                    }
                    reader.endObject()
                    found
                }
            }
        }.getOrNull()

        fun parse(file: File): CameraIndex =
            file.bufferedReader(Charsets.UTF_8).use { parse(it) }

        /** The same parser over a stream, for the copy built into the APK. */
        fun parse(input: java.io.InputStream): CameraIndex =
            input.bufferedReader(Charsets.UTF_8).use { parse(it) }

        fun parse(source: java.io.Reader): CameraIndex {
            var lats = DoubleArray(4096)
            var lons = DoubleArray(4096)
            var types = arrayOfNulls<String>(4096)
            var kinds = ByteArray(4096)
            var count = 0
            // Camera types repeat heavily ("ALPR", "camera"); interning keeps
            // one copy of each instead of 100k equal strings.
            val pool = HashMap<String, String>()
            var makerIdx = IntArray(4096) { -1 }
            var dirs = arrayOfNulls<IntArray>(4096)
            // The manufacturer lookup table, if this file carries one.
            //
            // BACK-COMPATIBILITY: the dataset already on people's phones has
            // no header object and no m/d fields at all. Everything here is
            // optional by construction - an older file simply leaves the
            // table empty and every row's maker and bearings null, which is a
            // normal state the card is written to expect.
            val makers = ArrayList<String>()
            // Set by the header object, which is how we know this file is
            // new enough to carry directions and makers at all.
            var sawDetailsHeader = false
            var headerDate: String? = null

            run {
                JsonReader(source).use { reader ->
                    reader.beginArray()
                    while (reader.hasNext()) {
                        var latitude = Double.NaN
                        var longitude = Double.NaN
                        var type: String? = null
                        var maker = -1
                        var bearings: IntArray? = null
                        reader.beginObject()
                        while (reader.hasNext()) {
                            when (reader.nextName()) {
                                "lat" -> latitude = reader.nextDouble()
                                "lon" -> longitude = reader.nextDouble()
                                "type" -> {
                                    val raw = reader.nextString()
                                    type = pool.getOrPut(raw) { raw }
                                }

                                "m" -> maker = reader.nextInt()
                                "d" -> {
                                    val list = ArrayList<Int>(2)
                                    reader.beginArray()
                                    while (reader.hasNext()) list.add(reader.nextInt())
                                    reader.endArray()
                                    if (list.isNotEmpty()) bearings = list.toIntArray()
                                }

                                // The lookup-table header: an object with no
                                // lat/lon, which the row filter below drops.
                                "tables" -> {
                                    sawDetailsHeader = true
                                    reader.beginObject()
                                    while (reader.hasNext()) {
                                        if (reader.nextName() == "mf") {
                                            reader.beginArray()
                                            while (reader.hasNext()) makers.add(reader.nextString())
                                            reader.endArray()
                                        } else {
                                            reader.skipValue()
                                        }
                                    }
                                    reader.endObject()
                                }

                                // The harvest date, beside the tables in the
                                // same header object. Older files have none.
                                "date" -> headerDate = runCatching { reader.nextString() }
                                    .getOrElse { reader.skipValue(); null }

                                else -> reader.skipValue()
                            }
                        }
                        reader.endObject()
                        if (latitude.isNaN() || longitude.isNaN()) continue

                        if (count == lats.size) {
                            val grown = lats.size * 2
                            lats = lats.copyOf(grown)
                            lons = lons.copyOf(grown)
                            types = types.copyOf(grown)
                            kinds = kinds.copyOf(grown)
                            makerIdx = makerIdx.copyOf(grown)
                            dirs = dirs.copyOf(grown)
                        }
                        makerIdx[count] = maker
                        dirs[count] = bearings
                        lats[count] = latitude
                        lons[count] = longitude
                        types[count] = type
                        // Classified once here, so no viewport scan or filter
                        // check ever touches the raw string again.
                        kinds[count] = classifyCameraType(type).ordinal.toByte()
                        count++
                    }
                    reader.endArray()
                }
            }
            return CameraIndex(
                lats.copyOf(count),
                lons.copyOf(count),
                types.copyOf(count),
                kinds.copyOf(count),
                makerIdx.copyOf(count),
                dirs.copyOf(count),
                makers,
                sawDetailsHeader,
                headerDate,
            )
        }
    }
}

class DatasetException(message: String) : Exception(message)

/**
 * Owns the cached camera dataset: load it, and fetch a fresh copy when the
 * cached one is missing or older than [Tuning.DATASET_MAX_AGE_MS].
 *
 * The download is a plain GET of [Tuning.DATASET_URL] — the same URL, with the
 * same bytes, for every user on every device. No query string, no request body,
 * no identifier, and above all no coordinates. The server learns only that some
 * IP asked for a public file.
 */
class CameraDatasetRepository(private val context: Context) {

    var index by mutableStateOf<CameraIndex?>(null)
        private set

    /** Cache file mtime, or 0 when there is no cached copy. */
    var updatedAt by mutableStateOf(0L)
        private set

    var isWorking by mutableStateOf(false)
        private set

    var lastError by mutableStateOf<String?>(null)
        private set

    /** True while the list in use is the copy built into the APK. */
    var usingBuiltIn by mutableStateOf(false)
        private set

    /**
     * The date the DATA was harvested, read from the file itself.
     *
     * Null for a downloaded list old enough to predate the header field: it
     * genuinely does not know, and the day it arrived is not an answer.
     */
    var dataDate by mutableStateOf<String?>(null)
        private set

    /** The day a downloaded list arrived, which is a different fact. */
    var downloadedOn by mutableStateOf<String?>(null)
        private set

    /** Set when a damaged download was replaced by the built-in copy. */
    var fellBackToBuiltIn by mutableStateOf(false)
        private set

    private var job: Job? = null

    private val cacheFile: File
        get() = File(context.filesDir, Tuning.DATASET_FILENAME)

    /**
     * Which URL the cached copy came from.
     *
     * A sidecar rather than a preference, so it cannot drift away from the file
     * it describes: both live in `filesDir` and are written together.
     */
    private val sourceFile: File
        get() = File(context.filesDir, "${Tuning.DATASET_FILENAME}.src")

    /**
     * True when the cached copy was fetched from a different URL than the one
     * this build points at.
     *
     * **This is the fix for "the new dataset never arrives".** Cache staleness
     * used to be age alone, so a build that changed [Tuning.DATASET_URL] - a
     * branch-pointed test build, or the repoint after a dataset merge - would
     * load the previous build's cached file and keep it for up to
     * [Tuning.DATASET_MAX_AGE_MS]. Reinstalling does not clear `filesDir`, so
     * the app sat on data from the old URL and every count derived from the new
     * rows honestly read zero. The symptom looked like a broken counter; the
     * cause was that the rows were never downloaded.
     */
    private val sourceChanged: Boolean
        get() = runCatching {
            !sourceFile.exists() || sourceFile.readText().trim() != Tuning.DATASET_URL
        }.getOrDefault(true)

    val isStale: Boolean
        get() = updatedAt == 0L ||
            sourceChanged ||
            System.currentTimeMillis() - updatedAt > Tuning.DATASET_MAX_AGE_MS

    /**
     * Load whatever is cached, then download if it is missing or stale.
     * Safe to call repeatedly; overlapping work is dropped.
     */
    /**
     * Set when a refresh was wanted but a Settings switch said no, so the
     * screen can say why the list is old instead of silently keeping it.
     */
    var blockedBySettings: Boolean = false
        private set

    fun ensureReady(scope: CoroutineScope, force: Boolean = false) {
        if (job?.isActive == true) return
        job = scope.launch {
            isWorking = true
            try {
                if (index == null) {
                    loadCached()
                }
                if (force || index == null || isStale) {
                    // The only network call in the app that can run without
                    // a tap. "Update" (force) is a tap and needs only the
                    // master switch; the automatic refresh needs its own
                    // switch as well. See Settings.
                    val allowed = if (force) Settings.mayConnectOnTap(context) else Settings.mayAutoUpdateCameras(context)
                    blockedBySettings = !allowed
                    if (allowed) download()
                }
            } finally {
                isWorking = false
            }
        }
        job?.let { OfflineSwitch.register(it) }
    }

    /**
     * Loads whichever camera list is newer: the copy built into the APK, or
     * one that has been downloaded.
     *
     * A first run with no internet used to get an empty map, because the
     * list only existed as a download. The built-in copy fixes that. A
     * phone that has since downloaded a newer list keeps using it; if that
     * download will not parse it is deleted and the built-in copy takes
     * over, with [fellBackToBuiltIn] set so the screen can say so rather
     * than quietly showing older data.
     */
    private suspend fun loadCached() = withContext(Dispatchers.IO) {
        val builtIn = BuiltInCameras.meta(context)
        val file = cacheFile
        val haveDownload = file.exists() && file.length() >= Tuning.DATASET_MIN_BYTES
        val downloadedAt = if (haveDownload) file.lastModified() else 0L
        // When both carry a harvest date, that is what decides - not which
        // file was written to disk more recently.
        val downloadDate = if (haveDownload) CameraIndex.readDataDate(file) else null
        if (haveDownload && builtIn != null && downloadDate != null) {
            val useDownload = downloadDate > builtIn.date
            if (useDownload) {
                val parsed = runCatching { CameraIndex.parse(file) }.getOrNull()
                if (parsed != null) {
                    index = parsed
                    updatedAt = downloadedAt
                    dataDate = parsed.dataDate
                    downloadedOn = isoDate(downloadedAt)
                    usingBuiltIn = false
                    fellBackToBuiltIn = false
                    lastError = null
                    return@withContext
                }
            } else {
                if (loadBuiltIn(builtIn)) return@withContext
            }
        }
        val downloadIsNewer = DatasetWording.pick(
            builtInEpochMs = builtIn?.epochMs,
            downloadEpochMs = if (haveDownload) downloadedAt else null,
        ) == DatasetWording.Use.DOWNLOAD

        if (downloadIsNewer) {
            val parsed = runCatching { CameraIndex.parse(file) }.getOrNull()
            if (parsed != null) {
                index = parsed
                updatedAt = downloadedAt
                // From the file's own header, never from the day it arrived.
                dataDate = parsed.dataDate
                downloadedOn = isoDate(downloadedAt)
                usingBuiltIn = false
                fellBackToBuiltIn = false
                lastError = null
                return@withContext
            }
            file.delete()
            if (loadBuiltIn(builtIn)) {
                fellBackToBuiltIn = true
                lastError = null
            } else {
                lastError = "cached dataset unreadable"
            }
            return@withContext
        }

        if (loadBuiltIn(builtIn)) return@withContext

        // No readable built-in copy (should not happen): use whatever was
        // downloaded, even though it is older.
        if (haveDownload) {
            runCatching { CameraIndex.parse(file) }
                .onSuccess {
                    index = it
                    updatedAt = downloadedAt
                    dataDate = it.dataDate
                    downloadedOn = isoDate(downloadedAt)
                    usingBuiltIn = false
                    lastError = null
                }
                .onFailure {
                    file.delete()
                    lastError = "cached dataset unreadable"
                }
        }
    }

    /** Reads the built-in list; true when it is now the one in use. */
    private fun loadBuiltIn(meta: BuiltInCameras.Meta?): Boolean {
        if (meta == null) return false
        val parsed = BuiltInCameras.parse(context) ?: return false
        index = parsed
        updatedAt = meta.epochMs
        dataDate = meta.date
        downloadedOn = null
        usingBuiltIn = true
        return true
    }

    private fun isoDate(epochMs: Long): String =
        java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
            .format(java.util.Date(epochMs))

    private suspend fun download() = withContext(Dispatchers.IO) {
        val target = cacheFile
        val temp = File(target.parentFile, "${Tuning.DATASET_FILENAME}.part")
        runCatching {
            fetchTo(temp)
            // Parse BEFORE replacing the good copy, so a half-served or
            // error-page response can never evict working data.
            val parsed = CameraIndex.parse(temp)
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
            // Written only after the parse succeeded and the file is in place,
            // so a failed download can never claim to be this URL's copy.
            runCatching { sourceFile.writeText(Tuning.DATASET_URL) }
            parsed
        }.onSuccess { parsed ->
            index = parsed
            updatedAt = target.lastModified().takeIf { it > 0L } ?: System.currentTimeMillis()
            dataDate = parsed.dataDate
            downloadedOn = isoDate(updatedAt)
            usingBuiltIn = false
            fellBackToBuiltIn = false
            lastError = null
        }.onFailure { failure ->
            temp.delete()
            lastError = describe(failure)
        }
    }

    private fun fetchTo(destination: File) {
        val connection = (URL(Tuning.DATASET_URL).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = Tuning.CONNECT_TIMEOUT_MS
            readTimeout = Tuning.READ_TIMEOUT_MS
            setRequestProperty("Accept", "application/json")
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) throw DatasetException("HTTP $code")
            destination.parentFile?.mkdirs()
            connection.inputStream.use { input ->
                destination.outputStream().use { output ->
                    // Buffered copy with the master switch checked per
                    // buffer, so turning it on mid-update stops the fetch
                    // here. The cached list is untouched: this writes to a
                    // temp file that is only moved into place on success.
                    val buffer = ByteArray(1 shl 16)
                    while (true) {
                        OfflineSwitch.checkInLoop()
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                    }
                }
            }
            if (destination.length() < Tuning.DATASET_MIN_BYTES) {
                throw DatasetException("response too small (${destination.length()} bytes)")
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun describe(failure: Throwable): String = when (failure) {
        is SocketTimeoutException -> "download timed out"
        is UnknownHostException -> "no network"
        is DatasetException -> failure.message ?: "download failed"
        else -> failure.message?.take(60) ?: failure::class.java.simpleName
    }
}
