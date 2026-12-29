package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

/**
 * The new map loads every camera once: one source, per-kind bubbles drawn
 * from that cluster's per-kind counts, the same colours, filters and counts.
 */
class SingleCameraSourceTest {

    @Test
    fun `exactly one camera source`() {
        val sources = NewMap.appSourceIds()
        assertEquals(1, sources.count { it.startsWith("cam") })
        assertTrue(NewMap.ALL_SOURCE in sources)
        for (kind in CameraKind.entries) assertFalse(NewMap.sourceId(kind) in sources)
    }

    @Test
    fun `every kind still has its own cluster bubble and count layer, in its colour`() {
        val layers = NewMap.appLayerIds()
        for (kind in CameraKind.entries) {
            assertTrue(NewMap.clusterLayer(kind) in layers)
            assertTrue(NewMap.countLayer(kind) in layers)
            // The old per-kind lone-pin layers are gone: one layer draws every lone camera.
            assertFalse(NewMap.pointLayer(kind) in layers)
        }
        assertTrue(NewMap.ALL_POINT_LAYER in layers)
        assertTrue(NewMap.ALL_CLUSTER_LAYER in layers)
    }

    @Test
    fun `cluster count properties exist for every kind`() {
        val names = CameraKind.entries.map { NewMap.clusterCountProperty(it) }
        assertEquals(names.size, names.toSet().size)
        assertTrue(names.all { it.startsWith("n_") })
    }

    @Test
    fun `kind bubbles fan out on a small ring, distinct and tappable`() {
        val offsets = CameraKind.entries.map { NewMap.kindFanOffsetPx(it) }
        assertEquals(offsets.size, offsets.toSet().size)
        for ((dx, dy) in offsets) {
            assertEquals(NewMap.FAN_RADIUS_PX, hypot(dx.toDouble(), dy.toDouble()), 0.01)
        }
        // Small enough that the group still reads as one cluster under a finger.
        assertTrue(NewMap.FAN_RADIUS_PX <= 16.0)
    }

    @Test
    fun `clusters reach the same zoom the per-kind sources did`() {
        assertEquals(14, NewMap.CLUSTER_MAX_ZOOM)
        assertTrue(NewMap.SOURCE_MAX_ZOOM >= NewMap.CLUSTER_MAX_ZOOM)
        assertTrue(NewMap.COMBINED_CLUSTER_MIN_POINTS >= 2)
    }
}
