package com.katydid.app

import android.content.Context
import org.json.JSONObject
import java.util.zip.GZIPInputStream

/**
 * The camera list built into the APK.
 *
 * Katydid used to start empty: the list existed only as a download, so a
 * first run with no internet showed a map with nothing on it and gave no
 * alerts. A gzipped copy now ships in the assets - 1.7 MB for 199,518
 * cameras - and the app reads it when there is no downloaded copy, or when
 * the downloaded copy is older or damaged.
 *
 * Its date is the date the data was harvested, carried in
 * `cameras-us.meta.json` beside it. It is never "today": a built-in list is
 * as old as the build, and saying otherwise would be a lie told by a
 * timestamp.
 */
object BuiltInCameras {

    /**
     * Gzip bytes under a neutral extension, on purpose: the Android
     * packager GUNZIPS any asset whose name ends in ".gz" and stores it
     * under the stripped name, so the app opened a file that was not
     * there and retried for ever. `noCompress` keeps these exact bytes.
     */
    const val ASSET = "cameras-us.json.bin"
    const val META_ASSET = "cameras-us.meta.json"

    /** What the bundler recorded about the built-in list. */
    data class Meta(
        /** "2026-12-28" - when the data was harvested. */
        val date: String,
        /** The same instant in epoch millis, for comparing with a download. */
        val epochMs: Long,
        /** Uncompressed size, for the first-load report. */
        val bytes: Long,
        /** How many cameras it holds. */
        val count: Int,
        val sha256: String,
        /** Credit that travels with the data. */
        val attribution: String,
    )

    @Volatile
    private var cachedMeta: Meta? = null

    fun meta(context: Context): Meta? {
        cachedMeta?.let { return it }
        synchronized(this) {
            cachedMeta?.let { return it }
            val parsed = runCatching {
                val text = context.applicationContext.assets.open(META_ASSET)
                    .use { it.readBytes().toString(Charsets.UTF_8) }
                val o = JSONObject(text)
                Meta(
                    date = o.getString("date"),
                    epochMs = o.getLong("epochMs"),
                    bytes = o.getLong("bytes"),
                    count = o.getInt("count"),
                    sha256 = o.getString("sha256"),
                    attribution = o.optString("attribution", OSM_CREDIT),
                )
            }.getOrNull()
            cachedMeta = parsed
            return parsed
        }
    }

    /** Parses the built-in list. Minutes of work on a slow phone, so never on the main thread. */
    fun parse(context: Context): CameraIndex? = runCatching {
        context.applicationContext.assets.open(ASSET).use { raw ->
            GZIPInputStream(raw, 1 shl 16).use { CameraIndex.parse(it) }
        }
    }.getOrNull()

    const val OSM_CREDIT = "Camera locations from OpenStreetMap contributors, ODbL."
}
