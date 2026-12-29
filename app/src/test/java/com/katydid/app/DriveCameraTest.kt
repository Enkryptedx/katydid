package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import com.katydid.app.DriveCamera.Follow

/** Items 1-6 of the follow-me-map round. */
@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
class DriveCameraTest {
    private fun src(name: String) = File("src/main/java/com/katydid/app/$name").readText()
    private fun course(speed: Float, bearing: Float?, has: Boolean = bearing != null) = DriveCamera.Course(speed, bearing, has)

    // ---- 1. following ----
    @Test
    fun `following is on at start, a drag or a camera tap stops it, the button restarts it, zoom does nothing`() {
        val s0 = Follow.START
        assertTrue(s0.following); assertFalse(s0.userDragged)
        val dragged = DriveCamera.onUserMoved(s0)
        assertFalse(dragged.following); assertTrue(dragged.userDragged)
        assertEquals(dragged, DriveCamera.onZoomButton(dragged))
        assertEquals(s0, DriveCamera.onZoomButton(s0))
        val back = DriveCamera.onLocateTap(dragged)
        assertTrue(back.following); assertFalse(back.userDragged)
    }

    @Test
    fun `a stale fix is never followed and a late first fix never pulls a dragged map`() {
        assertTrue(DriveCamera.mayMove(Follow.START, fixAgeMs = 1_000, staleAfterMs = 60_000))
        // Newer than the 5-second age clock's last tick: negative age, still fresh.
        assertTrue(DriveCamera.mayMove(Follow.START, fixAgeMs = -3_000, staleAfterMs = 60_000))
        assertTrue(DriveCamera.mayMove(Follow.START, fixAgeMs = 60_000, staleAfterMs = 60_000))
        assertFalse(DriveCamera.mayMove(Follow.START, fixAgeMs = 61_000, staleAfterMs = 60_000))
        assertFalse(DriveCamera.mayMove(DriveCamera.onUserMoved(Follow.START), fixAgeMs = 0, staleAfterMs = 60_000))
    }

    @Test
    fun `the map wires following - drag and camera tap stop it, zoom buttons do not, state lives in the activity`() {
        val nm = src("NewMapScreen.kt")
        assertTrue(nm.contains("if (followNow.following) onFollowChange(DriveCamera.onUserMoved(followNow))"))
        assertTrue(nm.contains("if (hit != null && followNow.following) onFollowChange(DriveCamera.onUserMoved(followNow))"))
        assertTrue(nm.contains("zoomControls.zoomIn = { map.animateCamera(CameraUpdateFactory.zoomIn()) }"))
        assertFalse(nm.contains("startState = startState.copy(userMoved = true)\n                map.animateCamera(CameraUpdateFactory.zoomIn())"))
        assertTrue(nm.contains("DriveCamera.mayMove(follow, age, Tuning.FIX_STALE_AFTER_MS)"))
        // The first centre uses the last known fix even when old; later moves need a fresh one.
        assertTrue(nm.contains("val age = if (firstTime) 0L else (fixAgeMs ?: 0L)"))
        val main = src("MainActivity.kt")
        assertTrue(main.contains("var followOn by rememberSaveable { mutableStateOf(true) }"))
        assertTrue(main.contains("var followDragged by rememberSaveable { mutableStateOf(false) }"))
        // Two looks, two labels.
        assertEquals("Following you. Tap to re-center.", LocateButtonWording.FOLLOWING)
        assertEquals("Locate me and follow", LocateButtonWording.NOT_FOLLOWING)
        assertTrue(main.contains("containerColor = if (following) accent else disc"))
    }

    // ---- 2. heading up ----
    @Test
    fun `heading follows the GPS course only when moving, holds when slow, ignores wobble, north-up is zero`() {
        assertEquals(90.0, DriveCamera.headingFor(course(10f, 90f), headingUp = true, held = 0.0), 0.0)
        // stopped at a light: hold
        assertEquals(90.0, DriveCamera.headingFor(course(0f, 270f), headingUp = true, held = 90.0), 0.0)
        assertEquals(90.0, DriveCamera.headingFor(course(2.0f, 270f), headingUp = true, held = 90.0), 0.0)
        // no bearing from the fix: hold
        assertEquals(90.0, DriveCamera.headingFor(course(10f, null), headingUp = true, held = 90.0), 0.0)
        assertEquals(90.0, DriveCamera.headingFor(course(10f, 180f, has = false), headingUp = true, held = 90.0), 0.0)
        // wobble under 4 degrees: hold
        assertEquals(90.0, DriveCamera.headingFor(course(10f, 93f), headingUp = true, held = 90.0), 0.0)
        assertEquals(96.0, DriveCamera.headingFor(course(10f, 96f), headingUp = true, held = 90.0), 0.0)
        // north-up: always 0
        assertEquals(0.0, DriveCamera.headingFor(course(10f, 90f), headingUp = false, held = 90.0), 0.0)
    }

