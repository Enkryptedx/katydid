package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The new map loads every camera once: each camera is in exactly one per-kind
 * source, and the national source holds cells (counts), not cameras.
 */
class SingleCameraSourceTest {

    @Test
    fun `one source per kind plus one national cell source`() {
        val sources = NewMap.appSourceIds().filter { it.startsWith("cam") }
        assertEquals(1 + CameraKind.entries.size, sources.size)
        assertTrue(NewMap.ALL_SOURCE in sources)
    }

    @Test
    fun `national cells are small and binned per kind`() {
        assertTrue(NATIONAL_CELL_DEG in 0.005..0.05)
        val a = nationalCellKey(CameraKind.ALPR, 38.0001, -85.0001)
        val b = nationalCellKey(CameraKind.ALPR, 38.0099, -85.0099)   // same 0.02 deg cell
        val c = nationalCellKey(CameraKind.CAMERA, 38.0001, -85.0001) // other kind, other cell
        val d = nationalCellKey(CameraKind.ALPR, 38.0301, -85.0001)   // next cell north
        assertEquals(a, b)
        assertTrue(a != c && a != d)
    }

    @Test
    fun `a cell remembers its only camera and forgets the row once it has two`() {
        val cell = NationalCell(CameraKind.ALPR)
        cell.add(41, 38.0, -85.0)
        assertEquals(41, cell.onlyRow); assertEquals(1, cell.count)
        cell.add(42, 38.01, -85.01)
        assertEquals(-1, cell.onlyRow); assertEquals(2, cell.count)
        assertEquals(38.005, cell.meanLat, 1e-9)
    }

    @Test
    fun `the national source stops generating tiles just past where it is drawn`() {
        assertTrue(NewMap.NATIONAL_SOURCE_MAX_ZOOM >= NewMap.COMBINED_MAX_ZOOM)
        assertTrue(NewMap.NATIONAL_SOURCE_MAX_ZOOM <= 10)
        assertTrue(NewMap.SOURCE_MAX_ZOOM in 14..18)
        assertTrue(NewMap.COMBINED_CLUSTER_MIN_POINTS >= 2)
    }

    @Test
    fun `the layer set carries the cell bubble and every per-kind layer`() {
        val layers = NewMap.appLayerIds()
        assertTrue(NewMap.ALL_CELL_LAYER in layers && NewMap.ALL_CELL_COUNT_LAYER in layers)
        for (kind in CameraKind.entries) {
            assertTrue(NewMap.clusterLayer(kind) in layers)
            assertTrue(NewMap.countLayer(kind) in layers)
            assertTrue(NewMap.pointLayer(kind) in layers)
        }
    }
}
