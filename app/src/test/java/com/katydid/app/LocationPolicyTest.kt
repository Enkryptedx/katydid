package com.katydid.app

import android.location.Location
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Regression test for the frozen position.
 *
 * ## The bug
 *
 * The only thing feeding `userLocation` was `OsmMap`'s LocationDotOverlay.
 * Turning on the new map took the old map out of composition, so fixes stopped
 * arriving and `userLocation` silently held whatever it last had. The alert
 * banner then kept publishing a verdict computed from a stale position, and
 * Following and Locate inherited the same frozen point.
 *
 * Nothing in the UI said anything was wrong, which is the dangerous part: a
 * stale position shown as current breaks "never falsely reassure" through
 * plumbing rather than through logic. A banner reading "Clear" because the
 * phone is still judging a spot from ten minutes ago is exactly the failure
 * this app exists to avoid.
 *
 * ## What these tests assert
 *
 * That the acceptance rule is ordinary, testable logic that lives outside both
 * maps - so whichever map is on screen, or neither, the rule is the same.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LocationPolicyTest {

    private fun fix(
        time: Long,
        accuracy: Float? = null,
        provider: String = "test",
    ): Location = Location(provider).apply {
        latitude = 38.2527
        longitude = -85.7585
        this.time = time
        if (accuracy != null) this.accuracy = accuracy
    }

    @Test
    fun `the first fix is always accepted`() {
        assertTrue(LocationPolicy.isBetter(fix(1_000L), null))
    }

    @Test
    fun `null is never accepted over a real fix`() {
        // Losing the provider must not blank a position we already hold.
        assertFalse(LocationPolicy.isBetter(null, fix(1_000L)))
        assertFalse(LocationPolicy.isBetter(null, null))
    }

    @Test
    fun `a clearly newer fix wins even when less accurate`() {
        // This is the core of the bug: the user has moved, so position beats
        // precision. A stale-but-tight fix must not hold the screen.
        val old = fix(0L, accuracy = 5f)
        val new = fix(LocationPolicy.STALE_AFTER_MS + 1_000L, accuracy = 80f)
        assertTrue(LocationPolicy.isBetter(new, old))
    }

    @Test
    fun `a clearly older fix never replaces a current one`() {
        val current = fix(LocationPolicy.STALE_AFTER_MS + 1_000L, accuracy = 50f)
        val ancient = fix(0L, accuracy = 1f)
        assertFalse(LocationPolicy.isBetter(ancient, current))
    }

    @Test
    fun `among comparable ages the more accurate wins`() {
        val a = fix(10_000L, accuracy = 50f)
        val b = fix(11_000L, accuracy = 8f)
        assertTrue(LocationPolicy.isBetter(b, a))
        assertFalse(LocationPolicy.isBetter(a, b))
    }

    @Test
    fun `unknown accuracy does not win by being zero`() {
        // Android reports 0f for "no accuracy". Treating that as the tightest
        // possible fix would let a junk reading evict a good one.
        val good = fix(10_000L, accuracy = 10f)
        val unknown = fix(10_500L)       // hasAccuracy() == false
        assertFalse(
            "a fix with no accuracy must not beat a measured one",
            LocationPolicy.isBetter(unknown, good),
        )
    }

    @Test
    fun `equal age and accuracy prefers the newer`() {
        val a = fix(10_000L, accuracy = 10f)
        val b = fix(10_500L, accuracy = 10f)
        assertTrue(LocationPolicy.isBetter(b, a))
        assertFalse(LocationPolicy.isBetter(a, b))
    }

    @Test
    fun `the rule is independent of any map`() {
        // The whole point: this is reachable and decidable with no MapView,
        // no Style and no renderer in existence. If this test ever needs a
        // map to compile, location has been pulled back inside one.
        val older = fix(0L, accuracy = 30f)
        val newer = fix(60_000L, accuracy = 30f)
        assertTrue(LocationPolicy.isBetter(newer, older))
    }
}
