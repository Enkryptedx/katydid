package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * No floating map control may cover another, at any map height.
 *
 * ## The bug
 *
 * On vc65, with the red camera warning showing, the map got shorter and the
 * "No street detail saved here" prompt covered the `+` zoom button.
 *
 * The warnings sit in the fixed block above the map and the map is
 * `weight(1f)`, so each warning shown makes the map shorter. The zoom column
 * was anchored `CenterEnd` - vertically centred - so a shorter map dragged it
 * down onto the bottom-docked prompt. A camera verdict and a radio alert are
 * shown ALONGSIDE each other by design, so both at once move it twice as far.
 *
 * It was worse than reported: the prompt was full width, so it also covered the
 * locate button at EVERY height, which went unseen only because the prompt
 * appears just when the user is zoomed in somewhere unsaved.
 *
 * ## How this is proved rather than eyeballed
 *
 * There is no phone attached to check this on, and "looks fine on my screen" is
 * what shipped the bug. So the geometry is a pure function and the test sweeps
 * EVERY map height in 1dp steps from nothing to a tall tablet, on several
 * device widths, asserting that no two visible rectangles intersect. The four
 * warning combinations (neither, camera, radio, both) are not special cases -
 * they are just four of the heights in the sweep, which is why the sweep is
 * over all heights rather than four hand-picked ones.
 */
class MapControlLayoutTest {

    /** Widths spanning a small phone, a normal phone and a tablet, in dp. */
    private val widths = listOf(320f, 360f, 392f, 411f, 480f, 600f, 800f)

    private fun allPairs(controls: MapControlLayout.Controls): List<Pair<Int, Int>> {
        val visible = controls.visible()
        val pairs = mutableListOf<Pair<Int, Int>>()
        for (i in visible.indices) {
            for (j in i + 1 until visible.size) {
                if (visible[i].overlaps(visible[j])) pairs += i to j
            }
        }
        return pairs
    }

    @Test
    fun `nothing overlaps at any height, on any width, prompt showing`() {
        for (width in widths) {
            var height = 0f
            while (height <= 1200f) {
                val controls = MapControlLayout.layout(width, height, wantSavePrompt = true)
                assertTrue(
                    "overlap at width $width height $height: $controls",
                    allPairs(controls).isEmpty(),
                )
                height += 1f
            }
        }
    }

    @Test
    fun `nothing overlaps at any height, on any width, prompt hidden`() {
        for (width in widths) {
            var height = 0f
            while (height <= 1200f) {
                val controls = MapControlLayout.layout(width, height, wantSavePrompt = false)
                assertTrue(
                    "overlap at width $width height $height: $controls",
                    allPairs(controls).isEmpty(),
                )
                height += 1f
            }
        }
    }

    @Test
    fun `the save prompt never shares an x range with the control column`() {
        // The structural guarantee, independent of height: if these two cannot
        // touch horizontally then no vertical arrangement can make them collide.
        for (width in widths) {
            val controls = MapControlLayout.layout(width, 900f, wantSavePrompt = true)
            val prompt = controls.savePrompt
            val zoom = controls.zoomIn
            assertNotNull("prompt should fit at 900dp on $width", prompt)
            assertNotNull("zoom should fit at 900dp on $width", zoom)
            assertTrue(
                "prompt right ${prompt!!.right} reaches column left ${zoom!!.left} at $width",
                prompt.right <= zoom.left - MapControlLayout.GAP_DP + 0.001f,
            )
        }
    }

    @Test
    fun `the regression itself - a short map with two warnings`() {
        // The reported case. A 392dp-wide phone whose map has been squeezed by a
        // camera verdict AND a radio alert: the band is about 64dp each, so the
        // map lands near 300dp instead of 430dp. Both of these used to overlap.
        val controls = MapControlLayout.layout(392f, 300f, wantSavePrompt = true)
        assertTrue(allPairs(controls).isEmpty())
        val zoomIn = controls.zoomIn
        val prompt = controls.savePrompt
        assertNotNull("the + button must still be there", zoomIn)
        assertNotNull("the prompt must still be there", prompt)
        assertFalse("the prompt covers +", prompt!!.overlaps(zoomIn!!))
    }

    @Test
    fun `the plus button is above the minus button and they do not touch`() {
        val controls = MapControlLayout.layout(392f, 900f, wantSavePrompt = false)
        val zoomIn = controls.zoomIn!!
        val zoomOut = controls.zoomOut!!
        // y is measured UP from the bottom edge, so a larger bottom is higher.
        assertTrue("+ must sit above -", zoomIn.bottom > zoomOut.bottom)
        assertFalse(zoomIn.overlaps(zoomOut))
        assertEquals(MapControlLayout.GAP_DP, zoomIn.bottom - zoomOut.top, 0.001f)
    }

    @Test
    fun `zoom is the last control to be dropped as the map shrinks`() {
        // Priority is pinned by construction: if locate is visible, zoom is too.
        // A map with a locate button and no zoom would be the wrong trade.
        for (width in widths) {
            var height = 0f
            while (height <= 1200f) {
                val controls = MapControlLayout.layout(width, height, wantSavePrompt = true)
                if (controls.locate != null) {
                    assertNotNull(
                        "locate shown without zoom at $width x $height",
                        controls.zoomIn,
                    )
                }
                height += 1f
            }
        }
    }

