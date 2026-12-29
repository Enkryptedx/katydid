package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Test

/** Distinct marks: clusters are keyed by source AND id, never by id alone. */
class DotCountTest {

    @Test
    fun `two clusters with the same id from different kinds are two dots`() {
        val f = listOf(
            DrawnFeature(NewMap.sourceId(CameraKind.ALPR), clusterId = 7, row = null, position = null),
            DrawnFeature(NewMap.sourceId(CameraKind.SPEED), clusterId = 7, row = null, position = null),
        )
        assertEquals(2, countDistinctMarks(f))
    }

    @Test
    fun `the same cluster drawn by its bubble and its count is one dot`() {
        val f = listOf(
            DrawnFeature(NewMap.sourceId(CameraKind.ALPR), 7, null, null),
            DrawnFeature(NewMap.sourceId(CameraKind.ALPR), 7, null, null),
        )
        assertEquals(1, countDistinctMarks(f))
    }

    @Test
    fun `lone pins by row, national cells by position`() {
        val f = listOf(
            DrawnFeature(NewMap.sourceId(CameraKind.CAMERA), null, row = 41, position = 1.0 to 2.0),
            DrawnFeature(NewMap.sourceId(CameraKind.CAMERA), null, row = 41, position = 1.0 to 2.0),
            DrawnFeature(NewMap.ALL_SOURCE, null, row = null, position = 3.0 to 4.0),
            DrawnFeature(NewMap.ALL_SOURCE, null, row = null, position = 3.0 to 4.0),
            DrawnFeature(NewMap.ALL_SOURCE, null, row = null, position = 5.0 to 6.0),
        )
        assertEquals(3, countDistinctMarks(f))
    }

    @Test
    fun `every pin layer resolves to its own source`() {
        for (kind in CameraKind.entries) {
            assertEquals(NewMap.sourceId(kind), NewMap.sourceForLayer(NewMap.clusterLayer(kind)))
            assertEquals(NewMap.sourceId(kind), NewMap.sourceForLayer(NewMap.pointLayer(kind)))
        }
        assertEquals(NewMap.ALL_SOURCE, NewMap.sourceForLayer(NewMap.ALL_CLUSTER_LAYER))
        assertEquals(NewMap.ALL_SOURCE, NewMap.sourceForLayer(NewMap.ALL_CELL_LAYER))
        assertEquals(NewMap.ALL_SOURCE, NewMap.sourceForLayer(NewMap.ALL_POINT_LAYER))
    }
}
