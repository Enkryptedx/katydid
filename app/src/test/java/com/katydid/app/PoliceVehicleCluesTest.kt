package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Item 4: two weak clues together, with the clock passed in. */
class PoliceVehicleCluesTest {

    private val t0 = 1_000_000L

    private fun clue(
        key: String,
        maker: String,
        category: SignatureCategory,
        at: Long = t0,
        weak: Boolean = true,
        label: String = "$maker thing",
    ) = PoliceVehicleClues.Clue(key, maker, category, label, at, weak)

    private fun router(key: String = "router", maker: String = "Sierra Wireless", at: Long = t0) =
        clue(key, maker, SignatureCategory.VEHICLE_ROUTER, at, label = "Possible vehicle router ($maker)")

    private fun radio(key: String = "radio", maker: String = "Tait", at: Long = t0) =
        clue(key, maker, SignatureCategory.PUBLIC_SAFETY, at, label = "Public-safety vendor gear ($maker)")

    @Test
    fun `a router and a radio from two makers, within the minute, is one banner`() {
        val v = PoliceVehicleClues.evaluate(listOf(router(), radio(at = t0 + 30_000)), t0 + 30_000, false)
        assertTrue(v.show)
        assertEquals("Possible police vehicle nearby", v.headline)
        assertEquals(2, v.clues.size)
        assertTrue(v.clues.any { it.contains("vehicle router") })
        assertTrue(v.clues.any { it.contains("Public-safety") })
        assertTrue(v.buzz)
    }

    @Test
    fun `further apart than a minute is two separate things`() {
        val late = t0 + 61_000
        val v = PoliceVehicleClues.evaluate(listOf(router(), radio(at = late)), late, false)
        assertFalse(v.show)
    }

    @Test
    fun `one clue on its own is not a vehicle`() {
        assertFalse(PoliceVehicleClues.evaluate(listOf(router()), t0, false).show)
        assertFalse(PoliceVehicleClues.evaluate(listOf(radio()), t0, false).show)
    }

    @Test
    fun `the same device heard twice is one clue`() {
        val v = PoliceVehicleClues.evaluate(
            listOf(router(key = "same"), router(key = "same", at = t0 + 5_000)), t0 + 5_000, false,
        )
        assertFalse(v.show)
    }

    @Test
    fun `two boxes from the same maker are not corroboration`() {
        val v = PoliceVehicleClues.evaluate(
            listOf(
                router(key = "a", maker = "Sierra Wireless"),
                router(key = "b", maker = "Sierra Wireless", at = t0 + 2_000),
            ),
            t0 + 2_000, false,
        )
        assertFalse(v.show)
    }

    @Test
    fun `Peplink and Pepwave are one maker`() {
        assertTrue(PoliceVehicleClues.sameMaker("Peplink International Ltd.", "Pepwave Limited"))
        assertTrue(PoliceVehicleClues.sameMaker("Pepwave Limited / PePWave Ltd", "Peplink"))
        assertFalse(PoliceVehicleClues.sameMaker("Peplink", "Sierra Wireless"))
        val v = PoliceVehicleClues.evaluate(
            listOf(
                router(key = "a", maker = "Peplink International Ltd."),
                clue("b", "Pepwave Limited", SignatureCategory.PUBLIC_SAFETY, t0 + 1_000),
            ),
            t0 + 1_000, false,
        )
        assertFalse("Peplink beside Pepwave is one maker", v.show)
    }

    @Test
    fun `it buzzes once, not on every look`() {
        val first = PoliceVehicleClues.evaluate(listOf(router(), radio()), t0, false)
        assertTrue(first.buzz)
        val again = PoliceVehicleClues.evaluate(listOf(router(), radio()), t0 + 10_000, false, first.memory)
        assertTrue(again.show)
        assertFalse("must not buzz twice for the same pair", again.buzz)
    }

