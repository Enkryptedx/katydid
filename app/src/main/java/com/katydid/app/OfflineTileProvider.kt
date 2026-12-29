package com.katydid.app

import android.content.Context
import android.content.res.AssetManager
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import org.osmdroid.tileprovider.MapTileProviderArray
import org.osmdroid.tileprovider.modules.MapTileApproximater
import org.osmdroid.tileprovider.modules.MapTileModuleProviderBase
import org.osmdroid.tileprovider.tilesource.BitmapTileSourceBase
import org.osmdroid.tileprovider.tilesource.ITileSource
import org.osmdroid.tileprovider.util.SimpleRegisterReceiver
import org.osmdroid.util.MapTileIndex

/**
 * The map's tile provider, assembled so that **it physically cannot fetch a
 * tile from the network**.
 *
 * osmdroid's stock [org.osmdroid.tileprovider.MapTileProviderBasic] wires a
 * `MapTileDownloader` into the module chain, which is what makes a normal
 * osmdroid map stream tiles as you pan — and, for this app, what would hand a
 * tile server the user's position at street resolution for free.
 *
 * So we build the chain by hand out of three modules, none of which owns a
 * socket:
 *
 * 1. [SavedTileModule]     — tiles the user explicitly saved (Layer 2).
 * 2. [BundledBaseModule]   — the coarse base shipped in the APK (Layer 1).
 * 3. [MapTileApproximater] — upscales a lower-zoom tile from either of the
 *    above when nothing exact exists, which is what makes an un-saved area
 *    show a blurry-but-truthful overview instead of a grey grid.
 *
 * There is no fourth module. Every one of them reports
 * `getUsesDataConnection() == false`, and the only tile code in this app that
 * opens a connection is [SaveAreaDownloader], which is unreachable from a map
 * gesture.
 */
object OfflineTiles {

    /**
     * A tile source only in the sense that osmdroid wants one for zoom bounds
     * and bitmap decoding. It carries **no URL**, because nothing in this
     * provider chain can make a request. The modules below resolve their own
     * paths and never ask it for a filename.
     */
    private class OfflineSource : BitmapTileSourceBase(
        "katydid-offline",
        0,
        MapTiles.MAP_MAX_ZOOM.toInt(),
        256,
        MapTiles.SAVED_EXT,
    )

    fun createProvider(context: Context, store: OfflineTileStore): MapTileProviderArray {
        val app = context.applicationContext
        val source = OfflineSource()
        val saved = SavedTileModule(store, app.resources)
        val bundled = BundledBaseModule(app.assets, app.resources)

        // The approximater needs somewhere to find the lower-zoom tile it
        // scales up, so both offline modules are registered with it.
        //
        // FinalApproximater, not the stock MapTileApproximater. See its KDoc:
        // the stock one marks every upscaled tile SCALED, and osmdroid
        // re-requests a SCALED tile on EVERY draw, so a view with no saved
        // street detail - every zoom past the bundled base - decoded WebP and
        // allocated fresh bitmaps continuously, measured at ~300 MB/s of
        // native allocation on the emulator with the map covered by Scan.
        val approximater = FinalApproximater(app.resources, listOf(saved, bundled))

        return MapTileProviderArray(
            source,
            SimpleRegisterReceiver(app),
            arrayOf<MapTileModuleProviderBase>(saved, bundled, approximater),
        )
    }
}

/**
 * An approximater whose upscaled tiles are FINAL.
 *
 * osmdroid's [MapTileApproximater] hands back each upscaled tile as an
 * `ExpirableBitmapDrawable` in state SCALED, meaning "a placeholder - keep
 * asking for the real one". `MapTileProviderArray.getMapTile` honours that
 * by re-queuing a request for any cached tile whose state is not UP_TO_DATE,
 * on every call, i.e. on every draw of every visible tile. That is right for
 * an online map, where the real tile is on its way. Here there is no online
 * module: past the bundled base, outside a saved area, the upscale IS the
 * final answer, so the stock behaviour becomes an endless loop - decode the
 * base WebP, allocate a bitmap, scale, hand it over, discard it, repeat, for
 * every tile, every frame, whether or not the map is even on top.
 *
 * heapprofd on the emulator, Scan screen covering the map at street zoom,
 * 90 s: 466,023 mallocs totalling 28.5 GB, almost all of it
 * `SkWebpCodec` decode and `Bitmap.createBitmap` under
 * `MapTileApproximater`. With the result marked final the loop does not
 * exist: a tile is approximated once and served from the cache until the
 * cache is cleared.
 *
 * What still refreshes an approximation: a save or delete bumps
 * `savedRevision`, which already clears the tile cache, so a newly saved
 * area replaces its upscaled placeholders on the next draw as before.
 */
