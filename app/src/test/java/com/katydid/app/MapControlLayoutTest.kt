package com.katydid.app

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * No floating map control may cover another, at any map height.
 *
 * ## The bug, and the vc66 miss
 *
 * On vc65, with the red camera warning showing, the map got shorter and
 * something covered the `+` zoom button. vc66 blamed the "No street detail
 * saved here" prompt and fixed that - but the button in the photograph was the
 * OFFLINE button, which lived in a `TopEnd` column [MapControlLayout] knew
 * nothing about. The sweep below passed while the reported bug was still on
 * screen, because the sweep could only see the controls the object placed.
 *
 * So the first test here is no longer about geometry at all: it asserts that
 * every floating control the map composes is one this object places. The rest
 * then sweep all five buttons plus the prompt.
 *
 * ## The original bug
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
 *
 * ## And not by dropping things
 *
 * "No overlap" is trivially satisfiable by showing nothing, which is close to
 * what vc66 did: locate went away as soon as a warning appeared. So the sweep
 * is paired with a floor - [MapControlLayout.PHONE_WARNED_HEIGHT_DP] - above
 * which every one of the five buttons must still be on screen.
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
            assertNotNull(controls.filter)
            assertNotNull(controls.offline)
            assertNotNull(controls.savePrompt)
            assertNotNull(controls.places)
            assertNotNull(controls.compass)
            // Five buttons, the prompt, Places and the compass. The count is asserted, not just the
            // nullability, so that adding a control to Controls without adding
            // it to visible() fails here rather than silently leaving it out of
            // every sweep in this file - which is the shape of the vc66 miss.
            assertEquals(8, controls.visible().size)
            assertEquals(5, controls.buttons().size)
        }
    }

    // ---- the vc66 miss -----------------------------------------------------

    /**
     * The filter/offline column must be placed from [MapControlLayout], not by
     * hand in the UI.
     *
     * A geometry test cannot see a control that was never handed to the
     * geometry, which is exactly how vc66 shipped: the sweep was green and the
     * photographed overlap was still there. This reads the UI source instead.
     *
     * It proves only that the two buttons are driven by this object and that
     * the hand-written placement is gone - not that some future third control
     * is wired up. That remains a review question; this just closes the one
     * that got through.
     */
    @Test
    fun `the filter and offline buttons are placed from this object, not by hand`() {
        val source = mainActivitySource()
        assertTrue(
            "MainActivity must gate the filter button on MapControlLayout",
            source.contains("controls.filter"),
        )
        assertTrue(
            "MainActivity must gate the offline button on MapControlLayout",
            source.contains("controls.offline"),
        )
        assertTrue(
            "MainActivity must compose the folded arrangement this object chose",
            source.contains("controls.topArrangement"),
        )
        // The literal that placed the column by hand, and with it the whole
        // class of bug: a floating control positioned from a magic number.
        assertFalse(
            "the hand-placed TopEnd column is back",
            source.contains("padding(end = 16.dp, top = 8.dp)"),
        )
    }

    @Test
    fun `the vc66 miss itself - the offline button over the plus`() {
        // A 392dp phone with a camera verdict and a radio alert up: about 240dp
        // of map. This is the photograph.
        val controls = MapControlLayout.layout(392f, 240f, wantSavePrompt = true)
        val offline = controls.offline
        val zoomIn = controls.zoomIn
        assertNotNull("the offline button must still be there", offline)
        assertNotNull("the + button must still be there", zoomIn)
        assertFalse("the offline button covers +", offline!!.overlaps(zoomIn!!))
        assertTrue(allPairs(controls).isEmpty())
    }

    @Test
    fun `the vc66 geometry really did collide, so this test can tell`() {
        // Rebuilt by hand from the shipped constants: the stacked top pair
        // reaching 96dp down, and the stacked locate button whose top is 160dp
        // up. On a 240dp map those overlap by 16dp. If this assertion ever
        // fails, the regression tests above are measuring the wrong thing.
        val height = 240f
        val oldOffline = MapControlLayout.Rect(
            left = 336f,
            right = 376f,
            bottom = height - 96f,
            top = height - 56f,
        )
        val oldLocate = MapControlLayout.Rect(
            left = 336f,
            right = 376f,
            bottom = 120f,
            top = 160f,
        )
        assertTrue("the reported overlap must be reproducible", oldOffline.overlaps(oldLocate))
        assertEquals(
            MapControlLayout.BOTH_STACKED_MIN_HEIGHT_DP,
            264f,
            0.001f,
        )
    }

    // ---- folding rather than dropping --------------------------------------

    @Test
    fun `nothing is dropped at any height a real phone produces`() {
        // The condition vc66 failed. "No overlap" is trivially satisfiable by
        // showing nothing; this is the other half of the contract.
        for (width in widths) {
            var height = MapControlLayout.PHONE_WARNED_HEIGHT_DP
            while (height <= 1200f) {
                val controls = MapControlLayout.layout(width, height, wantSavePrompt = true)
                val why = "dropped a control at $width x $height: $controls"
                assertNotNull(why, controls.zoomIn)
                assertNotNull(why, controls.zoomOut)
                assertNotNull(why, controls.locate)
                assertNotNull(why, controls.filter)
                assertNotNull(why, controls.offline)
                assertEquals(why, 5, controls.buttons().size)
                assertNotNull(why, controls.places)
                assertNotNull(why, controls.compass)
                height += 1f
            }
        }
    }

    @Test
    fun `the bottom block folds into a row instead of losing a button`() {
        val controls = MapControlLayout.layout(392f, 240f, wantSavePrompt = true)
        assertEquals(
            MapControlLayout.Arrangement.SIDE_BY_SIDE,
            controls.bottomArrangement,
        )
        val zoomIn = controls.zoomIn!!
        val zoomOut = controls.zoomOut!!
        val locate = controls.locate!!
        // One row: all three share a bottom edge.
        assertEquals(zoomIn.bottom, zoomOut.bottom, 0.001f)
        assertEquals(zoomIn.bottom, locate.bottom, 0.001f)
        // Reading left to right: locate, minus, plus. The zoom pair stays
        // adjacent, with minus left of plus as a horizontal zoom control is
        // always drawn, and locate takes the inner slot.
        assertTrue("locate should be leftmost", locate.right <= zoomOut.left)
        assertTrue("minus should be left of plus", zoomOut.right <= zoomIn.left)
        assertEquals(MapControlLayout.GAP_DP, zoomIn.left - zoomOut.right, 0.001f)
        assertEquals(MapControlLayout.GAP_DP, zoomOut.left - locate.right, 0.001f)
    }

    @Test
    fun `the top pair folds too when the map is shorter still`() {
        val controls = MapControlLayout.layout(392f, 130f, wantSavePrompt = false)
        assertEquals(MapControlLayout.Arrangement.SIDE_BY_SIDE, controls.topArrangement)
        val filter = controls.filter!!
        val offline = controls.offline!!
        assertEquals(filter.bottom, offline.bottom, 0.001f)
        // Filter stays the one nearest the edge it was on: topmost when
        // stacked, outermost when folded.
        assertTrue("filter should be outermost", offline.right <= filter.left)
        // And all five are still there at 130dp.
        assertEquals(5, controls.buttons().size)
        assertTrue(allPairs(controls).isEmpty())
    }

    @Test
    fun `the arrangement only ever gets taller as the map grows`() {
        // Folding is a concession. Once there is room to stack, it stacks, and
        // it never folds back on a taller map - that would be the controls
        // rearranging themselves under the user's thumb for no reason.
        for (width in widths) {
            var sawStackedBottom = false
            var sawStackedTop = false
            var height = 0f
            while (height <= 1200f) {
                val controls = MapControlLayout.layout(width, height, wantSavePrompt = true)
                if (controls.bottomArrangement == MapControlLayout.Arrangement.STACKED &&
                    controls.locate != null
                ) {
                    sawStackedBottom = true
                }
                if (controls.topArrangement == MapControlLayout.Arrangement.STACKED &&
                    controls.offline != null
                ) {
                    sawStackedTop = true
                }
                if (sawStackedBottom && controls.locate != null) {
                    assertEquals(
                        "bottom block re-folded at $width x $height",
                        MapControlLayout.Arrangement.STACKED,
                        controls.bottomArrangement,
                    )
                }
                if (sawStackedTop && controls.offline != null) {
                    assertEquals(
                        "top block re-folded at $width x $height",
                        MapControlLayout.Arrangement.STACKED,
                        controls.topArrangement,
                    )
                }
                height += 1f
            }
        }
    }

    @Test
    fun `the save prompt clears the leftmost button, whatever the arrangement`() {
        // The structural guarantee, restated for a layout that can now reach
        // three slots in: the prompt is measured from the leftmost button
        // actually placed, not from a fixed column, so a folded bottom row
        // cannot grow back under it.
        for (width in widths) {
            var height = 0f
            while (height <= 1200f) {
                val controls = MapControlLayout.layout(width, height, wantSavePrompt = true)
                val prompt = controls.savePrompt
                if (prompt != null) {
                    val leftmost = controls.buttons().minOfOrNull { it.left }
                    if (leftmost != null) {
                        assertTrue(
                            "prompt right ${prompt.right} reaches $leftmost at $width x $height",
                            prompt.right <= leftmost - MapControlLayout.GAP_DP + 0.001f,
                        )
                    }
                }
                height += 1f
            }
        }
    }

    @Test
    fun `the top pair is kept last, because it is always reachable`() {
        // Below every arrangement that holds all five, dropping starts again.
        // The top pair goes last: it is anchored to the top edge, so it is the
        // one that a shrinking map cannot push off screen.
        for (width in widths) {
            var height = 0f
            while (height <= 1200f) {
                val controls = MapControlLayout.layout(width, height, wantSavePrompt = true)
                if (controls.locate != null) {
                    assertNotNull(
                        "locate kept while filter was dropped at $width x $height",
                        controls.filter,
                    )
                }
                height += 1f
            }
        }
    }

    @Test
    fun `Places and the compass are placed from this object, not by hand`() {
        val source = mainActivitySource()
        assertTrue(source.contains("controls.places"))
        assertTrue(source.contains("controls.compass"))
        assertFalse(
            "the hand-placed compass is back",
            source.contains("padding(start = 8.dp, top = 8.dp)"),
        )
    }

    @Test
    fun `Places sits above the compass, on the left, and neither vanishes as the map grows`() {
        for (width in widths) {
            var sawPlaces = false
            var sawCompass = false
            var height = 0f
            while (height <= 1200f) {
                val controls = MapControlLayout.layout(width, height, wantSavePrompt = true)
                if (controls.places != null) sawPlaces = true
                if (controls.compass != null) sawCompass = true
                if (sawPlaces) assertNotNull("Places vanished at $width x $height", controls.places)
                if (sawCompass) assertNotNull("compass vanished at $width x $height", controls.compass)
                val places = controls.places
                val compass = controls.compass
                if (places != null && compass != null) {
                    assertTrue(places.bottom >= compass.top + MapControlLayout.GAP_DP - 0.001f)
                    assertTrue(places.right < width / 2f)
                }
                height += 1f
            }
        }
    }

    /** The UI source, found by walking up from wherever the test runner starts. */
    private fun mainActivitySource(): String {
        val relative = "app/src/main/java/com/katydid/app/MainActivity.kt"
        var dir: File? = File(".").absoluteFile
        while (dir != null) {
            val direct = File(dir, relative)
            if (direct.isFile) return direct.readText()
            val fromModule = File(dir, "src/main/java/com/katydid/app/MainActivity.kt")
            if (fromModule.isFile) return fromModule.readText()
            dir = dir.parentFile
        }
        throw AssertionError("could not find MainActivity.kt from ${File(".").absolutePath}")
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
