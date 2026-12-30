package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** Item 4: several clues together, with the clock passed in. */
class PoliceVehicleCluesTest {

    private val t0 = 1_000_000L

    private fun clue(
        key: String,
        maker: String?,
        category: SignatureCategory,
        at: Long = t0,
        weak: Boolean = true,
        label: String = category.label + " (" + maker + ")",
    ) = PoliceVehicleClues.Clue(key, maker, category, label, at, weak)

    private fun router(key: String = "r1", maker: String = "Sierra Wireless", at: Long = t0) =
        clue(key, maker, SignatureCategory.VEHICLE_ROUTER, at)

    private fun radio(key: String = "p1", maker: String = "Tait", at: Long = t0) =
        clue(key, maker, SignatureCategory.PUBLIC_SAFETY, at)

    private fun bodyCam(key: String = "c1", maker: String = "Axon Enterprise", at: Long = t0) =
        clue(key, maker, SignatureCategory.BODY_CAMERA, at, weak = false)

    private fun elsag(key: String = "e1", at: Long = t0) =
        clue(key, "Selex ES Inc.", SignatureCategory.PLATE_READER, at)

    private fun radar(key: String = "d1", maker: String = "Applied Concepts, Inc.", at: Long = t0) =
        clue(key, maker, SignatureCategory.SPEED_RADAR, at)

    private fun verdict(vararg clues: PoliceVehicleClues.Clue, now: Long = t0, buzzed: Boolean = false) =
        PoliceVehicleClues.evaluate(clues.toList(), now, buzzed)

    // ---- B: what counts, and the ordinary things that must not ----

    @Test fun `a router and a radio is a vehicle`() = assertTrue(verdict(router(), radio()).show)

    @Test fun `a router or a radio with a body camera is a vehicle`() {
        assertTrue(verdict(router(), bodyCam()).show)
        assertTrue(verdict(radio(), bodyCam()).show)
    }

    @Test fun `a router or a radio with a holster sensor is a vehicle`() {
        assertTrue(verdict(router(), clue("h", "Yardarm Technologies", SignatureCategory.HOLSTER_SENSOR, weak = false)).show)
    }

    @Test fun `a router or a radio with an ELSAG reader is a vehicle`() {
        assertTrue(verdict(router(), elsag()).show)
        assertTrue(verdict(radio(), elsag()).show)
    }

    @Test fun `a radio with speed radar is a vehicle`() = assertTrue(verdict(radio(), radar()).show)

    @Test fun `a bus is not a police car`() {
        // Router plus bus video.
        assertFalse(verdict(router(), clue("v", "Safety Vision, LLC", SignatureCategory.FLEET_VIDEO)).show)
    }

    @Test fun `a camera trailer is not a police car`() {
        // The trailer has a router inside it.
        assertFalse(verdict(router(), clue("t", "LVT", SignatureCategory.SURVEILLANCE_TRAILER)).show)
    }

    @Test fun `a bank is not a police car`() {
        assertFalse(verdict(router(), clue("f", "Cross Match Technologies Inc", SignatureCategory.FINGERPRINT_SCANNER)).show)
    }

    @Test fun `a toll booth is not a police car`() {
        // Any plate reader except ELSAG.
        assertFalse(verdict(router(), clue("n", "Neology", SignatureCategory.PLATE_READER)).show)
        assertFalse(verdict(router(), clue("g", "Genetec Inc.", SignatureCategory.PLATE_READER)).show)
        assertFalse(verdict(router(), clue("fl", "Flock Safety", SignatureCategory.PLATE_READER)).show)
    }

    @Test fun `a speed sign is not a police car`() {
        // Radar beside a router alone is a sign with a modem in it.
        assertFalse(verdict(router(), radar()).show)
        assertFalse(verdict(radar()).show)
    }

    @Test fun `a gunshot sensor never corroborates`() {
        assertFalse(verdict(router(), clue("s", "ShotSpotter, Inc.", SignatureCategory.GUNSHOT_SENSOR)).show)
    }