    @Test
    fun `both zoom buttons appear together or not at all`() {
        for (width in widths) {
            var height = 0f
            while (height <= 1200f) {
                val controls = MapControlLayout.layout(width, height, wantSavePrompt = true)
                assertEquals(
                    "a lone zoom button at $width x $height",
                    controls.zoomIn == null,
                    controls.zoomOut == null,
                )
                height += 1f
            }
        }
    }

    @Test
    fun `everything clears the attribution strip`() {
        // The OpenStreetMap credit is a licence requirement while imagery is on
        // screen, so it is the one thing that may never be covered.
        for (width in widths) {
            var height = 0f
            while (height <= 1200f) {
                val controls = MapControlLayout.layout(width, height, wantSavePrompt = true)
                controls.visible().forEach {
                    assertTrue(
                        "control sits over the attribution at $width x $height: $it",
                        it.bottom >= MapControlLayout.ATTRIBUTION_CLEARANCE_DP - 0.001f,
                    )
                }
                height += 1f
            }
        }
    }

    @Test
    fun `no control is ever placed off the top of the map`() {
        // Dropping a control is the correct answer to "it does not fit". Drawing
        // it half outside the clipped map is not.
        for (width in widths) {
            var height = 0f
            while (height <= 1200f) {
                val controls = MapControlLayout.layout(width, height, wantSavePrompt = true)
                controls.visible().forEach {
                    assertTrue(
                        "control overflows the top at $width x $height: $it",
                        it.top <= height + 0.001f,
                    )
                }
                height += 1f
            }
        }
    }

    @Test
    fun `no control is ever placed outside the left or right edge`() {
        for (width in widths) {
            var height = 0f
            while (height <= 1200f) {
                val controls = MapControlLayout.layout(width, height, wantSavePrompt = true)
                controls.visible().forEach {
                    assertTrue("negative left at $width x $height: $it", it.left >= -0.001f)
                    assertTrue(
                        "past the right edge at $width x $height: $it",
                        it.right <= width + 0.001f,
                    )
                    assertTrue("inverted rect at $width x $height: $it", it.right > it.left)
                    assertTrue("inverted rect at $width x $height: $it", it.top > it.bottom)
                }
                height += 1f
            }
        }
    }

    @Test
    fun `a map with no height shows no controls at all`() {
        val controls = MapControlLayout.layout(392f, 0f, wantSavePrompt = true)
        assertNull(controls.zoomIn)
        assertNull(controls.zoomOut)
        assertNull(controls.locate)
        assertNull(controls.savePrompt)
        assertTrue(controls.visible().isEmpty())
    }

    @Test
    fun `an absurdly narrow map shows no controls rather than a sliver`() {
        // Not reachable on a real phone, but the clamp has to exist or the
        // column would be placed at a negative left offset.
        val controls = MapControlLayout.layout(40f, 900f, wantSavePrompt = true)
        assertTrue(controls.visible().isEmpty())
    }

    @Test
    fun `the prompt is not shown when the caller says it is irrelevant`() {
        // Fit and relevance are different questions. This function answers only
        // the first; dismissal, an open panel and a saved area are the caller's.
        val controls = MapControlLayout.layout(392f, 900f, wantSavePrompt = false)
        assertNull(controls.savePrompt)
        assertNotNull(controls.zoomIn)
        assertNotNull(controls.locate)
    }

    @Test
    fun `a tall map shows everything`() {
        for (width in widths) {
            val controls = MapControlLayout.layout(width, 900f, wantSavePrompt = true)
            assertNotNull(controls.zoomIn)
            assertNotNull(controls.zoomOut)
            assertNotNull(controls.locate)
            assertNotNull(controls.savePrompt)
            assertEquals(4, controls.visible().size)
        }
    }

    @Test
    fun `controls appear as the map grows and never vanish again`() {
        // Monotonic: a control that fits at some height must still fit at every
        // greater height. Otherwise a control could flicker out while the user
        // dismisses a warning and the map grows.
        for (width in widths) {
            var sawZoom = false
            var sawLocate = false
            var sawPrompt = false
            var height = 0f
            while (height <= 1200f) {
                val controls = MapControlLayout.layout(width, height, wantSavePrompt = true)
                if (controls.zoomIn != null) sawZoom = true
                if (controls.locate != null) sawLocate = true
                if (controls.savePrompt != null) sawPrompt = true
                if (sawZoom) assertNotNull("zoom vanished at $height", controls.zoomIn)
                if (sawLocate) assertNotNull("locate vanished at $height", controls.locate)
                if (sawPrompt) assertNotNull("prompt vanished at $height", controls.savePrompt)
                height += 1f
            }
        }
    }

    @Test
    fun `the overlap test can actually detect an overlap`() {
        // A sweep asserting "no overlaps" passes trivially if overlaps() is
        // broken. Two rectangles that plainly intersect must report it, and
        // edge-touching must NOT count as overlapping.
        val a = MapControlLayout.Rect(left = 0f, right = 100f, bottom = 0f, top = 100f)
        val inside = MapControlLayout.Rect(left = 50f, right = 150f, bottom = 50f, top = 150f)
        val touchingSide = MapControlLayout.Rect(left = 100f, right = 200f, bottom = 0f, top = 100f)
        val touchingTop = MapControlLayout.Rect(left = 0f, right = 100f, bottom = 100f, top = 200f)
        val apart = MapControlLayout.Rect(left = 200f, right = 300f, bottom = 200f, top = 300f)

        assertTrue(a.overlaps(inside))
        assertTrue(inside.overlaps(a))
        assertFalse(a.overlaps(touchingSide))
        assertFalse(a.overlaps(touchingTop))
        assertFalse(a.overlaps(apart))
    }
}