    @Test
    fun `a different pair is a new episode and may buzz`() {
        val first = PoliceVehicleClues.evaluate(listOf(router(), radio()), t0, false)
        assertTrue(first.buzz)
        val other = PoliceVehicleClues.evaluate(
            listOf(router(key = "router2", maker = "Cradlepoint"), radio(key = "radio2", maker = "BK Technologies")),
            t0 + 20_000, false, first.memory,
        )
        assertTrue(other.show)
        assertTrue(other.buzz)
    }

    @Test
    fun `nothing buzzes if a body camera already did`() {
        val v = PoliceVehicleClues.evaluate(listOf(router(), radio()), t0, bodyCameraBuzzed = true)
        assertTrue("the banner still updates", v.show)
        assertFalse(v.buzz)
    }

    @Test
    fun `two weak clues that stay put stay quiet`() {
        val first = PoliceVehicleClues.evaluate(listOf(router(), radio()), t0, false)
        assertTrue(first.buzz)
        // Same pair, still there five minutes later: banner stays, buzzing stops.
        val later = t0 + PoliceVehicleClues.STATIONARY_AFTER_MS
        val parked = PoliceVehicleClues.evaluate(
            listOf(router(at = later), radio(at = later)), later, false,
            first.memory.copy(buzzedAtMs = null),
        )
        assertTrue(parked.show)
        assertFalse("parked outside a station is the station", parked.buzz)
    }

    @Test
    fun `a strong clue that stays put may still buzz`() {
        val first = PoliceVehicleClues.evaluate(
            listOf(router(), clue("cam", "Axon", SignatureCategory.BODY_CAMERA, weak = false)), t0, false,
        )
        val later = t0 + PoliceVehicleClues.STATIONARY_AFTER_MS
        val still = PoliceVehicleClues.evaluate(
            listOf(router(at = later), clue("cam", "Axon", SignatureCategory.BODY_CAMERA, later, weak = false)),
            later, false, first.memory.copy(buzzedAtMs = null),
        )
        assertTrue(still.show)
        assertTrue("the stationary rule is for two WEAK clues", still.buzz)
    }

    @Test
    fun `a camera, a tracker or a drone is never a clue`() {
        for (never in listOf(
            SignatureCategory.HOME_CAMERA,
            SignatureCategory.TRACKER,
            SignatureCategory.DRONE_MAKER,
            SignatureCategory.DRONE_REMOTE_ID,
        )) {
            assertTrue(never.name, never in PoliceVehicleClues.NEVER_A_CLUE)
            val v = PoliceVehicleClues.evaluate(
                listOf(router(), clue("x", "Somebody", never, t0 + 1_000)), t0 + 1_000, false,
            )
            assertFalse("${never.name} must not corroborate", v.show)
        }
    }

    @Test
    fun `a mapped camera cannot enter at all`() {
        // Map cameras are not a signature family, so there is no Clue to build
        // from one. The allowlist is what guarantees it.
        val families = PoliceVehicleClues::class.java.getDeclaredField("CLUE_FAMILIES")
        families.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val allowed = families.get(PoliceVehicleClues) as Set<SignatureCategory>
        assertTrue(allowed.none { it in PoliceVehicleClues.NEVER_A_CLUE })
        assertTrue(SignatureCategory.VEHICLE_ROUTER in allowed)
        assertTrue(SignatureCategory.PUBLIC_SAFETY in allowed)
    }

    @Test
    fun `two clues that are neither a router nor a radio do not make a vehicle`() {
        val v = PoliceVehicleClues.evaluate(
            listOf(
                clue("a", "ShotSpotter, Inc.", SignatureCategory.GUNSHOT_SENSOR),
                clue("b", "LVT", SignatureCategory.SURVEILLANCE_TRAILER, t0 + 1_000),
            ),
            t0 + 1_000, false,
        )
        assertFalse("neither says vehicle", v.show)
    }

    @Test
    fun `stale clues are forgotten`() {
        val now = t0 + 120_000
        val v = PoliceVehicleClues.evaluate(listOf(router(), radio()), now, false)
        assertFalse(v.show)
    }
}