    @Test
    fun `a course can be read from two fixes when the fix carries no bearing - never from a compass`() {
        // Fix says bearing: use it (no accuracy given, or a tight one).
        assertEquals(90f, DriveCamera.courseFrom(null, null, null, 39.8, -86.4, 2000, 15f, 90f, true).bearingDeg)
        assertEquals(90f, DriveCamera.courseFrom(null, null, null, 39.8, -86.4, 2000, 15f, 90f, true, bearingAccuracyDeg = 5f).bearingDeg)
        // A wide bearing accuracy (the emulator's 30 degrees at bearing 0) is not trusted: the track wins.
        val east = -86.4 + 30.0 / (111_320.0 * Math.cos(Math.toRadians(39.8)))
        val tracked = DriveCamera.courseFrom(39.8, -86.4, 0, 39.8, east, 2000, 15f, 0f, true, bearingAccuracyDeg = 30f)
        assertTrue(tracked.hasBearing); assertEquals(90.0, tracked.bearingDeg!!.toDouble(), 0.5)
        assertFalse(DriveCamera.courseFrom(null, null, null, 39.8, -86.4, 2000, 15f, 0f, true, bearingAccuracyDeg = 30f).hasBearing)
        // No bearing, no previous fix: unknown.
        assertFalse(DriveCamera.courseFrom(null, null, null, 39.8, -86.4, 2000, 15f, null, false).hasBearing)
        // No bearing, previous fix 30 m due east 2 s ago: course 90, speed from the fix.
        val c = DriveCamera.courseFrom(39.8, -86.4, 0, 39.8, -86.4 + 30.0 / (111_320.0 * Math.cos(Math.toRadians(39.8))), 2000, 15f, null, false)
        assertTrue(c.hasBearing); assertEquals(90.0, c.bearingDeg!!.toDouble(), 0.5); assertEquals(15f, c.speedMps)
        // Speed unknown too: from distance over time (~15 m/s).
        val c2 = DriveCamera.courseFrom(39.8, -86.4, 0, 39.8, -86.4 + 30.0 / (111_320.0 * Math.cos(Math.toRadians(39.8))), 2000, 0f, null, false)
        assertEquals(15f, c2.speedMps, 0.5f)
        // Parked with GPS jitter (3 m): no direction invented.
        assertFalse(DriveCamera.courseFrom(39.8, -86.4, 0, 39.80002, -86.4, 2000, 0f, null, false).hasBearing)
        assertEquals(0.0, DriveCamera.bearingBetween(39.0, -86.0, 40.0, -86.0), 0.01)
        assertEquals(180.0, DriveCamera.bearingBetween(40.0, -86.0, 39.0, -86.0), 0.01)
    }

    @Test
    fun `turns go the short way round`() {
        assertEquals(20.0, DriveCamera.shortestDelta(350.0, 10.0), 0.0)
        assertEquals(-20.0, DriveCamera.shortestDelta(10.0, 350.0), 0.0)
        assertEquals(180.0, DriveCamera.shortestDelta(0.0, 180.0), 0.0)
        assertEquals(370.0, DriveCamera.easeTargetBearing(350.0, 10.0), 0.0)
        assertEquals(-10.0, DriveCamera.easeTargetBearing(10.0, 350.0), 0.0)
        assertEquals(0.0, DriveCamera.normalize(360.0), 0.0)
        assertEquals(350.0, DriveCamera.normalize(-10.0), 0.0)
    }

