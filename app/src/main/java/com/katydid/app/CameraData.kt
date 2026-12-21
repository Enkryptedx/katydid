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
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max

/**
 * One mapped surveillance camera, as drawn on the map.
 *
 * This is public OpenStreetMap data, not user data. The user's own position is
 * never stored in any of these types and never leaves the device.
 */
data class SurveillanceCamera(
    val latitude: Double,
    val longitude: Double,
    val type: String?,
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
) {
    val size: Int get() = lats.size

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
            if (abs(lats[index] - userLat) > latDelta) continue
            if (longitudeDelta(lons[index], userLon) > lonDelta) continue
            val distance = metersBetween(userLat, userLon, lats[index], lons[index])
            if (distance < best) best = distance
        }
        return if (best <= maxMeters) best else null
    }

    /** Cameras within [radiusMeters], for drawing. Capped at [limit]. */
    fun within(
        userLat: Double,
        userLon: Double,
        radiusMeters: Double,
        limit: Int,
    ): List<SurveillanceCamera> {
        val latDelta = radiusMeters / METERS_PER_DEGREE_LAT
        val lonDelta = radiusMeters / lonMetersPerDegree(userLat)
        val found = ArrayList<SurveillanceCamera>(64)
        for (index in lats.indices) {
            if (found.size >= limit) break
            if (abs(lats[index] - userLat) > latDelta) continue
            if (longitudeDelta(lons[index], userLon) > lonDelta) continue
            if (metersBetween(userLat, userLon, lats[index], lons[index]) > radiusMeters) continue
            found += SurveillanceCamera(lats[index], lons[index], types[index])
        }
        return found
    }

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
        fun parse(file: File): CameraIndex {
            var lats = DoubleArray(4096)
            var lons = DoubleArray(4096)
            var types = arrayOfNulls<String>(4096)
            var count = 0
            // Camera types repeat heavily ("ALPR", "camera"); interning keeps
            // one copy of each instead of 100k equal strings.
            val pool = HashMap<String, String>()

            file.bufferedReader(Charsets.UTF_8).use { source ->
                JsonReader(source).use { reader ->
                    reader.beginArray()
                    while (reader.hasNext()) {
                        var latitude = Double.NaN
                        var longitude = Double.NaN
                        var type: String? = null
                        reader.beginObject()
                        while (reader.hasNext()) {
                            when (reader.nextName()) {
                                "lat" -> latitude = reader.nextDouble()
                                "lon" -> longitude = reader.nextDouble()
                                "type" -> {
                                    val raw = reader.nextString()
                                    type = pool.getOrPut(raw) { raw }
                                }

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
                        }
                        lats[count] = latitude
                        lons[count] = longitude
                        types[count] = type
                        count++
                    }
                    reader.endArray()
                }
            }
            return CameraIndex(lats.copyOf(count), lons.copyOf(count), types.copyOf(count))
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

    private var job: Job? = null

    private val cacheFile: File
        get() = File(context.filesDir, Tuning.DATASET_FILENAME)

    val isStale: Boolean
        get() = updatedAt == 0L ||
            System.currentTimeMillis() - updatedAt > Tuning.DATASET_MAX_AGE_MS

    /**
     * Load whatever is cached, then download if it is missing or stale.
     * Safe to call repeatedly; overlapping work is dropped.
     */
    fun ensureReady(scope: CoroutineScope, force: Boolean = false) {
        if (job?.isActive == true) return
        job = scope.launch {
            isWorking = true
            try {
                if (index == null) {
                    loadCached()
                }
                if (force || index == null || isStale) {
                    download()
                }
            } finally {
                isWorking = false
            }
        }
    }

    private suspend fun loadCached() = withContext(Dispatchers.IO) {
        val file = cacheFile
        if (!file.exists() || file.length() < Tuning.DATASET_MIN_BYTES) return@withContext
        runCatching { CameraIndex.parse(file) }
            .onSuccess {
                index = it
                updatedAt = file.lastModified()
                lastError = null
            }
            .onFailure {
                // A truncated or corrupt cache must not wedge the app.
                file.delete()
                lastError = "cached dataset unreadable"
            }
    }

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
            parsed
        }.onSuccess { parsed ->
            index = parsed
            updatedAt = target.lastModified().takeIf { it > 0L } ?: System.currentTimeMillis()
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
                destination.outputStream().use { output -> input.copyTo(output) }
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
