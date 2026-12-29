package com.katydid.app

import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.osmdroid.tileprovider.ExpirableBitmapDrawable
import org.osmdroid.tileprovider.ReusableBitmapDrawable
import org.osmdroid.tileprovider.modules.MapTileModuleProviderBase
import org.osmdroid.tileprovider.tilesource.ITileSource
import org.osmdroid.util.MapTileIndex
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * The upscaled tile is final.
 *
 * osmdroid's stock approximater hands back SCALED tiles, and
 * MapTileProviderArray.getMapTile re-requests any cached tile whose state is
 * not UP_TO_DATE - on every draw. With no online module that is an endless
 * decode-and-allocate loop (28.5 GB of native malloc in 90 s on the emulator
 * with Scan covering the map). Katydid's approximater returns a plain
 * BitmapDrawable, which reads as UP_TO_DATE and is served from the cache.
 */
@RunWith(RobolectricTestRunner::class)
class FinalApproximaterTest {

    private val resources get() = RuntimeEnvironment.getApplication().resources

    /** A base layer covering zooms 0..2. The approximation itself is injected. */
    private class TinyBase : MapTileModuleProviderBase(1, 4) {
        override fun getUsesDataConnection() = false
        override fun getMinimumZoomLevel() = 0
        override fun getMaximumZoomLevel() = 2
        override fun setTileSource(tileSource: ITileSource?) = Unit
        override fun getName() = "tiny"
        override fun getThreadGroupName() = "tiny"
        override fun getTileLoader(): TileLoader = object : TileLoader() {
            override fun loadTile(pMapTileIndex: Long): Drawable? = null
        }
    }

    private fun bitmap() = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)

    @Test
    fun `what the stock approximater returns reads as SCALED, which osmdroid re-requests on every draw`() {
        // The stock loader: new ReusableBitmapDrawable(bitmap) + setState(SCALED).
        val stock = ReusableBitmapDrawable(bitmap()).also { ExpirableBitmapDrawable.setState(it, ExpirableBitmapDrawable.SCALED) }
        assertEquals(ExpirableBitmapDrawable.SCALED, ExpirableBitmapDrawable.getState(stock))
        assertTrue(ExpirableBitmapDrawable.getState(stock) != ExpirableBitmapDrawable.UP_TO_DATE)
    }

    @Test
    fun `Katydid approximater returns a plain drawable that reads UP_TO_DATE`() {
        val asked = ArrayList<Pair<Int, Int>>()
        val ours = FinalApproximater(resources, listOf(TinyBase())) { _, index, diff ->
            asked += MapTileIndex.getZoom(index) to diff
            if (MapTileIndex.getZoom(index) - diff <= 2) bitmap() else null
        }
        val tile = ours.upscale(MapTileIndex.getTileIndex(5, 3, 3))
        assertNotNull(tile)
        assertTrue(tile is BitmapDrawable)
        assertTrue(tile !is ExpirableBitmapDrawable)
        assertEquals(ExpirableBitmapDrawable.UP_TO_DATE, ExpirableBitmapDrawable.getState(tile))
        // Nearest lower zoom the base covers: zoom 5 -> diff 3 (zoom 2). Lower
        // diffs are skipped because the base does not reach zooms 3 and 4.
        assertEquals(listOf(5 to 3), asked)
    }

    @Test
    fun `nothing to upscale from means no tile, not an invented one`() {
        val ours = FinalApproximater(resources, listOf(TinyBase())) { _, _, _ -> null }
        assertNull(ours.upscale(MapTileIndex.getTileIndex(5, 3, 3)))
        // Zoom 0 has no lower zoom at all.
        assertNull(FinalApproximater(resources, listOf(TinyBase())) { _, _, _ -> bitmap() }.upscale(MapTileIndex.getTileIndex(0, 0, 0)))
    }

    @Test
    fun `the module never touches the network and covers every zoom above the base`() {
        val ours = FinalApproximater(resources, listOf(TinyBase())) { _, _, _ -> null }
        assertEquals(false, ours.usesDataConnection)
        assertEquals(1, ours.minimumZoomLevel)
        assertEquals(18, ours.maximumZoomLevel)
    }
}
