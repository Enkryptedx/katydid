package com.katydid.app

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import com.katydid.app.design.RadarBlip
import com.katydid.app.design.RadarGeometry
import com.katydid.app.design.radarDescription
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

/**
 * Tapping a radar dot: the geometry the drawing and the tap share, the 48 dp
 * touch target, overlapping dots handed back together, the honesty rule
 * (angle is a hash, not a bearing), and the words.
 */
class RadarTapTest {

    private fun blip(id: String, strength: Float) = RadarBlip(id, strength, Color.White)
    private val centre = Offset(500f, 500f)
    private val maxRadius = 460f

    @Test
    fun `a dot is where it is drawn, and a tap on it finds it`() {
        val placed = RadarGeometry.place(listOf(blip("bt:a", 0.5f)), centre, maxRadius)
        val p = placed.single().centre
        // The tap lands exactly on the centre of the drawn dot.
        assertEquals(listOf("bt:a"), RadarGeometry.hitTest(placed, p, 66f).map { it.id })
        // ...and 66 px away in any direction still counts (48 dp at ~2.75x = 132 px wide).
        assertEquals(1, RadarGeometry.hitTest(placed, p + Offset(60f, 20f), 66f).size)
        // ...but a tap well outside does not.
        assertTrue(RadarGeometry.hitTest(placed, p + Offset(100f, 0f), 66f).isEmpty())
    }

    @Test
    fun `the touch target is at least 48 dp`() {
        assertTrue(RadarGeometry.MIN_TOUCH_DP >= 48f)
    }

    @Test
    fun `overlapping dots are both returned, nearest first`() {
        // Two ids whose hash angles are close and whose strengths match land
        // near each other; force it by choosing identical strength and
        // searching for a pair within 30 px.
        val ids = (0 until 400).map { "bt:$it" }
        val placed = RadarGeometry.place(ids.map { blip(it, 0.5f) }, centre, maxRadius)
        val pair = placed.flatMap { a -> placed.filter { b -> b.blip.id < a.blip.id && hypot(a.centre.x - b.centre.x, a.centre.y - b.centre.y) < 30f }.map { a to it } }.first()
        val tap = Offset((pair.first.centre.x + pair.second.centre.x) / 2f + 1f, (pair.first.centre.y + pair.second.centre.y) / 2f)
        val hits = RadarGeometry.hitTest(placed, tap, 66f)
        assertTrue(hits.size >= 2)
        assertTrue(hits.map { it.id }.containsAll(listOf(pair.first.blip.id, pair.second.blip.id)))
        val d0 = placed.first { it.blip.id == hits[0].id }.centre.let { hypot(it.x - tap.x, it.y - tap.y) }
        val d1 = placed.first { it.blip.id == hits[1].id }.centre.let { hypot(it.x - tap.x, it.y - tap.y) }
        assertTrue(d0 <= d1)
    }

    @Test
    fun `angle is a hash of the id and says nothing about direction`() {
        // Same id, same angle, whatever the strength; different ids scatter.
        assertEquals(RadarGeometry.angleDegrees("bt:x"), RadarGeometry.angleDegrees("bt:x"))
        val angles = (0 until 50).map { RadarGeometry.angleDegrees("bt:$it") }.toSet()
        assertTrue(angles.size > 30)
        // Strength moves the dot along its ray only.
        val near = RadarGeometry.place(listOf(blip("k", 0.9f)), centre, maxRadius).single().centre
        val far = RadarGeometry.place(listOf(blip("k", 0.1f)), centre, maxRadius).single().centre
        val rNear = hypot(near.x - centre.x, near.y - centre.y); val rFar = hypot(far.x - centre.x, far.y - centre.y)
        assertTrue(rNear < rFar)
        assertEquals(RadarGeometry.radiusFraction(0.9f) * maxRadius, rNear, 0.5f)
        // Never on top of "you".
        assertTrue(RadarGeometry.radiusFraction(1f) >= 0.20f)
    }

    @Test
    fun `TalkBack hears the honesty rule and the tap hint`() {
        val d = radarDescription(3, hasHighlight = false)
        assertTrue(d, "3 signals heard" in d)
        assertTrue(d, "not which direction" in d)
        assertTrue(d, "Tap a dot" in d)
        assertTrue(radarDescription(1, true).contains("1 signal heard"))
        assertTrue(radarDescription(1, true).contains("highlighted"))
        assertTrue(radarDescription(0, false).contains("no signals heard"))
    }

    @Test
    fun `a gone signal says No longer heard, never clear`() {
        assertEquals("No longer heard", RADAR_GONE_NOTE)
        assertFalse(RADAR_GONE_NOTE.lowercase().contains("clear"))
        for (n in 0..3) assertFalse(radarDescription(n, false).lowercase().contains("clear"))
    }

    @Test
    fun `the radar draws the same fourteen devices the dots are hit-tested against`() {
        val devices = (0 until 20).map { i ->
            DetectedDevice("bt:$i", RadioKind.BLUETOOTH, "$i", null, -60, null, null, 0L)
        }
        assertEquals(14, RADAR_MAX_DOTS)
        assertEquals(devices.take(14), radarDevices(devices))
    }
}

class RadarScrollTargetTest {
    private fun rows(vararg keys: String, headers: Int = 2) =
        keys.mapIndexed { i, k -> (headers + i) to ("ALL:$k" as Any?) }

    @org.junit.Test
    fun `a card already visible lower down is scrolled to exactly, after the re-sort`() {
        // After the re-sort the focused card is the first row (index 2).
        val laidOut = listOf(0 to null, 1 to null) + rows("bt:focus", "bt:b", "bt:c")
        org.junit.Assert.assertEquals(2, scrollTargetFor(laidOut, 20, "bt:focus"))
        // A third card that is still visible resolves to its own index.
        org.junit.Assert.assertEquals(4, scrollTargetFor(laidOut, 20, "bt:c"))
    }

    @org.junit.Test
    fun `an off-screen card lands on the radar so the rows under it show`() {
        val laidOut = listOf(0 to null, 1 to null) + rows("bt:a", "bt:b")
        org.junit.Assert.assertEquals(FIRST_DEVICE_ROW_FALLBACK, scrollTargetFor(laidOut, 40, "bt:offscreen"))
    }

    @org.junit.Test
    fun `an extra header such as the crash card shifts the rows and the target with them`() {
        // status bar, crash card, verdict, radar... then rows start at 5.
        val laidOut = listOf(0 to null, 1 to null, 2 to null, 3 to null, 4 to null) + rows("bt:focus", "bt:b", headers = 5)
        org.junit.Assert.assertEquals(5, scrollTargetFor(laidOut, 30, "bt:focus"))
        org.junit.Assert.assertEquals(6, scrollTargetFor(laidOut, 30, "bt:b"))
    }

    @org.junit.Test
    fun `the target is always inside the list`() {
        org.junit.Assert.assertEquals(0, scrollTargetFor(emptyList(), 1, "bt:x"))
        org.junit.Assert.assertEquals(0, scrollTargetFor(emptyList(), 0, "bt:x"))
    }
}
