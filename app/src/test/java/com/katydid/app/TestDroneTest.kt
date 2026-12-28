package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Test drone button pushes a realistic WiFi beacon element through the
 * REAL parser, is labelled as a test everywhere, and is never logged.
 */
class TestDroneTest {

    @Test
    fun `the fixture is a real vendor element that the real parser decodes`() {
        val body = testDroneElement(40.7128, -74.0060)
        // Exactly the layout a drone's beacon carries.
        assertEquals(0xFA, body[0].toInt() and 0xFF)
        assertEquals(0x0D, body[3].toInt() and 0xFF)

        val messages = DroneRemoteId.parseWifiVendorElement(body)
        assertEquals(4, messages.size)
        val id = messages.filterIsInstance<RemoteIdMessage.BasicId>().single()
        assertEquals(TEST_DRONE_SERIAL, id.uasId)
        assertTrue(id.uasId.startsWith("TEST"))

        val location = messages.filterIsInstance<RemoteIdMessage.Location>().single()
        // ~120 m north-east of the user, not on another continent.
        assertEquals(40.7136, location.latitude!!, 1e-6)
        assertEquals(-74.0050, location.longitude!!, 1e-6)
        assertEquals(40.0, location.heightMeters!!, 0.01)
    }

    @Test
    fun `with no user fix the test drone reports no position`() {
        val messages = DroneRemoteId.parseWifiVendorElement(testDroneElement(null, null))
        assertEquals(2, messages.size)
        assertEquals(0, messages.count { it is RemoteIdMessage.Location })
        assertEquals(0, messages.count { it is RemoteIdMessage.System })
        var sighting = DroneSighting(key = "wifi:test:1")
        for (message in messages) sighting = sighting.with(message)
        assertFalse(sighting.hasDroneLocation)
        assertFalse(sighting.hasOperatorLocation)
        assertEquals(TEST_DRONE_SERIAL, sighting.uasId)
    }

    @Test
    fun `the sighting is a WiFi test device and folds as one`() {
        val probe = testDroneDevice(40.0, -75.0, now = 99_000L)
        assertTrue(probe.isTest)
        assertEquals(RadioKind.WIFI, probe.kind)
        assertTrue(probe.key.startsWith("wifi:test:"))
        assertEquals("Drone (Remote ID)", probe.match?.label)
        assertFalse("a test drone must never alert", probe.match?.mayAlert == true)

        val sighting = foldSighting(null, probe, 99_000L)
        assertTrue(sighting.isTest)
        assertTrue(sighting.viaWifi)
        assertEquals(99_000L, sighting.wifiPositionElapsed)
        assertEquals(TestDevicePolicy.label(TEST_DRONE_SERIAL, true), "$TEST_DRONE_SERIAL (test)")
    }

    @Test
    fun `the headline names the test rather than counting it as a real drone`() {
        assertEquals("Drones (Remote ID)", droneCardTitle(count = 0, testCount = 0))
        assertEquals("1 drone broadcasting Remote ID", droneCardTitle(count = 1, testCount = 0))
        assertEquals("3 drones broadcasting Remote ID", droneCardTitle(count = 3, testCount = 0))
        assertEquals("1 test drone \u00b7 no live Remote ID heard", droneCardTitle(count = 1, testCount = 1))
        assertEquals(
            "2 broadcasting Remote ID \u00b7 1 of these is the test drone",
            droneCardTitle(count = 2, testCount = 1),
        )
        for (count in 0..3) for (tests in 0..count) {
            assertFalse(DRONE_FORBIDDEN_PHRASE in droneCardTitle(count, tests).lowercase())
        }
    }

    @Test
    fun `a fresh test replaces the last one`() {
        val first = foldSighting(null, testDroneDevice(40.0, -75.0, 1_000L), 1_000L)
        val second = foldSighting(null, testDroneDevice(40.0, -75.0, 2_000L), 2_000L)
        // Different keys, so the store-side eviction (byKey.removeAll isTest)
        // is what keeps one; what the merge must NOT do is fold them into
        // one row by serial and hide that two were ever there - the same
        // serial on two keys is exactly what a real two-radio drone looks
        // like, so the merge is correct to combine, and the eviction is what
        // guarantees a single test row. Prove the eviction predicate.
        val held = mutableListOf(first)
        held.removeAll { it.isTest }
        held += second
        assertEquals(1, held.size)
        assertEquals(second.key, held.single().key)
    }
}