    @Test
    fun `compass shows only while turned, arrow only while moving with a course`() {
        assertFalse(DriveCamera.compassVisible(0.0)); assertTrue(DriveCamera.compassVisible(45.0))
        assertTrue(DriveCamera.showArrow(true, true, course(10f, 90f)))
        assertFalse(DriveCamera.showArrow(true, true, course(1f, 90f)))
        assertFalse(DriveCamera.showArrow(false, true, course(10f, 90f)))
        assertFalse(DriveCamera.showArrow(true, false, course(10f, 90f)))
        assertEquals(0.40f, DriveCamera.HEADING_UP_TOP_PADDING, 0.0f)
        assertTrue(Settings.DEFAULT_HEADING_UP)
        assertEquals("Way I'm going", SettingsWording.DIRECTION_HEADING)
        assertEquals("North up", SettingsWording.DIRECTION_NORTH)
        assertEquals("Map direction", SettingsWording.MAP_DIRECTION)
    }

    @Test
    fun `fingers still cannot turn or tilt, labels stay upright, no compass sensor`() {
        val nm = src("NewMapScreen.kt")
        assertTrue(nm.contains("map.uiSettings.isRotateGesturesEnabled = false"))
        assertTrue(nm.contains("map.uiSettings.isTiltGesturesEnabled = false"))
        // Point symbols default to viewport-aligned text, so no layer may force map alignment on text.
        assertFalse(nm.contains("textRotationAlignment(Property.TEXT_ROTATION_ALIGNMENT_MAP)"))
        assertFalse(src("StateMapLayers.kt").contains("TEXT_ROTATION_ALIGNMENT_MAP"))
        // Only the arrow is map-aligned.
        assertEquals(1, Regex("ICON_ROTATION_ALIGNMENT_MAP").findAll(nm).count())
        // Bearing comes from the fix, never a sensor.
        assertFalse(nm.contains("SensorManager")); assertFalse(src("MainActivity.kt").contains("TYPE_ROTATION_VECTOR"))
        assertTrue(nm.contains("bearingDeg = if (fix.hasBearing()) fix.bearing else null"))
        assertTrue(nm.contains("DriveCamera.courseFrom("))
    }

    @Test
    fun `in view counts only what is truly on the turned screen - 0, 45, 90, 200 degrees`() {
        // A 2 x 1 (lon x lat) screen centred at origin, turned by each angle; the
        // axis-aligned box around it is bigger, and a point in the box's corner
        // but outside the turned screen must not count.
        fun quadAt(deg: Double): ViewQuad {
            val a = Math.toRadians(deg)
            fun rot(x: Double, y: Double) = Pair(y * Math.cos(a) + x * Math.sin(a), x * Math.cos(a) - y * Math.sin(a)) // (lat, lon)
            val fl = rot(-1.0, 0.5); val fr = rot(1.0, 0.5); val nr = rot(1.0, -0.5); val nl = rot(-1.0, -0.5)
            return ViewQuad.of(fl, fr, nr, nl)
        }
        for (deg in listOf(0.0, 45.0, 90.0, 200.0)) {
            val q = quadAt(deg)
            assertTrue("centre at $deg", q.contains(0.0, 0.0))
            // A point 1.05 along the screen's own long axis is just off the screen whatever the turn.
            val a = Math.toRadians(deg)
            val offLat = 1.05 * Math.sin(a); val offLon = 1.05 * Math.cos(a)
            assertFalse("off the end at $deg", q.contains(offLat, offLon))
            val inLat = 0.95 * Math.sin(a); val inLon = 0.95 * Math.cos(a)
            assertTrue("on the end at $deg", q.contains(inLat, inLon))
        }
        // The 45-degree box corner: inside the box, outside the screen.
        val q45 = quadAt(45.0)
        assertFalse(q45.contains(1.05, 1.05))
        // And the index honours it.
        val index = CameraIndex(doubleArrayOf(0.0, 1.05), doubleArrayOf(0.0, 1.05), arrayOf("ALPR", "ALPR"), byteArrayOf(0, 0))
        val boxOnly = index.clusterInBounds(-2.0, 2.0, -2.0, 2.0, setOf(CameraKind.ALPR), 0.5, 0.5, 100)
        val turned = index.clusterInBounds(-2.0, 2.0, -2.0, 2.0, setOf(CameraKind.ALPR), 0.5, 0.5, 100, quad = q45)
        assertEquals(2, boxOnly.total); assertEquals(1, turned.total)
        assertTrue(src("NewMapScreen.kt").contains("map.projection.getVisibleRegion(true)"))
    }

    @Test
    fun `alerts do not look at the map at all`() {
        val pa = src("ProximityAlert.kt")
        assertFalse(pa.contains("MapBounds")); assertFalse(pa.contains("bearing")); assertFalse(pa.contains("quad"))
        assertTrue(src("MainActivity.kt").contains("nearestMeters"))
    }

