package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Regression test for cameras that vanished at national zoom.
 *
 * ## The bug
 *
 * The combined source clusters every kind together and carries a per-kind
 * count on each cluster (`n_ALPR`, `n_CAMERA`, ...). The layer filter summed
 * the ENABLED kinds' counts and hid anything whose total was zero.
 *
 * A camera with no neighbour inside the cluster radius is never clustered, so
 * it carries **no `n_*` property at all**. The sum therefore evaluated to zero
 * for exactly those features and the filter hid them - up to 82 cameras gone
 * at zoom 6, and specifically the isolated ones, which are the most
 * informative points on an otherwise empty national view.
 *
 * ## What these tests actually assert
 *
 * Not "the filter works" - that it is built on the **`kind` property** and not
 * on the cluster sums. That is the distinction the bug turned on, and it is
 * checkable in the generated expression itself. If someone later rewrites the
 * lone-camera filter in terms of the sums again, these fail.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LoneCameraFilterTest {

    private fun filterJson(enabled: Set<CameraKind>) = lonePointFilter(enabled).toString()

    @Test
    fun `lone-camera filter is built on kind, never on the cluster sums`() {
        val json = filterJson(CameraKind.entries.toSet())
        assertTrue("must test the kind property: $json", json.contains("kind"))
        // The exact mechanism that caused the disappearance.
        for (kind in CameraKind.entries) {
            val property = NewMap.clusterCountProperty(kind)
            assertFalse(
                "lone cameras must not be filtered by the cluster sum $property: $json",
                json.contains(property),
            )
        }
    }

    @Test
    fun `lone-camera filter only matches unclustered features`() {
        val json = filterJson(CameraKind.entries.toSet())
        assertTrue("must exclude clustered features: $json", json.contains("point_count"))
    }

    @Test
    fun `every enabled kind appears in the filter`() {
        val enabled = setOf(CameraKind.ALPR, CameraKind.GUNSHOT)
        val json = filterJson(enabled)
        assertTrue(json.contains("ALPR"))
        assertTrue(json.contains("GUNSHOT"))
    }

    @Test
    fun `a disabled kind is absent, so lone cameras obey the filters`() {
        val json = filterJson(setOf(CameraKind.ALPR))
        assertTrue(json.contains("ALPR"))
        // SPEED is off: a lone speed camera must not be drawn.
        assertFalse("disabled kind must not be matched: $json", json.contains("SPEED"))
    }

    @Test
    fun `all filters off draws nothing rather than everything`() {
        // The dangerous failure mode: an empty enabled set producing a filter
        // that matches every feature.
        val json = filterJson(emptySet())
        assertEquals("false", json)
    }

    @Test
    fun `the cluster sum, by contrast, IS built from the per-kind counts`() {
        // Contrast case. The combined BUBBLE legitimately uses the sums; only
        // the lone-camera layer must not. Asserting both keeps the two
        // mechanisms from being confused again.
        val json = enabledSum(setOf(CameraKind.ALPR, CameraKind.CAMERA)).toString()
        assertTrue(json, json.contains(NewMap.clusterCountProperty(CameraKind.ALPR)))
        assertTrue(json, json.contains(NewMap.clusterCountProperty(CameraKind.CAMERA)))
    }

    @Test
    fun `cluster minimum stays at two, because one segfaults`() {
        // With clusterMinPoints(1) native supercluster gives a lone point a
        // "cluster" id of (i << 5) + zoom + 1 - an index into the cluster
        // table, not the point array - and getTile reads out of bounds.
        // Reproduced as a segfault at tile zoom 7 on the real dataset.
        assertTrue(
            "clusterMinPoints must be >= 2 or native supercluster crashes",
            NewMap.COMBINED_CLUSTER_MIN_POINTS >= 2,
        )
    }
}
