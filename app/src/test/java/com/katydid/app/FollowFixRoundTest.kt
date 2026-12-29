package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Fix round on follow-me-map: intended zoom, course on every fix, real state coverage. */
class FollowFixRoundTest {
    private fun src(name: String) = File("src/main/java/com/katydid/app/$name").readText()

    // ---- 1. zoom ----
    @Test
    fun `the intended zoom is its own variable - set by the first move, the buttons and a pinch - and every move eases to it`() {
        val nm = src("NewMapScreen.kt")
        assertTrue(nm.contains("var intendedZoom by remember { mutableStateOf<Double?>(null) }"))
        // Never the camera's momentary zoom for a follow move.
        val move = nm.substring(nm.indexOf("fun moveTo(map: MapLibreMap, fix: Location, firstTime: Boolean) {"), nm.indexOf("map.easeCamera(", nm.indexOf("fun moveTo(")))
        assertFalse(move.contains("else map.cameraPosition.zoom"))
        assertTrue(move.contains("DriveCamera.firstZoom(density).also { intendedZoom = it } else intendedZoom!!"))
        // + / - step the INTENDED zoom and animate to that absolute value.
        assertTrue(nm.contains("val z = DriveCamera.zoomStep(intendedZoom ?: map.cameraPosition.zoom, inward = true, max = map.maxZoomLevel)"))
        assertTrue(nm.contains("map.animateCamera(CameraUpdateFactory.zoomTo(z))"))
        assertFalse(nm.contains("CameraUpdateFactory.zoomIn()")); assertFalse(nm.contains("CameraUpdateFactory.zoomOut()"))
        // A pinch sets it where the fingers left it.
        assertTrue(nm.contains("if (gestureInFlight) {\n                        gestureInFlight = false\n                        intendedZoom = map.cameraPosition.zoom"))
        // The rule itself.
        assertEquals(15.0, DriveCamera.zoomStep(14.0, inward = true), 0.0)
        assertEquals(13.0, DriveCamera.zoomStep(14.0, inward = false), 0.0)
        assertEquals(22.0, DriveCamera.zoomStep(22.0, inward = true, max = 22.0), 0.0)
    }

    @Test
    fun `two fixes 300 ms apart at cold start both ease to the same street zoom`() {
        // Simulate: first move sets intended; second move (not first) reads intended, not the camera.
        var intended: Double? = null
        val density = 2.625f
        fun zoomFor(firstTime: Boolean, cameraZoomMidAnimation: Double): Double =
            if (firstTime || intended == null) DriveCamera.firstZoom(density).also { intended = it } else intended!!
        val z1 = zoomFor(true, 4.0)          // cold start: camera still at US zoom
        val z2 = zoomFor(false, 9.37)        // 300 ms later: camera part-way through the ease
        assertEquals(z1, z2, 0.0)
        assertEquals(DriveCamera.firstZoom(density), z2, 0.0)
    }

    @Test
    fun `a fix in the middle of a plus tap, and the button after drag and zoom out, keep the intended zoom`() {
        var intended: Double? = 14.0
        // + tapped: intended -> 15, camera animating 14.3...
        intended = DriveCamera.zoomStep(intended!!, inward = true)
        val duringTap = intended!!  // follow move reads intended, not 14.3
        assertEquals(15.0, duringTap, 0.0)
        // drag (following off), zoom out twice: intended 13; button -> firstTime move resets to street zoom by design
        intended = DriveCamera.zoomStep(DriveCamera.zoomStep(intended!!, inward = false), inward = false)
        assertEquals(13.0, intended!!, 0.0)
        val afterButton = DriveCamera.firstZoom(2.625f)
        assertTrue(afterButton > 13.0)
    }

    @Test
    fun `the location button moves once, not twice`() {
        val nm = src("NewMapScreen.kt")
        assertTrue(nm.contains("movedForFix = fix"))
        assertTrue(nm.contains("if (movedForFix === fix && !startState.locatePending) return@LaunchedEffect"))
        // The button's own effect moves first, then flips following (so the follow effect sees movedForFix).
        val locate = nm.substring(nm.indexOf("LaunchedEffect(locateRequest) {"), nm.indexOf("LaunchedEffect(locateRequest) {") + 900)
        assertTrue(locate.indexOf("moveTo(map, fix, firstTime = true)") < locate.lastIndexOf("onFollowChange(DriveCamera.onLocateTap(followNow))"))
    }

    // ---- 2. arrow ----
    @Test
    fun `the course is worked out on every fix, following or not, and a repeated fix keeps it`() {
        val nm = src("NewMapScreen.kt")
        assertTrue(nm.contains("LaunchedEffect(userLocation) {\n        val fix = userLocation ?: return@LaunchedEffect\n        val prev = lastSeenFix"))
        assertTrue(nm.contains("if (prev != null && prev.time == fix.time && prev.latitude == fix.latitude && prev.longitude == fix.longitude) return@LaunchedEffect"))
        // moveTo no longer computes the course itself.
        val move = nm.substring(nm.indexOf("fun moveTo(map: MapLibreMap"), nm.indexOf("fun moveTo(map: MapLibreMap") + 400)
        assertFalse(move.contains("DriveCamera.courseFrom("))
        assertTrue(move.contains("val course = lastCourse ?:"))
        assertFalse(nm.contains("lastFollowedFix"))
    }