    // ---- 3. light ----
    @Test
    fun `no disk write per move - position saved on pause and dispose, fps timer gone`() {
        val nm = src("NewMapScreen.kt")
        val idle = nm.substring(nm.indexOf("map.addOnCameraIdleListener {"), nm.indexOf("map.addOnCameraIdleListener {") + 500)
        assertFalse(idle.contains("MapStartRule.remember"))
        assertTrue(nm.contains("Lifecycle.Event.ON_PAUSE -> {\n                    // The app is going to the background: this is when the\n                    // position is remembered (on this phone only).\n                    libreMap?.let { rememberPosition(context, it) }"))
        assertTrue(nm.substring(nm.indexOf("onDispose {")).startsWith("onDispose {\n            // The map is closing (tab switch, style swap, release): remember where it was.\n            libreMap?.let { rememberPosition(context, it) }"))
        assertFalse(nm.contains("OnDidFinishRenderingFrameListener"))
        assertFalse(nm.contains("onReadout"))
    }

    // ---- 4. prompt ----
    @Test
    fun `no street-detail prompt on the new map over an installed state`() {
        assertTrue(src("MainActivity.kt").contains("newMapEnabled && stateMaps.store.covers((box.south + box.north) / 2.0, (box.west + box.east) / 2.0) -> false"))
        val tmp = java.nio.file.Files.createTempDirectory("maps").toFile()
        val store = StateMapStore(tmp)
        // A PMTiles header with bounds lon -88..-84, lat 37..42 (Indiana-ish).
        val b = ByteArray(300); "PMTiles".toByteArray(Charsets.US_ASCII).copyInto(b); b[7] = 3
        fun put64(off: Int, v: Long) { for (i in 0 until 8) b[off + i] = ((v shr (8 * i)) and 0xff).toByte() }
        fun put32(off: Int, v: Int) { for (i in 0 until 4) b[off + i] = ((v shr (8 * i)) and 0xff).toByte() }
        put64(8, 127L); put64(16, 50L)
        put32(102, (-88.0 * 1e7).toInt()); put32(106, (37.0 * 1e7).toInt()); put32(110, (-84.0 * 1e7).toInt()); put32(114, (42.0 * 1e7).toInt())
        File(tmp, "IN-20261228.pmtiles").writeBytes(b)
        assertTrue(store.covers(39.84, -86.39))     // Brownsburg
        assertFalse(store.covers(35.0, -86.0))      // south of the box: outside
        assertFalse(store.covers(39.84, -82.0))     // east of the box: outside
        assertFalse(StateMapStore(java.nio.file.Files.createTempDirectory("empty").toFile()).covers(39.84, -86.39))
    }

    // ---- 5. logo ----
    @Test
    fun `MapLibre logo and attribution button are off and the credit line stays`() {
        val nm = src("NewMapScreen.kt")
        assertTrue(nm.contains("map.uiSettings.isLogoEnabled = false"))
        assertTrue(nm.contains("map.uiSettings.isAttributionEnabled = false"))
        assertTrue(src("MainActivity.kt").contains("Map data \u00a9 OpenStreetMap contributors \u00b7 Protomaps \u00b7 MapLibre"))
    }

    // ---- 6. grammar ----
    @Test
    fun `one camera, two cameras - every count`() {
        assertEquals("1 camera in view", MapViewportRules.inViewText(1, false, null))
        assertEquals("2 cameras in view", MapViewportRules.inViewText(2, false, null))
        assertEquals("plate reader", CameraKind.ALPR.countLabel(1)); assertEquals("plate readers", CameraKind.ALPR.countLabel(2))
        assertEquals("camera", CameraKind.CAMERA.countLabel(1)); assertEquals("gunshot detector", CameraKind.GUNSHOT.countLabel(1))
        assertEquals("red-light camera", CameraKind.RED_LIGHT.countLabel(1)); assertEquals("traffic cam", CameraKind.TRAFFIC.countLabel(1))
        assertEquals("other", CameraKind.OTHER.countLabel(1)); assertEquals("other", CameraKind.OTHER.countLabel(0))
        assertEquals("0 plate readers", "${"%,d".format(0)} ${CameraKind.ALPR.countLabel(0)}")
        assertTrue(src("ProximityAlert.kt").contains("""${"$"}{if (index.size == 1) "camera" else "cameras"} on device"""))
    }
}
