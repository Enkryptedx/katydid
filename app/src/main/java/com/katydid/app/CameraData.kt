package com.katydid.app

import android.location.Location
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * One mapped surveillance camera from OpenStreetMap.
 *
 * Held in memory for the life of the screen only — never written to disk,
 * never sent anywhere. Zero retention.
 */
data class SurveillanceCamera(
    val id: Long,
    val latitude: Double,
    val longitude: Double,
    val kind: String?,
    val operator: String?,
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

class OverpassException(message: String) : Exception(message)

/**
 * Minimal Overpass client built on [HttpURLConnection] and `org.json`, both of
 * which ship with the platform — no HTTP or JSON dependency is added.
 */
object OverpassClient {

    /** Exactly the query in the Stage 3 spec, with the centre substituted. */
    fun buildQuery(latitude: Double, longitude: Double): String = buildString {
        append("[out:json][timeout:").append(Tuning.OVERPASS_TIMEOUT_SECONDS).append("];\n")
        append("(node[\"man_made\"=\"surveillance\"](around:")
        append(Tuning.SEARCH_RADIUS_METERS).append(',')
        append(latitude).append(',').append(longitude)
        append("););\n")
        append("out body;")
    }

    suspend fun fetch(
        latitude: Double,
        longitude: Double,
        userAgent: String,
    ): List<SurveillanceCamera> = withContext(Dispatchers.IO) {
        val payload = "data=" + URLEncoder.encode(buildQuery(latitude, longitude), "UTF-8")
        val connection = (URL(Tuning.OVERPASS_ENDPOINT).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = Tuning.CONNECT_TIMEOUT_MS
            readTimeout = Tuning.READ_TIMEOUT_MS
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", userAgent)
        }
        try {
            connection.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            if (code !in 200..299) throw OverpassException("Overpass HTTP $code")
            val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            parse(body)
        } finally {
            connection.disconnect()
        }
    }

    private fun parse(json: String): List<SurveillanceCamera> {
        val elements = JSONObject(json).optJSONArray("elements") ?: return emptyList()
        val cameras = ArrayList<SurveillanceCamera>(elements.length())
        for (index in 0 until elements.length()) {
            val element = elements.optJSONObject(index) ?: continue
            if (element.optString("type") != "node") continue
            val latitude = element.optDouble("lat", Double.NaN)
            val longitude = element.optDouble("lon", Double.NaN)
            if (latitude.isNaN() || longitude.isNaN()) continue
            val tags = element.optJSONObject("tags")
            cameras += SurveillanceCamera(
                id = element.optLong("id"),
                latitude = latitude,
                longitude = longitude,
                kind = tags?.optString("surveillance:type")?.ifBlank { null },
                operator = tags?.optString("operator")?.ifBlank { null },
            )
        }
        return cameras
    }
}

/**
 * Holds the in-memory camera set and decides when an Overpass request is
 * actually allowed.
 *
 * Gates, in order:
 *  - one request in flight at a time;
 *  - the very first request always goes;
 *  - after that, never more often than [Tuning.MIN_FETCH_INTERVAL_MS];
 *  - past that floor, a manual refresh or a previous failure goes through,
 *    and a routine fix only goes once the user has moved
 *    [Tuning.REFETCH_AFTER_MOVE_METERS].
 */
class CameraDataController(private val userAgent: String) {

    /** `null` until a fetch has ever succeeded — not the same as "empty". */
    var cameras by mutableStateOf<List<SurveillanceCamera>?>(null)
        private set

    var lastFetchFailed by mutableStateOf(false)
        private set

    var isFetching by mutableStateOf(false)
        private set

    var lastError by mutableStateOf<String?>(null)
        private set

    private var lastAttemptAt = 0L
    private var lastLatitude = Double.NaN
    private var lastLongitude = Double.NaN
    private var job: Job? = null

    fun refresh(scope: CoroutineScope, latitude: Double, longitude: Double, manual: Boolean) {
        if (job?.isActive == true) return
        val now = SystemClock.elapsedRealtime()
        if (!shouldFetch(now, latitude, longitude, manual)) return

        lastAttemptAt = now
        lastLatitude = latitude
        lastLongitude = longitude
        isFetching = true
        job = scope.launch {
            runCatching { OverpassClient.fetch(latitude, longitude, userAgent) }
                .onSuccess {
                    cameras = it
                    lastFetchFailed = false
                    lastError = null
                }
                .onFailure { failure ->
                    // Keep whatever we already had: a stale RED is still a real
                    // warning. The failure flag stops us claiming "Clear".
                    lastFetchFailed = true
                    lastError = failure.message ?: failure::class.java.simpleName
                }
            isFetching = false
        }
    }

    private fun shouldFetch(
        now: Long,
        latitude: Double,
        longitude: Double,
        manual: Boolean,
    ): Boolean {
        if (lastAttemptAt == 0L) return true
        if (now - lastAttemptAt < Tuning.MIN_FETCH_INTERVAL_MS) return false
        if (manual || lastFetchFailed) return true
        val moved = metersBetween(lastLatitude, lastLongitude, latitude, longitude)
        return moved >= Tuning.REFETCH_AFTER_MOVE_METERS
    }
}