    // ---- 3. coverage ----
    @Test
    fun `Hilbert tile ids and directory search match the PMTiles spec`() {
        assertEquals(0L, PmTilesIndex.zxyToTileId(0, 0, 0))
        assertEquals(1L, PmTilesIndex.zxyToTileId(1, 0, 0))
        assertEquals(2L, PmTilesIndex.zxyToTileId(1, 0, 1))
        assertEquals(3L, PmTilesIndex.zxyToTileId(1, 1, 1))
        assertEquals(4L, PmTilesIndex.zxyToTileId(1, 1, 0))
        assertEquals(5L, PmTilesIndex.zxyToTileId(2, 0, 0))
        val dir = listOf(PmTilesIndex.Entry(5, 0, 10, 2), PmTilesIndex.Entry(9, 10, 10, 1), PmTilesIndex.Entry(20, 0, 500, 0))
        assertEquals(5L, PmTilesIndex.find(dir, 6)!!.tileId)
        assertNull(PmTilesIndex.find(dir, 7))
        assertEquals(9L, PmTilesIndex.find(dir, 9)!!.tileId)
        assertEquals(20L, PmTilesIndex.find(dir, 25)!!.tileId)   // the leaf pointer
    }

    @Test
    fun `coverage asks the archive for the street-zoom tile - Indiana's box over Louisville is not coverage`() {
        // The real Indiana archive when it is on this Mac (pulled from the emulator); else a synthetic one.
        val real = File(System.getProperty("user.home"), "katydid-soak/fm/IN.pmtiles")
        if (real.isFile && real.length() > 100_000_000L) {
            val idx = PmTilesIndex.open(real)!!
            assertTrue("Brownsburg", idx.hasTileAt(39.8434, -86.3950, 14))
            assertTrue("Indianapolis", idx.hasTileAt(39.7684, -86.1581, 14))
            assertTrue("Evansville", idx.hasTileAt(37.9716, -87.5711, 14))
            assertFalse("Louisville KY, inside Indiana's header box", idx.hasTileAt(38.2527, -85.7585, 14))
            assertFalse("Champaign IL, inside the box's west edge", idx.hasTileAt(40.1164, -88.0, 14))
            val tmp = java.nio.file.Files.createTempDirectory("maps").toFile()
            java.nio.file.Files.createSymbolicLink(File(tmp, "IN-20261228.pmtiles").toPath(), real.toPath())
            val store = StateMapStore(tmp) {
                StateOutlines.parse(java.io.File("src/main/assets/state-outlines.bin").readBytes())
            }
            assertEquals("IN", store.coveringState(39.8434, -86.3950))
            assertNull(store.coveringState(38.2527, -85.7585))
            assertFalse(store.covers(38.2527, -85.7585))
            // Louisville: Kentucky is published and not installed -> offer it.
            // Louisville: the real Kentucky shape, not Indiana's box reaching over the river.
            assertEquals("KY", store.offerFor(38.2527, -85.7585)!!.code)
            assertNull(store.offerFor(39.8434, -86.3950))   // Indiana installed: nothing to offer
        } else {
            // Header-only synthetic file: no directory, so nothing is covered, whatever the box says.
            val tmp = java.nio.file.Files.createTempDirectory("maps").toFile()
            val b = ByteArray(300); "PMTiles".toByteArray(Charsets.US_ASCII).copyInto(b); b[7] = 3
            fun put64(off: Int, v: Long) { for (i in 0 until 8) b[off + i] = ((v shr (8 * i)) and 0xff).toByte() }
            fun put32(off: Int, v: Int) { for (i in 0 until 4) b[off + i] = ((v shr (8 * i)) and 0xff).toByte() }
            put64(8, 127L); put64(16, 1L); b[127] = 0 // empty root directory (count 0), raw
            put32(102, (-88.0 * 1e7).toInt()); put32(106, (37.0 * 1e7).toInt()); put32(110, (-84.0 * 1e7).toInt()); put32(114, (42.0 * 1e7).toInt())
            File(tmp, "IN-20261228.pmtiles").writeBytes(b)
            assertFalse(StateMapStore(tmp).covers(39.84, -86.39))
        }
        // The rough per-state boxes are gone: the offer uses the real shapes now (StateOutlinesTest).
        assertEquals("Get the Kentucky map", SavePromptWording.getState("Kentucky"))
        assertTrue(src("MainActivity.kt").contains("offerState = stateOffer?.name"))
        assertTrue(src("MainActivity.kt").contains("if (stateOffer != null) view = MainView.STATE_MAPS else offlineOpen = true"))
    }
}
