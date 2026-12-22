package com.katydid.app

import android.content.Context
import android.content.res.AssetManager
import android.content.res.Resources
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
        val approximater = MapTileApproximater().apply {
            addProvider(saved)
            addProvider(bundled)
        }

        return MapTileProviderArray(
            source,
            SimpleRegisterReceiver(app),
            arrayOf<MapTileModuleProviderBase>(saved, bundled, approximater),
        )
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
