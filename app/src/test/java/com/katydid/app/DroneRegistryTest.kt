package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Drones leave the list.
 *
 * Entries used to be pruned only inside the sighting callback, so once the
 * last drone (or the test drone) stopped talking nothing ever ran the prune
 * again and it stayed on the card for ever. The registry's prune now runs on
 * a timer from rememberDroneWatch, and the whole list is cleared when the app
 * leaves the foreground. These tests pin the registry's half of that.
 */
class DroneRegistryTest {

    private fun drone(key: String, serial: String, now: Long) = DetectedDevice(
        key = key,
        kind = RadioKind.BLUETOOTH,
        shortId = key.takeLast(5),
        name = null,
        rssi = -60,
        channel = null,
        match = Signatures.droneRemoteId(RadioKind.BLUETOOTH),
        lastSeenElapsed = now,
        remoteId = DroneRemoteId.parseServiceData(
            RemoteIdFrames.bluetoothServiceData(RemoteIdFrames.basicId(1, 2, serial)),
        ),
    )

    @Test
    fun `a drone not heard for the forget window is pruned by the timer alone`() {
        val registry = DroneRegistry(forgetMs = 60_000L)
        assertEquals(1, registry.offer(drone("bt:a", "ONLY-DRONE", now = 0L), now = 0L).size)
        // No further message ever arrives. The timer prunes.
        // Same boundary as RadioDeviceStore: kept at exactly the window,
        // dropped once it is older than it.
        assertEquals(1, registry.prune(60_000L).size)
        assertEquals(0, registry.prune(60_001L).size)
        assertEquals(0, registry.size)
    }

    @Test
    fun `the test drone ages out like any other`() {
        val registry = DroneRegistry(forgetMs = 60_000L)
        val probe = testDroneDevice(40.0, -75.0, now = 1_000L)
        assertEquals(1, registry.replaceTest(probe, now = 1_000L).size)
        assertTrue(registry.prune(30_000L).single().isTest)
        assertEquals(0, registry.prune(61_001L).size)
    }

    @Test
    fun `a talking drone keeps itself alive while a silent one leaves`() {
        val registry = DroneRegistry(forgetMs = 60_000L)
        registry.offer(drone("bt:a", "STAYS", 0L), 0L)
        registry.offer(drone("bt:b", "GOES", 0L), 0L)
        for (t in 10_000L..120_000L step 10_000L) {
            registry.offer(drone("bt:a", "STAYS", t), t)
        }
        val rows = registry.prune(120_000L)
        assertEquals(listOf("STAYS"), rows.map { it.uasId })
    }

    @Test
    fun `clear empties the list at once`() {
        val registry = DroneRegistry()
        registry.offer(drone("bt:a", "A", 0L), 0L)
        registry.offer(drone("bt:b", "B", 0L), 0L)
        registry.replaceTest(testDroneDevice(null, null, 0L), 0L)
        assertEquals(3, registry.size)
        registry.clear()
        assertEquals(0, registry.size)
        assertEquals(0, registry.prune(0L).size)
        // And a drone heard after coming back is a fresh sighting, not a
        // continuation.
        assertEquals(1, registry.offer(drone("bt:a", "A", 5L), 5L).size)
    }

    @Test
    fun `a new test replaces the last and only the last`() {
        val registry = DroneRegistry()
        registry.offer(drone("bt:real", "REAL-1", 0L), 0L)
        registry.replaceTest(testDroneDevice(40.0, -75.0, 1L), 1L)
        registry.replaceTest(testDroneDevice(40.0, -75.0, 2L), 2L)
        val rows = registry.prune(2L)
        assertEquals(2, rows.size)
        assertEquals(1, rows.count { it.isTest })
        assertEquals(1, rows.count { it.uasId == "REAL-1" })
    }

    @Test
    fun `the registry forgets on the same window as the device lists`() {
        assertEquals(Tuning.RADIO_FORGET_MS, 60_000L)
    }
}