    @Test fun `a camera, a tracker or a drone is never a clue`() {
        for (never in listOf(
            SignatureCategory.HOME_CAMERA, SignatureCategory.TRACKER,
            SignatureCategory.DRONE_MAKER, SignatureCategory.DRONE_REMOTE_ID,
            SignatureCategory.FLEET_VIDEO, SignatureCategory.GUNSHOT_SENSOR,
            SignatureCategory.SURVEILLANCE_TRAILER, SignatureCategory.FINGERPRINT_SCANNER,
        )) {
            assertTrue(never.name, never in PoliceVehicleClues.NEVER_A_CLUE)
            assertFalse(never.name, verdict(router(), clue("x", "Somebody", never)).show)
        }
    }

    // ---- C: makers ----

    @Test fun `two boxes from one maker are not corroboration`() {
        assertFalse(verdict(router("a", "Sierra Wireless"), router("b", "Sierra Wireless")).show)
    }

    @Test fun `Peplink and Pepwave are one maker`() {
        assertTrue(PoliceVehicleClues.sameMaker("Peplink International Ltd.", "Pepwave Limited"))
        assertFalse(PoliceVehicleClues.sameMaker("Peplink", "Sierra Wireless"))
        assertFalse(PoliceVehicleClues.sameMaker(null, null))
    }

    @Test fun `two labels with no maker in them do not corroborate each other`() {
        // Motorola Solutions and Harris WiFi gear share a label. The maker is
        // carried on the match, so they are two makers and one is not two.
        val motorola = clue("m", "Motorola Solutions Inc.", SignatureCategory.PUBLIC_SAFETY, label = "Public-safety vendor gear")
        val harris = clue("h", "Harris Corporation", SignatureCategory.PUBLIC_SAFETY, label = "Public-safety vendor gear")
        // Both radios: no router, so still not a vehicle.
        assertFalse(verdict(motorola, harris).show)
        // With a router, either one is enough - and they are not duplicates.
        assertTrue(verdict(router(), motorola).show)
    }

    // ---- A: one buzz per episode, not per pair ----

    @Test fun `a new episode buzzes once and then goes quiet`() {
        val first = PoliceVehicleClues.evaluate(listOf(router(), radio()), t0, false)
        assertTrue(first.buzz)
        val again = PoliceVehicleClues.evaluate(listOf(router(), radio()), t0 + 2_000, false, first.memory)
        assertTrue(again.show)
        assertFalse(again.buzz)
    }

    @Test fun `a device joining updates the list silently`() {
        val first = PoliceVehicleClues.evaluate(listOf(router(), radio()), t0, false)
        val joined = PoliceVehicleClues.evaluate(
            listOf(router(), radio(), bodyCam(at = t0 + 4_000)), t0 + 4_000, false, first.memory,
        )
        assertTrue(joined.show)
        assertFalse("a new device must not buzz again", joined.buzz)
        assertTrue(joined.clues.size >= 3)
    }

    @Test fun `memory survives a dropout`() {
        val first = PoliceVehicleClues.evaluate(listOf(router(), radio()), t0, false)
        assertTrue(first.buzz)
        // Everything vanishes for a few seconds.
        val gap = PoliceVehicleClues.evaluate(emptyList(), t0 + 6_000, false, first.memory)
        assertFalse(gap.show)
        // and comes back.
        val back = PoliceVehicleClues.evaluate(
            listOf(router(at = t0 + 10_000), radio(at = t0 + 10_000)), t0 + 10_000, false, gap.memory,
        )
        assertTrue(back.show)
        assertFalse("a patchy signal must not buzz again", back.buzz)
    }

    @Test fun `a genuinely new episode may buzz`() {
        val first = PoliceVehicleClues.evaluate(listOf(router(), radio()), t0, false)
        var memory = first.memory
        // Nothing at all for longer than an episode lasts.
        val quiet = t0 + PoliceVehicleClues.EPISODE_ENDS_AFTER_MS + 1_000
        memory = PoliceVehicleClues.evaluate(emptyList(), quiet, false, memory).memory
        // A strong pair, so the weak gate does not apply.
        val later = PoliceVehicleClues.evaluate(
            listOf(router(at = quiet), bodyCam(at = quiet)), quiet, false, memory,
        )
        assertTrue(later.show)
        assertTrue("a new episode after real silence may buzz", later.buzz)
    }

