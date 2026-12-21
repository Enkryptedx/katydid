package com.katydid.app

import android.location.Location
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder
import java.net.UnknownHostException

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

    /**
     * Tries each endpoint in [Tuning.OVERPASS_ENDPOINTS] in turn, falling
     * through on any failure — 5xx, 429, a timeout, an unreachable host, or a
     * 200 that is not actually JSON. Only when every endpoint has failed does
     * this throw, and the thrown message names what each one did.
     */
    suspend fun fetch(
        latitude: Double,
        longitude: Double,
        userAgent: String,
    ): List<SurveillanceCamera> = withContext(Dispatchers.IO) {
        val payload = "data=" + URLEncoder.encode(buildQuery(latitude, longitude), "UTF-8")
        val failures = ArrayList<String>(Tuning.OVERPASS_ENDPOINTS.size)
        var result: List<SurveillanceCamera>? = null

        for ((index, endpoint) in Tuning.OVERPASS_ENDPOINTS.withIndex()) {
            try {
                result = requestFrom(endpoint, payload, userAgent)
                break
            } catch (cancellation: CancellationException) {
                // A cancelled screen is not an endpoint failure.
                throw cancellation
            } catch (failure: Throwable) {
                failures += "${hostOf(endpoint)} ${describe(failure)}"
                if (index < Tuning.OVERPASS_ENDPOINTS.lastIndex) {
                    delay(Tuning.ENDPOINT_BACKOFF_MS)
                }
            }
        }

        result ?: throw OverpassException(
            "all ${Tuning.OVERPASS_ENDPOINTS.size} Overpass endpoints failed \u00b7 " +
                failures.joinToString("; "),
        )
    }

    private fun requestFrom(
        endpoint: String,
        payload: String,
        userAgent: String,
    ): List<SurveillanceCamera> {
        val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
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
            if (code !in 200..299) throw OverpassException("HTTP $code")
            val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            // A loaded mirror can answer 200 with an HTML holding page. Treat
            // anything that is not a JSON object as a failure so we fall
            // through instead of reporting zero cameras as a real result.
            if (!body.trimStart().startsWith("{")) throw OverpassException("non-JSON response")

            val root = JSONObject(body)
            // Overpass also reports failure *inside* a 200 JSON body: an empty
            // element list plus a "remark". Reading that as a real result is
            // how a timeout turns into a green "Clear", so treat it as a
            // failure and fall through to the next endpoint.
            val remark = root.optString("remark").takeIf { it.isNotBlank() }
            if (remark != null && remarkIsFailure(remark)) {
                throw OverpassException("remark: ${remark.take(60)}")
            }
            return parseElements(root)
        } finally {
            connection.disconnect()
        }
    }

    private fun hostOf(endpoint: String): String =
        runCatching { URL(endpoint).host }.getOrDefault(endpoint)

    private fun describe(failure: Throwable): String = when (failure) {
        is SocketTimeoutException -> "timed out"
        is UnknownHostException -> "unreachable"
        is OverpassException -> failure.message ?: "failed"
        else -> failure.message?.take(60) ?: failure::class.java.simpleName
    }

    private fun remarkIsFailure(remark: String): Boolean {
        val lower = remark.lowercase()
        return "error" in lower || "timed out" in lower || "out of memory" in lower
    }

    private fun parseElements(root: JSONObject): List<SurveillanceCamera> {
        val elements = root.optJSONArray("elements") ?: return emptyList()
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
        // A manual refresh is the user asking right now: it skips the routine
        // floor entirely and runs the full endpoint fallback immediately. The
        // in-flight guard above is what still stops it being spammed.
        if (manual) return true
        if (lastAttemptAt == 0L) return true
        if (now - lastAttemptAt < Tuning.MIN_FETCH_INTERVAL_MS) return false
        if (lastFetchFailed) return true
        val moved = metersBetween(lastLatitude, lastLongitude, latitude, longitude)
        return moved >= Tuning.REFETCH_AFTER_MOVE_METERS
    }
}
