package com.katydid.app

import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.sinh
import kotlin.math.tan

/**
 * Everything about where map imagery comes from, in one file.
 *
 * ## The privacy rule this file exists to enforce
 *
 * Live tile fetching is the last way this app could leak where the user is.
 * A tile request is a request for a specific square of the earth: a server
 * watching the stream of tile requests from one IP sees the user's position,
 * their route and their speed, at street resolution, without the app ever
 * "sending a location".
 *
 * So the map is served from two layers, **neither of which touches the
 * network while the user is looking at the map**:
 *
 * * **Layer 1 — [BUNDLED_DIR]**: a coarse base covering the whole world at
 *   overview zoom and the continental US to z[BUNDLED_MAX_ZOOM], rendered at
 *   build time from public-domain Natural Earth data and shipped inside the
 *   APK. See `tools/build-base-tiles/`.
 * * **Layer 2 — [SAVED_DIR]**: street-level tiles the user explicitly asked
 *   for by tapping "Save this area for offline use", stored in app-private
 *   storage.
 *
 * Panning and zooming read those two layers and nothing else, because the
 * tile provider is assembled with **no downloader module at all** (see
 * [OfflineTiles]). There is no code path from a map gesture to a socket.
 *
 * The only tile network traffic in the app is [SaveAreaDownloader], which runs
 * only from an explicit user tap.
 *
 * ## Swapping the tile source
 *
 * [TILE_URL_TEMPLATE] is the single constant to change. Measured 2026-12-22,
 * before picking the current default:
 *
 * | Source | Result |
 * | --- | --- |
 * | `tile.openstreetmap.org` | HTTP 200 + `x-blocked: Access denied` placeholder. Refuses this use outright. |
 * | `basemaps.cartocdn.com` | HTTP 200, byte-identical 2049-byte blank for every tile. Raster basemaps retired. |
 * | `a.tile.openstreetmap.fr/osmfr` | Serves real tiles. Current default. |
 *
 * Note that the OSMF tile policy forbids bulk downloading, and the OSM-FR
 * mirror is a volunteer-run courtesy with the same expectation. Before any
 * public release this should point at a source we are entitled to pull
 * save-for-offline volumes from — a paid tile plan or our own renderer. The
 * download path already refuses a blocked or placeholder response rather than
 * writing it to disk, so a source going away surfaces as an error instead of
 * grey squares.
 */
object MapTiles {

    // ---------------------------------------------------------------------
    // THE tile source. One constant. Change this and nothing else.
    // ---------------------------------------------------------------------
    /** `{z}`, `{x}` and `{y}` are substituted per tile. */
    const val TILE_URL_TEMPLATE = "https://a.tile.openstreetmap.fr/osmfr/{z}/{x}/{y}.png"

    /**
     * Sent on save-area downloads so the operator can identify the client.
     * Carries the app and version only — nothing about the user or the device.
     */
    const val TILE_USER_AGENT = "Katydid/0.7.0 (+https://github.com/Enkryptedx/katydid)"

    fun urlFor(zoom: Int, x: Int, y: Int): String = TILE_URL_TEMPLATE
        .replace("{z}", zoom.toString())
        .replace("{x}", x.toString())
        .replace("{y}", y.toString())

    // ---------------------------------------------------------------------
    // Layer 1: the bundled coarse base, inside the APK.
    // ---------------------------------------------------------------------
    /** Asset folder: `assets/basemap/{z}/{x}/{y}.webp`. */
    const val BUNDLED_DIR = "basemap"
    const val BUNDLED_EXT = ".webp"
    const val BUNDLED_MIN_ZOOM = 0
    const val BUNDLED_MAX_ZOOM = 8

    // ---------------------------------------------------------------------
    // Layer 2: areas the user explicitly saved, in app-private storage.
    // ---------------------------------------------------------------------
    /** `filesDir/map-tiles/{z}/{x}/{y}.png`. */
    const val SAVED_DIR = "map-tiles"
    const val SAVED_EXT = ".png"
    const val SAVED_MIN_ZOOM = 9
    const val SAVED_MAX_ZOOM = 16

    /** Index of saved areas, alongside the tiles. */
    const val SAVED_INDEX_FILE = "saved-areas.json"

    /**
     * Highest zoom the map will go to. Past [SAVED_MAX_ZOOM] the view is an
     * upscale of a saved tile, which is honest-looking and costs nothing;
     * letting it run to osmdroid's 22 would just be blur.
     */
    const val MAP_MAX_ZOOM = 18.0

    /**
     * At or past this zoom the user is asking for street detail, so an area
     * with nothing saved gets the "Save this area" prompt rather than silently
     * showing an upscaled blur.
     */
    const val STREET_ZOOM = 12.5

    // ---------------------------------------------------------------------
    // Save-this-area sizing
    // ---------------------------------------------------------------------
    /**
     * Rough mean bytes of one street-level raster tile, used only for the
     * "~N MB" estimate shown before a download. Measured across a sample of
     * z8-z16 tiles from the current source.
     */
    const val AVG_TILE_BYTES = 11_000L

    /** Past this estimate the sheet suggests Wi-Fi. */
    const val WIFI_SUGGESTION_BYTES = 35L * 1024L * 1024L

    /**
     * Beyond these radii the deeper zooms stop widening.
     *
     * Raster tiles quadruple per zoom step, so "z16 across 60 miles" is about
     * 170,000 tiles and several gigabytes — not a thing to offer behind a
     * button. The selected radius therefore sets how far the *regional* detail
     * reaches, while street detail stays banded around the centre. The sheet
     * says so in words rather than implying uniform z16 coverage.
     */
    const val DETAIL_CAP_MILES = 20.0
    const val STREET_CAP_MILES = 5.0

