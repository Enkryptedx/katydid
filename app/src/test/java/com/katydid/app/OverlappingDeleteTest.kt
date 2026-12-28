package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Deleting one saved area must not take images another saved area needs.
 *
 * The danger is specific: two saves that overlap share tiles on disk, and a
 * naive delete walks the deleted area's rectangle and removes every file in
 * it. The second area then has holes in the middle of it that nothing will
 * refill without a connection - which is exactly what the user may not have,
 * and is the whole reason they saved a map in the first place.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OverlappingDeleteTest {

    // RuntimeEnvironment.getApplication() rather than ApplicationProvider:
    // the latter lives in androidx.test:core, which this project does not
    // carry, and a test dependency is not worth adding for one Context.
    private fun store(): OfflineTileStore =
        OfflineTileStore(RuntimeEnvironment.getApplication())

    /** Writes a byte into every tile of the range so the files really exist. */
    private fun fill(store: OfflineTileStore, range: TileRange) {
        range.forEachTile { z, x, y -> store.write(z, x, y, byteArrayOf(1)) }
    }

    private fun area(id: Long, range: TileRange) = SavedArea(
        id = id,
        savedAt = 1_700_000_000_000L + id,
        radius = SaveRadius.SMALL,
        tileCount = range.count,
        byteSize = range.count.toLong(),
        ranges = listOf(range),
    )

    @Test
    fun `deleting one area keeps the tiles an overlapping area still needs`() {
        val s = store()
        // A: x 10..14, B: x 13..17 - they share x 13..14.
        val rangeA = TileRange(zoom = 12, x0 = 10, x1 = 14, y0 = 20, y1 = 24)
        val rangeB = TileRange(zoom = 12, x0 = 13, x1 = 17, y0 = 20, y1 = 24)
        fill(s, rangeA)
        fill(s, rangeB)
        s.addArea(area(1L, rangeA))
        s.addArea(area(2L, rangeB))

        assertTrue("overlap must exist for this test to mean anything", s.has(12, 13, 22))
        assertTrue(s.deleteArea(1L))

        // Shared column: B still needs these.
        for (x in 13..14) {
            for (y in 20..24) {
                assertTrue(
                    "tile ($x,$y) is shared with area B and must survive",
                    s.has(12, x, y),
                )
            }
        }
        // Exclusive to A: these should be gone.
        for (x in 10..12) {
            for (y in 20..24) {
                assertFalse(
                    "tile ($x,$y) belonged only to the deleted area",
                    s.has(12, x, y),
                )
            }
        }
        assertEquals(1, s.areas().size)
    }

    @Test
    fun `sharedTileCount reports what a delete would keep`() {
        val s = store()
        val rangeA = TileRange(zoom = 12, x0 = 10, x1 = 14, y0 = 20, y1 = 24)   // 25 tiles
        val rangeB = TileRange(zoom = 12, x0 = 13, x1 = 17, y0 = 20, y1 = 24)   // 25 tiles
        fill(s, rangeA); fill(s, rangeB)
        s.addArea(area(1L, rangeA))
        s.addArea(area(2L, rangeB))
        // x 13..14 over y 20..24 = 2 * 5 = 10 shared tiles.
        assertEquals(10, s.sharedTileCount(1L))
        assertEquals(10, s.sharedTileCount(2L))
    }

    @Test
    fun `a lone area shares nothing and is removed whole`() {
        val s = store()
        val only = TileRange(zoom = 12, x0 = 30, x1 = 32, y0 = 40, y1 = 42)
        fill(s, only)
        s.addArea(area(9L, only))
        assertEquals(0, s.sharedTileCount(9L))
        assertTrue(s.deleteArea(9L))
        only.forEachTile { z, x, y -> assertFalse(s.has(z, x, y)) }
        assertEquals(0, s.areas().size)
    }

    @Test
    fun `deleting both areas in turn eventually clears every tile`() {
        val s = store()
        val rangeA = TileRange(zoom = 12, x0 = 10, x1 = 14, y0 = 20, y1 = 24)
        val rangeB = TileRange(zoom = 12, x0 = 13, x1 = 17, y0 = 20, y1 = 24)
        fill(s, rangeA); fill(s, rangeB)
        s.addArea(area(1L, rangeA))
        s.addArea(area(2L, rangeB))
        s.deleteArea(1L)
        s.deleteArea(2L)
        rangeA.forEachTile { z, x, y -> assertFalse(s.has(z, x, y)) }
        rangeB.forEachTile { z, x, y -> assertFalse(s.has(z, x, y)) }
        assertEquals(0, s.areas().size)
    }
}