internal class FinalApproximater(
    private val resources: Resources,
    private val providers: List<MapTileModuleProviderBase>,
    /** osmdroid's own upscaler; replaceable so the finality rule is testable without a renderer. */
    private val approximate: (MapTileModuleProviderBase, Long, Int) -> Bitmap? =
        { provider, index, diff -> MapTileApproximater.approximateTileFromLowerZoom(provider, index, diff) },
) : MapTileModuleProviderBase(APPROXIMATE_THREADS, APPROXIMATE_QUEUE) {

    override fun getUsesDataConnection(): Boolean = false
    override fun getMinimumZoomLevel(): Int = providers.minOfOrNull { it.minimumZoomLevel }?.plus(1) ?: 0
    override fun getMaximumZoomLevel(): Int = MapTiles.MAP_MAX_ZOOM.toInt()
    override fun setTileSource(tileSource: ITileSource?) = Unit
    override fun getName(): String = "katydid-final-approximater"
    override fun getThreadGroupName(): String = name

    /** The upscale for one tile, exactly as osmdroid receives it. */
    internal fun upscale(pMapTileIndex: Long): Drawable? {
        val zoom = MapTileIndex.getZoom(pMapTileIndex)
        // Same search the stock approximater makes: nearest lower zoom first,
        // each registered provider in turn, stop at the first that has it.
        for (diff in 1..zoom) {
            for (provider in providers) {
                if (zoom - diff < provider.minimumZoomLevel || zoom - diff > provider.maximumZoomLevel) continue
                val bitmap = runCatching { approximate(provider, pMapTileIndex, diff) }.getOrNull() ?: continue
                // A plain BitmapDrawable reads as UP_TO_DATE to
                // ExpirableBitmapDrawable.getState, which is the whole fix.
                return BitmapDrawable(resources, bitmap)
            }
        }
        return null
    }

    override fun getTileLoader(): TileLoader = object : TileLoader() {
        override fun loadTile(pMapTileIndex: Long): Drawable? = upscale(pMapTileIndex)
    }

    private companion object {
        const val APPROXIMATE_THREADS = 1
        const val APPROXIMATE_QUEUE = 40
    }
}

/** Shared plumbing for a module that reads bytes from local storage only. */
private abstract class LocalTileModule(
    private val label: String,
    private val minZoom: Int,
    private val maxZoom: Int,
    private val resources: Resources,
    threads: Int,
    queue: Int,
) : MapTileModuleProviderBase(threads, queue) {

    /** Return the encoded image, or null when this module has no such tile. */
    protected abstract fun bytesFor(zoom: Int, x: Int, y: Int): ByteArray?

    override fun getName(): String = label

    override fun getThreadGroupName(): String = label

    /** The whole point of this file. Nothing here opens a connection. */
    override fun getUsesDataConnection(): Boolean = false

    override fun getMinimumZoomLevel(): Int = minZoom

    override fun getMaximumZoomLevel(): Int = maxZoom

    /** Paths are this module's own business; the tile source is not consulted. */
    override fun setTileSource(tileSource: ITileSource?) = Unit

    override fun getTileLoader(): TileLoader = object : TileLoader() {
        override fun loadTile(pMapTileIndex: Long): Drawable? {
            val zoom = MapTileIndex.getZoom(pMapTileIndex)
            if (zoom < minZoom || zoom > maxZoom) return null
            val bytes = bytesFor(
                zoom,
                MapTileIndex.getX(pMapTileIndex),
                MapTileIndex.getY(pMapTileIndex),
            ) ?: return null
            val bitmap = runCatching {
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            }.getOrNull() ?: return null
            return BitmapDrawable(resources, bitmap)
        }
    }
}

/**
 * Layer 1: the coarse base rendered at build time and shipped in the APK.
 *
 * Reads `assets/basemap/{z}/{x}/{y}.webp`. Always present, never downloaded,
 * identical in every install — so it reveals nothing about anybody.
 */
private class BundledBaseModule(
    private val assets: AssetManager,
    resources: Resources,
) : LocalTileModule(
    label = "katydid-bundled-base",
    minZoom = MapTiles.BUNDLED_MIN_ZOOM,
    maxZoom = MapTiles.BUNDLED_MAX_ZOOM,
    resources = resources,
    threads = 2,
    queue = 32,
) {
    override fun bytesFor(zoom: Int, x: Int, y: Int): ByteArray? = runCatching {
        assets.open("${MapTiles.BUNDLED_DIR}/$zoom/$x/$y${MapTiles.BUNDLED_EXT}")
            .use { it.readBytes() }
    }.getOrNull()
}

/**
 * Layer 2: street detail for areas the user explicitly chose to save.
 *
 * Reads app-private storage only. A miss here is not an error and never
 * triggers a fetch — it falls through to the approximater.
 */
private class SavedTileModule(
    private val store: OfflineTileStore,
    resources: Resources,
) : LocalTileModule(
    label = "katydid-saved-areas",
    minZoom = MapTiles.SAVED_MIN_ZOOM,
    maxZoom = MapTiles.SAVED_MAX_ZOOM,
    resources = resources,
    threads = 2,
    queue = 32,
) {
    override fun bytesFor(zoom: Int, x: Int, y: Int): ByteArray? = store.readTile(zoom, x, y)
}
