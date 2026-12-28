package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Locks [classifyCameraType] before the map is replaced.
 *
 * The rule ORDER is the logic in that function, not an implementation detail:
 * the strings overlap, so "ALPR;camera" is a plate reader that also contains
 * the word "camera", and `traffic_monitoring_camera` contains "camera" too.
 * A tidy-up into a `when` would silently re-sort those and move cameras
 * between families - which, for a plate-reader warning app, means a plate
 * reader quietly becoming a generic camera.
 *
 * These tests exist to fail loudly if that happens during the MapLibre move.
 */
class ClassifyCameraTypeTest {

    @Test
    fun `plate readers win over the generic camera rule`() {
        // The overlap case: contains "camera", must still be ALPR.
        assertEquals(CameraKind.ALPR, classifyCameraType("ALPR;camera"))
        assertEquals(CameraKind.ALPR, classifyCameraType("ALPR"))
        assertEquals(CameraKind.ALPR, classifyCameraType("anpr"))
        // Known misspelling carried from the upstream data.
        assertEquals(CameraKind.ALPR, classifyCameraType("alrp"))
    }

    @Test
    fun `gunshot detectors win over the generic camera rule`() {
        assertEquals(CameraKind.GUNSHOT, classifyCameraType("gunshot_detector"))
        assertEquals(CameraKind.GUNSHOT, classifyCameraType("ShotSpotter"))
        assertEquals(CameraKind.GUNSHOT, classifyCameraType("acoustic_detection"))
        assertEquals(CameraKind.GUNSHOT, classifyCameraType("gunfire"))
    }

    @Test
    fun `the three reserved camera strings are not swallowed by the camera rule`() {
        assertEquals(CameraKind.RED_LIGHT, classifyCameraType("red_light_camera"))
        assertEquals(CameraKind.SPEED, classifyCameraType("speed_camera"))
        assertEquals(CameraKind.TRAFFIC, classifyCameraType("traffic_monitoring_camera"))
    }

    @Test
    fun `traffic monitoring matches with a state-source suffix`() {
        // Matched with contains(), so the KYTC-suffixed form must still land
        // in TRAFFIC rather than falling through to CAMERA.
        assertEquals(CameraKind.TRAFFIC, classifyCameraType("traffic_monitoring_camera:KYTC"))
    }

    @Test
    fun `generic camera words land in CAMERA`() {
        assertEquals(CameraKind.CAMERA, classifyCameraType("camera"))
        assertEquals(CameraKind.CAMERA, classifyCameraType("webcam"))
        assertEquals(CameraKind.CAMERA, classifyCameraType("ptz"))
        assertEquals(CameraKind.CAMERA, classifyCameraType("red_light"))
        assertEquals(CameraKind.CAMERA, classifyCameraType("traffic"))
    }

    @Test
    fun `unknown, empty and null all fall to OTHER`() {
        assertEquals(CameraKind.OTHER, classifyCameraType(null))
        assertEquals(CameraKind.OTHER, classifyCameraType(""))
        assertEquals(CameraKind.OTHER, classifyCameraType("   "))
        assertEquals(CameraKind.OTHER, classifyCameraType("guard"))
        assertEquals(CameraKind.OTHER, classifyCameraType("public"))
    }

    @Test
    fun `classification is case and whitespace insensitive`() {
        assertEquals(CameraKind.ALPR, classifyCameraType("  ALPR  "))
        assertEquals(CameraKind.GUNSHOT, classifyCameraType("GUNSHOT_DETECTOR"))
        assertEquals(CameraKind.SPEED, classifyCameraType("Speed_Camera"))
    }

    @Test
    fun `only SPEED RED_LIGHT and TRAFFIC are silent kinds`() {
        // The banner is computed over alerting kinds only. If this set moves,
        // the proximity warning changes meaning without anyone editing
        // ProximityAlert.kt.
        val silent = CameraKind.entries.filterNot { it.alerts }.toSet()
        assertEquals(
            setOf(CameraKind.SPEED, CameraKind.RED_LIGHT, CameraKind.TRAFFIC),
            silent,
        )
    }
}
