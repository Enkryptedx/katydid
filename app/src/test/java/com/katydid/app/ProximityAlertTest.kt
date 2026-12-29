package com.katydid.app

import android.location.Location
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Locks the proximity banner before the map is replaced.
 *
 * Two rules in [resolveBanner] matter more than the thresholds, and both are
 * the kind of thing a refactor silently inverts:
 *
 *  1. **Never falsely reassure.** No dataset, or no fix, must be neutral grey
 *     UNKNOWN - never green "Clear". A green banner on a phone that simply
 *     does not know is the worst possible failure for this app.
 *  2. **A stale dataset still counts as data.** Old camera positions are
 *     reported with their age, not discarded.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ProximityAlertTest {

    @org.junit.Before
    fun metres() { Units.metric = true }

    @org.junit.After
    fun restore() { Units.metric = Settings.DEFAULT_METRIC }

    private fun index(size: Int): CameraIndex = CameraIndex(
        DoubleArray(size) { 38.0 },
        DoubleArray(size) { -85.0 },
        arrayOfNulls(size),
        ByteArray(size) { CameraKind.ALPR.ordinal.toByte() },
    )

    private fun somewhere(): Location = Location("test").apply {
        latitude = 38.2527
        longitude = -85.7585
    }

    // ---- rule 1: never falsely reassure --------------------------------

    @Test
    fun `no dataset is UNKNOWN, never CLEAR`() {
        val banner = resolveBanner(
            user = somewhere(), index = null, nearestMeters = null,
            downloading = false, error = null, ageDays = null,
        )
        assertEquals(AlertLevel.UNKNOWN, banner.level)
        assertEquals(Tuning.UnknownBanner, banner.color)
        assertEquals("Camera data not downloaded yet", banner.headline)
    }

    @Test
    fun `no location fix is UNKNOWN, never CLEAR`() {
        val banner = resolveBanner(
            user = null, index = index(10), nearestMeters = null,
            downloading = false, error = null, ageDays = 0L,
        )
        assertEquals(AlertLevel.UNKNOWN, banner.level)
        assertEquals("Waiting for a location fix", banner.headline)
    }

    @Test
    fun `the no-dataset detail reports downloading and errors distinctly`() {
        val downloading = resolveBanner(null, null, null, true, null, null)
        assertEquals("Downloading the camera dataset\u2026", downloading.detail)

        val failed = resolveBanner(null, null, null, false, "No connection", null)
        assertEquals("No connection", failed.detail)

        val idle = resolveBanner(null, null, null, false, null, null)
        assertEquals("Tap the locate button to download", idle.detail)
    }

    // ---- thresholds -----------------------------------------------------

    @Test
    fun `at or inside 50 m is RED`() {
        assertEquals(AlertLevel.RED, resolveBanner(somewhere(), index(5), 0.0, false, null, 0L).level)
        assertEquals(AlertLevel.RED, resolveBanner(somewhere(), index(5), 50.0, false, null, 0L).level)
        assertEquals(
            Tuning.RedBanner,
            resolveBanner(somewhere(), index(5), 49.9, false, null, 0L).color,
        )
    }

    @Test
    fun `between 50 and 200 m is AMBER`() {
        assertEquals(AlertLevel.AMBER, resolveBanner(somewhere(), index(5), 50.1, false, null, 0L).level)
        assertEquals(AlertLevel.AMBER, resolveBanner(somewhere(), index(5), 200.0, false, null, 0L).level)
        assertEquals(
            Tuning.AmberBanner,
            resolveBanner(somewhere(), index(5), 120.0, false, null, 0L).color,
        )
    }

    @Test
    fun `beyond 200 m is CLEAR and names the distance`() {
        val banner = resolveBanner(somewhere(), index(5), 201.0, false, null, 0L)
        assertEquals(AlertLevel.CLEAR, banner.level)
        // NEUTRAL, not green. Green reads as reassurance about the street;
        // this function only knows about the bundled camera list.
        assertEquals(Tuning.UnknownBanner, banner.color)
        // Printed in the user's units; this test pins metres.
        assertTrue(banner.detail, banner.detail.contains("nearest 201 m"))
    }

    @Test
    fun `the resting headline is about mapped cameras, not the street`() {
        // A green "Clear" beside a police car was the original complaint: it
        // was accurate about the dataset and completely wrong about the
        // surroundings. The headline now says which it means.
        val near = resolveBanner(somewhere(), index(5), 201.0, false, null, 0L)
        assertEquals("No mapped cameras nearby", near.headline)

        val none = resolveBanner(somewhere(), index(5), null, false, null, 0L)
        assertEquals("No mapped cameras nearby", none.headline)
        assertEquals(Tuning.UnknownBanner, none.color)
    }

    @Test
    fun `no camera banner ever claims the area is clear`() {
        // Sweeps the resting states. "Clear" must not come back by accident.
        for (nearest in listOf(null, 201.0, 999.0)) {
            val banner = resolveBanner(somewhere(), index(5), nearest, false, null, 0L)
            assertEquals(AlertLevel.CLEAR, banner.level)
            assertFalse(
                banner.headline,
                banner.headline.equals("Clear", ignoreCase = true),
            )
            assertFalse(banner.headline, banner.headline.contains("police", ignoreCase = true))
        }
    }

    @Test
    fun `nothing within range is CLEAR and says so in km`() {
        val banner = resolveBanner(somewhere(), index(5), null, false, null, 0L)
        assertEquals(AlertLevel.CLEAR, banner.level)
        assertTrue(banner.detail, banner.detail.contains("none within 5 km"))
    }

    // ---- rule 2: a stale dataset still counts ---------------------------

    @Test
    fun `dataset age is reported, not discarded`() {
        fun detailFor(age: Long?) =
            resolveBanner(somewhere(), index(7), null, false, null, age).detail

        assertTrue(detailFor(0L).contains("updated today"))
        assertTrue(detailFor(1L).contains("1 day old"))
        assertTrue(detailFor(42L).contains("42 days old"))
        // Unknown age: no age clause at all, but still CLEAR with the count.
        assertTrue(detailFor(null).contains("7 cameras on device"))
    }

    @Test
    fun `an old dataset still produces a real verdict`() {
        val banner = resolveBanner(somewhere(), index(3), 10.0, false, null, 365L)
        assertEquals(AlertLevel.RED, banner.level)
        assertTrue(banner.detail, banner.detail.contains("365 days old"))
    }

    // ---- rule 1 for POSITION: a stale fix is not a verdict -------------

    @Test
    fun `a stale fix never produces CLEAR`() {
        // The failure this guards: the phone quietly loses its fix, the held
        // position goes minutes old, and the banner keeps showing a green
        // "Clear" computed from where the user used to be.
        val banner = resolveBanner(
            user = somewhere(), index = index(5), nearestMeters = null,
            downloading = false, error = null, ageDays = 0L,
            fixAgeMs = Tuning.FIX_STALE_AFTER_MS + 1_000L,
        )
        assertEquals(AlertLevel.UNKNOWN, banner.level)
        assertEquals(Tuning.UnknownBanner, banner.color)
        assertTrue(banner.headline, banner.headline.contains("Location is"))
    }

    @Test
    fun `a stale fix suppresses RED too, not just CLEAR`() {
        // A red warning from an old position is also a lie - it points at a
        // camera the user may have driven past long ago.
        val banner = resolveBanner(
            user = somewhere(), index = index(5), nearestMeters = 10.0,
            downloading = false, error = null, ageDays = 0L,
            fixAgeMs = Tuning.FIX_STALE_AFTER_MS + 1_000L,
        )
        assertEquals(AlertLevel.UNKNOWN, banner.level)
    }

    @Test
    fun `a fresh fix still produces a real verdict`() {
        val banner = resolveBanner(
            user = somewhere(), index = index(5), nearestMeters = 10.0,
            downloading = false, error = null, ageDays = 0L,
            fixAgeMs = 2_000L,
        )
        assertEquals(AlertLevel.RED, banner.level)
    }

    @Test
    fun `the staleness boundary is exact and unknown age is not treated as stale`() {
        fun levelAt(age: Long?) = resolveBanner(
            somewhere(), index(5), null, false, null, 0L, age,
        ).level
        assertEquals(AlertLevel.CLEAR, levelAt(Tuning.FIX_STALE_AFTER_MS))
        assertEquals(AlertLevel.UNKNOWN, levelAt(Tuning.FIX_STALE_AFTER_MS + 1L))
        // Null age means "not measured", which must not fabricate staleness.
        assertEquals(AlertLevel.CLEAR, levelAt(null))
    }

    @Test
    fun `severity ordering is what the haptics rely on`() {
        // Haptics compare ordinals to tell escalation from de-escalation.
        assertTrue(AlertLevel.RED.ordinal > AlertLevel.AMBER.ordinal)
        assertTrue(AlertLevel.AMBER.ordinal > AlertLevel.CLEAR.ordinal)
        assertTrue(AlertLevel.CLEAR.ordinal > AlertLevel.UNKNOWN.ordinal)
    }
}