    @Test fun `weak-only buzzes are half an hour apart`() {
        var memory = PoliceVehicleClues.evaluate(listOf(router(), radio()), t0, false).memory
        val quiet = t0 + PoliceVehicleClues.EPISODE_ENDS_AFTER_MS + 1_000
        memory = PoliceVehicleClues.evaluate(emptyList(), quiet, false, memory).memory
        // New episode, but weak-only and inside the half hour.
        val soon = PoliceVehicleClues.evaluate(listOf(router(at = quiet), radio(at = quiet)), quiet, false, memory)
        assertTrue(soon.show)
        assertFalse("weak-only, too soon", soon.buzz)
        // After the gap it may buzz again.
        val afterGap = t0 + PoliceVehicleClues.WEAK_BUZZ_GAP_MS + 1_000
        val ok = PoliceVehicleClues.evaluate(
            listOf(router(at = afterGap), radio(at = afterGap)), afterGap, false, soon.memory,
        )
        assertTrue(ok.buzz)
    }

    @Test fun `nothing buzzes if a body camera already did`() {
        val v = verdict(router(), radio(), buzzed = true)
        assertTrue(v.show)
        assertFalse(v.buzz)
    }

    @Test fun `clues are listed strongest first`() {
        val v = PoliceVehicleClues.evaluate(
            listOf(router(at = t0), radio(at = t0 + 1_000), bodyCam(at = t0 + 2_000)), t0 + 2_000, false,
        )
        assertTrue(v.show)
        assertTrue("a body camera leads, not whatever was heard first", v.clues.first().contains("Body camera"))
    }

    @Test fun `the words are exact`() {
        val v = verdict(router(), radio())
        assertEquals("Possible police vehicle nearby", v.headline)
        assertEquals("Could also be an ambulance, a fire truck or a business using the same gear.", v.alsoCouldBe)
        assertTrue(v.clues.isNotEmpty())
        assertFalse(v.headline.contains("clear", true))
        assertFalse(v.alsoCouldBe.contains("clear", true))
    }

    // ---- A: the real runs ----

    /**
     * Twenty minutes of scans every two seconds, with devices parked nearby
     * the whole time. Whatever the shuffle and whatever drops out, this must
     * buzz exactly once.
     */
    private fun parkedRun(deviceCount: Int, seed: Int, dropouts: Boolean): Int {
        val random = Random(seed)
        val devices = buildList {
            repeat(deviceCount / 2) { i ->
                add(router("r$i", "Router maker $i"))
                add(radio("p$i", "Radio maker $i"))
            }
        }
        var memory = PoliceVehicleClues.Memory()
        var buzzes = 0
        var now = t0
        repeat(600) {
            val present = devices
                .filter { !dropouts || random.nextInt(10) > 0 }
                .map { it.copy(seenAtMs = now) }
                .shuffled(random)
            val v = PoliceVehicleClues.evaluate(present, now, false, memory)
            if (v.buzz) buzzes++
            memory = v.memory
            now += 2_000
        }
        return buzzes
    }

    @Test fun `two parked devices buzz exactly once in twenty minutes`() {
        for (seed in 1..5) assertEquals("seed $seed", 1, parkedRun(2, seed, dropouts = false))
    }

    @Test fun `four parked devices buzz exactly once in twenty minutes`() {
        for (seed in 1..5) assertEquals("seed $seed", 1, parkedRun(4, seed, dropouts = false))
    }

    @Test fun `eight parked devices buzz exactly once in twenty minutes`() {
        for (seed in 1..5) assertEquals("seed $seed", 1, parkedRun(8, seed, dropouts = false))
    }

    @Test fun `parked devices with a patchy signal still buzz exactly once`() {
        for (count in listOf(2, 4, 8)) {
            for (seed in 1..5) {
                assertEquals("$count devices, seed $seed", 1, parkedRun(count, seed, dropouts = true))
            }
        }
    }
}
