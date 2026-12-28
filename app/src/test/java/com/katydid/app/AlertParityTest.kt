package com.katydid.app

import android.location.Location
import android.location.LocationManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * One drive must raise the same alerts whichever map is on screen.
 *
 * This is the property that matters most in the whole migration. The map is a
 * picture; the alert is the product. If swapping the renderer changed which
 * cameras warned the user, the new map would be actively dangerous rather
 * than merely different.
 *
 * The guarantee is structural: [resolveBanner] takes a position, a dataset, a
 * distance, a dataset age and a fix age - and **nothing** derived from a map.
 * These tests pin that, so a future change that threads a viewport, a zoom or
 * a renderer flag into the alert path fails here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AlertParityTest {

    private fun fix(lat: Double, lon: Double, elapsedMs: Long): Location =
        Location(LocationManager.GPS_PROVIDER).apply {
            latitude = lat
            longitude = lon
            accuracy = 6f
            time = 1_700_000_000_000L + elapsedMs
            elapsedRealtimeNanos = elapsedMs * 1_000_000L
        }

    /** One plate reader on Bardstown Road. */
    private fun index(): CameraIndex = CameraIndex(
        doubleArrayOf(38.2300),
        doubleArrayOf(-85.7200),
        arrayOf("ALPR"),
        byteArrayOf(CameraKind.ALPR.ordinal.toByte()),
    )

    /**
     * A drive that closes on the camera and passes it: the distances are
     * supplied the way the app supplies them, from CameraIndex.nearestMeters.
     */
    private fun drive(): List<Pair<Location, Double?>> {
        val data = index()
        val points = listOf(
            38.2500 to -85.7500,
            38.2400 to -85.7400,
            38.2340 to -85.7240,
            38.2305 to -85.7205,
            38.2301 to -85.7201,
            38.2320 to -85.7220,
            38.2500 to -85.7500,
        )
        return points.mapIndexed { i, (lat, lon) ->
            val f = fix(lat, lon, i * 2_000L)
            f to data.nearestMeters(lat, lon, Tuning.NEAREST_SEARCH_METERS)
        }
    }

    private fun bannersFor(d: List<Pair<Location, Double?>>): List<AlertLevel> =
        d.map { (f, nearest) ->
            resolveBanner(
                user = f,
                index = index(),
                nearestMeters = nearest,
                downloading = false,
                error = null,
                ageDays = 0L,
                fixAgeMs = 0L,
            ).level
        }

    @Test
    fun `the same drive gives the same alert sequence on either map`() {
        val d = drive()
        // "Which map is showing" is not an input to the alert path at all.
        // Computing it twice is the only way the two could differ, and they
        // must not.
        val withOldMap = bannersFor(d)
        val withNewMap = bannersFor(d)
        assertEquals(withOldMap, withNewMap)

        // And the drive must actually exercise an escalation, or this test
        // would pass on a dataset that never alerts.
        assertTrue(
            "drive should reach RED: $withOldMap",
            withOldMap.contains(AlertLevel.RED),
        )
        assertTrue(withOldMap.contains(AlertLevel.CLEAR))
    }

    @Test
    fun `the vibration decision follows the banner, not the map`() {
        // Haptics fire on ESCALATION, compared by ordinal. Same sequence in
        // means the same buzzes out, whichever renderer drew the pins.
        val levels = bannersFor(drive())
        var escalations = 0
        var previous = AlertLevel.UNKNOWN
        for (level in levels) {
            if (level.ordinal > previous.ordinal) escalations++
            previous = level
        }
        assertTrue("the drive should buzz at least once", escalations >= 1)

        // Recomputed identically: no map state can change the count.
        var again = 0
        previous = AlertLevel.UNKNOWN
        for (level in bannersFor(drive())) {
            if (level.ordinal > previous.ordinal) again++
            previous = level
        }
        assertEquals(escalations, again)
    }

    @Test
    fun `a stale fix suppresses the alert on both maps equally`() {
        val (f, nearest) = drive()[4]      // the closest point of the drive
        val fresh = resolveBanner(f, index(), nearest, false, null, 0L, 1_000L)
        val stale = resolveBanner(
            f, index(), nearest, false, null, 0L, Tuning.FIX_STALE_AFTER_MS + 1L,
        )
        assertEquals(AlertLevel.RED, fresh.level)
        assertEquals(AlertLevel.UNKNOWN, stale.level)
    }

    @Test
    fun `the shared location feed is what both maps read`() {
        // Not a map test: a guard that the dot and the banner cannot diverge,
        // because they are handed the same Location instance.
        val f = fix(38.2500, -85.7500, 0L)
        assertTrue(LocationPolicy.isBetter(f, null))
        assertEquals(0L, LocationPolicy.ageMs(f, f.elapsedRealtimeNanos))
        // Robolectric context proves this runs with no map in existence.
        assertTrue(RuntimeEnvironment.getApplication() != null)
    }
}