    /** How far out this zoom is fetched, given the user's radius choice. */
    fun radiusMilesForZoom(zoom: Int, chosenMiles: Double): Double = when {
        zoom <= 12 -> chosenMiles
        zoom <= 14 -> min(chosenMiles, DETAIL_CAP_MILES)
        else -> min(chosenMiles, STREET_CAP_MILES)
    }

    // ---------------------------------------------------------------------
    // Slippy-map tile maths. Pure functions of a coordinate the user is
    // already looking at; nothing here is stored or sent.
    // ---------------------------------------------------------------------
    const val MAX_MERCATOR_LAT = 85.0511287798066

    fun tileX(longitude: Double, zoom: Int): Int {
        val n = 1 shl zoom
        val x = ((longitude + 180.0) / 360.0 * n).toInt()
        return x.coerceIn(0, n - 1)
    }

    fun tileY(latitude: Double, zoom: Int): Int {
        val n = 1 shl zoom
        val lat = latitude.coerceIn(-MAX_MERCATOR_LAT, MAX_MERCATOR_LAT)
        val r = Math.toRadians(lat)
        val y = ((1.0 - ln(tan(r) + 1.0 / cos(r)) / PI) / 2.0 * n).toInt()
        return y.coerceIn(0, n - 1)
    }

    /** West edge of a tile column, in degrees. */
    fun tileLongitude(x: Int, zoom: Int): Double = x.toDouble() / (1 shl zoom) * 360.0 - 180.0

    /** North edge of a tile row, in degrees. */
    fun tileLatitude(y: Int, zoom: Int): Double {
        val n = PI - 2.0 * PI * y / (1 shl zoom)
        return Math.toDegrees(atan(sinh(n)))
    }

    private const val KM_PER_MILE = 1.609344
    private const val KM_PER_DEGREE_LAT = 111.32

    /**
     * The tile rectangle covering [radiusMiles] around a point, at one zoom.
     *
     * Returns null when the radius rounds away to nothing at this zoom.
     */
    fun rangeFor(
        latitude: Double,
        longitude: Double,
        radiusMiles: Double,
        zoom: Int,
    ): TileRange? {
        if (radiusMiles <= 0.0) return null
        val km = radiusMiles * KM_PER_MILE
        val dLat = km / KM_PER_DEGREE_LAT
        // A degree of longitude shrinks towards the poles; floor the cosine so
        // an extreme latitude cannot divide by ~zero and ask for the world.
        val dLon = km / (KM_PER_DEGREE_LAT * cos(Math.toRadians(latitude)).coerceAtLeast(0.01))
        return TileRange(
            zoom = zoom,
            x0 = tileX(longitude - dLon, zoom),
            x1 = tileX(longitude + dLon, zoom),
            // Tile Y grows southward, so the north edge is the low index.
            y0 = tileY(latitude + dLat, zoom),
            y1 = tileY(latitude - dLat, zoom),
        )
    }

    /** Every tile rectangle one "Save this area" tap would cover. */
    fun planFor(latitude: Double, longitude: Double, radius: SaveRadius): List<TileRange> =
        (SAVED_MIN_ZOOM..SAVED_MAX_ZOOM).mapNotNull { zoom ->
            rangeFor(latitude, longitude, radiusMilesForZoom(zoom, radius.miles), zoom)
        }

    /** Human-readable byte count, e.g. "~42 MB". */
    fun formatBytes(bytes: Long): String = when {
        bytes >= 1024L * 1024L * 1024L ->
            String.format(java.util.Locale.US, "%.1f GB", bytes / (1024.0 * 1024.0 * 1024.0))
        bytes >= 1024L * 1024L -> "${(bytes / (1024L * 1024L))} MB"
        bytes >= 1024L -> "${(bytes / 1024L)} KB"
        else -> "$bytes B"
    }
}

/** The three offer sizes. Medium is the default. */
enum class SaveRadius(val label: String, val miles: Double) {
    SMALL("Small", 15.0),
    MEDIUM("Medium", 30.0),
    LARGE("Large", 60.0),
    ;

    val summary: String get() = "$label — ${miles.toInt()} miles"

    companion object {
        val DEFAULT = MEDIUM

        fun fromKey(key: String?): SaveRadius =
            entries.firstOrNull { it.name == key } ?: DEFAULT
    }
}

/**
 * A rectangle of tiles at one zoom. Inclusive on both ends.
 *
 * This is the unit the saved-areas index is written in. Note what it is and
 * is not: it describes a **square of map the user chose to save**, which is
 * the same thing the saved images themselves already say. It is not a GPS
 * fix, not a visit, not a timestamped position, and it is never derived from
 * the location provider — the centre is wherever the map was scrolled to.
 */
data class TileRange(
    val zoom: Int,
    val x0: Int,
    val x1: Int,
    val y0: Int,
    val y1: Int,
) {
    val count: Int get() = (x1 - x0 + 1).coerceAtLeast(0) * (y1 - y0 + 1).coerceAtLeast(0)

    fun contains(z: Int, x: Int, y: Int): Boolean =
        z == zoom && x in x0..x1 && y in y0..y1

    inline fun forEachTile(action: (z: Int, x: Int, y: Int) -> Unit) {
        for (x in x0..x1) for (y in y0..y1) action(zoom, x, y)
    }
}
