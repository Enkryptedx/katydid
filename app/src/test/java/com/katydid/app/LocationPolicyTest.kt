package com.katydid.app

import android.location.Location
import android.location.LocationManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The position-acceptance rule.
 *
 * ## What the previous rule got wrong
 *
 * v49 compared wall-clock `time` and, within 30 seconds, kept whichever fix
 * was more accurate. GPS accuracy jitters by metres on a stationary phone, so
 * one tight fix could win and then hold the screen for the full 30 seconds
 * while every newer fix was thrown away for being slightly looser. At 60 mph
 * that is half a mile driven on a frozen position - and the same gate governed
 * the old map's `onLocation`, so it applied on both maps.
 *
 * ## The rule under test
 *
 * - a newer GPS fix is ALWAYS accepted, whatever its accuracy
 * - a coarse fix may replace a GPS fix only once that GPS fix is over
 *   [LocationPolicy.GPS_GRACE_MS] old
 * - an older fix is never accepted
 * - ages are compared on `elapsedRealtimeNanos`, which is monotonic
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LocationPolicyTest {

    private fun fix(
        provider: String,
        elapsedMs: Long,
        accuracy: Float? = null,
        wallClock: Long = 1_700_000_000_000L,
    ): Location = Location(provider).apply {
        latitude = 38.2527
        longitude = -85.7585
        time = wallClock
        elapsedRealtimeNanos = elapsedMs * 1_000_000L
        if (accuracy != null) this.accuracy = accuracy
    }

    private fun gps(elapsedMs: Long, accuracy: Float? = null) =
        fix(LocationManager.GPS_PROVIDER, elapsedMs, accuracy)

    private fun network(elapsedMs: Long, accuracy: Float? = null) =
        fix(LocationManager.NETWORK_PROVIDER, elapsedMs, accuracy)

    // ---- the blocker: a drive must not freeze -------------------------

    @Test
    fun `60 mph drive with jittering accuracy updates on every single fix`() {
        // The exact scenario that froze: accuracy bouncing 4..12 m while the
        // car covers ~27 m per second. Every fix must be accepted; one
        // rejection is a position that lags the road.
        val jitter = listOf(4f, 11f, 6f, 12f, 5f, 9f, 4f, 12f, 7f, 10f, 4f, 8f)
        var current = gps(0L, accuracy = jitter.first())
        var accepted = 0
        for ((i, accuracy) in jitter.withIndex().drop(1)) {
            val next = gps(i * 1_000L, accuracy = accuracy)
            assertTrue(
                "fix $i (accuracy ${accuracy}m) must be accepted - a newer GPS fix always wins",
                LocationPolicy.isBetter(next, current),
            )
            current = next
            accepted++
        }
        assertTrue(accepted == jitter.size - 1)
    }

    @Test
    fun `a newer but much less accurate GPS fix is still accepted`() {
        val tight = gps(0L, accuracy = 3f)
        val loose = gps(1_000L, accuracy = 48f)
        assertTrue(LocationPolicy.isBetter(loose, tight))
    }

    @Test
    fun `a coarse network fix does not override a fresh GPS fix`() {
        val freshGps = gps(10_000L, accuracy = 8f)
        // Arrives 3 s later: well inside the grace window.
        val coarse = network(13_000L, accuracy = 1200f)
        assertFalse(
            "a cell-tower fix must not stomp a GPS fix this fresh",
            LocationPolicy.isBetter(coarse, freshGps),
        )
    }

    @Test
    fun `a coarse fix may replace a GPS fix once it has gone stale`() {
        val staleGps = gps(0L, accuracy = 8f)
        val coarse = network(LocationPolicy.GPS_GRACE_MS + 500L, accuracy = 900f)
        assertTrue(
            "after the grace window a coarse position beats no update at all",
            LocationPolicy.isBetter(coarse, staleGps),
        )
    }

    @Test
    fun `the grace boundary is exact`() {
        val staleGps = gps(0L, accuracy = 8f)
        assertFalse(LocationPolicy.isBetter(network(LocationPolicy.GPS_GRACE_MS - 1L), staleGps))
        assertTrue(LocationPolicy.isBetter(network(LocationPolicy.GPS_GRACE_MS), staleGps))
    }

    // ---- ordering ------------------------------------------------------

    @Test
    fun `an older fix is never accepted, whatever the provider`() {
        val current = gps(20_000L, accuracy = 20f)
        assertFalse(LocationPolicy.isBetter(gps(19_000L, accuracy = 1f), current))
        assertFalse(LocationPolicy.isBetter(network(5_000L, accuracy = 1f), current))
    }

    @Test
    fun `the same instant is not an update`() {
        val current = gps(5_000L, accuracy = 10f)
        assertFalse(LocationPolicy.isBetter(gps(5_000L, accuracy = 1f), current))
    }

    @Test
    fun `network replacing network just takes the newer`() {
        assertTrue(LocationPolicy.isBetter(network(2_000L, 500f), network(1_000L, 50f)))
        assertFalse(LocationPolicy.isBetter(network(1_000L, 50f), network(2_000L, 500f)))
    }

    @Test
    fun `the first fix is accepted and null never replaces anything`() {
        assertTrue(LocationPolicy.isBetter(gps(0L), null))
        assertFalse(LocationPolicy.isBetter(null, gps(0L)))
        assertFalse(LocationPolicy.isBetter(null, null))
    }

    // ---- monotonic clock ----------------------------------------------

    @Test
    fun `a backwards wall-clock jump does not freeze the position`() {
        // NTP correction, or the user changing the clock. Under the old
        // wall-clock rule the newest fix looked older than the held one and
        // was rejected indefinitely.
        val current = gps(10_000L, accuracy = 8f).apply { time = 1_700_000_900_000L }
        val newer = gps(11_000L, accuracy = 8f).apply { time = 1_700_000_000_000L }
        assertTrue(
            "elapsedRealtimeNanos is monotonic, so this must still be accepted",
            LocationPolicy.isBetter(newer, current),
        )
    }

    @Test
    fun `age is measured on the monotonic clock`() {
        val f = gps(10_000L)
        val now = 70_000L * 1_000_000L
        assertTrue(LocationPolicy.ageMs(f, now) == 60_000L)
        assertTrue(LocationPolicy.ageMs(null, now) == null)
    }

    // ---- a phone sitting still must not go stale ----------------------

    @Test
    fun `a stationary phone keeps refreshing the held fix`() {
        // The failure this guards: with a distance filter the platform is
        // entitled to send NOTHING while the phone is not moving, so the held
        // fix ages past FIX_STALE_AFTER_MS and the banner greys out claiming
        // the location is stale - on a position that is perfectly accurate
        // and simply parked.
        //
        // With the filter at 0 the fixes keep arriving at the same spot, and
        // the policy must accept them even though nothing moved: identical
        // coordinates, identical accuracy, only the clock advancing.
        var current = gps(0L, accuracy = 6f)
        for (second in 1..90) {
            val still = gps(second * 1_000L, accuracy = 6f)
            assertTrue(
                "a repeat fix at the same position must still refresh the age (t=${second}s)",
                LocationPolicy.isBetter(still, current),
            )
            current = still
        }
        // After 90 s of standing still the held fix is 0 s old, not 90.
        val now = 90_000L * 1_000_000L
        assertEquals(0L, LocationPolicy.ageMs(current, now))
    }

    @Test
    fun `the distance filter is zero, or a parked phone stops being updated`() {
        assertEquals(
            "LOCATION_MIN_DISTANCE_M must be 0: any positive value lets the " +
                "platform withhold fixes from a stationary phone",
            0.0f,
            Tuning.LOCATION_MIN_DISTANCE_M,
        )
        // The rate is still capped by the interval, so 0 metres does not mean
        // an unbounded stream.
        assertTrue(Tuning.LOCATION_MIN_INTERVAL_MS > 0L)
    }

    @Test
    fun `the rule is decidable with no map in existence`() {
        // If this ever needs a MapView, Style or renderer to compile, location
        // has been pulled back inside a map.
        assertTrue(LocationPolicy.isBetter(gps(1_000L), gps(0L)))
    }
}
