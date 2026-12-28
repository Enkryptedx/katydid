package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * One drone, one entry.
 *
 * A drone broadcasting Remote ID on Bluetooth and WiFi arrives under two
 * radio addresses. When both carry the same serial it is one aircraft and
 * must be listed once, with the two records' fields combined - not as "2
 * drones broadcasting" over one drone.
 */
class DroneMergeTest {

    private val bluetooth = DroneSighting(
        key = "bt:11:22:33:44:55:66",
        uasId = "1581F5BKD23890100A4",
        idType = 1,
        uaType = 2,
        rssi = -70,
        lastSeenElapsed = 20_000L,
        viaBluetooth = true,
    )

    private val wifi = DroneSighting(
        key = "wifi:AA:BB:CC:DD:EE:FF",
        uasId = "1581F5BKD23890100A4",
        idType = 1,
        uaType = 2,
        latitude = 40.7128,
        longitude = -74.0060,
        heightMeters = 61.5,
        operatorLatitude = 40.7119,
        operatorLongitude = -74.0041,
        operatorLocationType = 1,
        rssi = -55,
        lastSeenElapsed = 5_000L,
        viaWifi = true,
        wifiLastSeenElapsed = 5_000L,
        wifiPositionElapsed = 5_000L,
    )

    @Test
    fun `same serial on two radios is one row`() {
        val rows = mergeDronesById(listOf(bluetooth, wifi))
        assertEquals(1, rows.size)
        val row = rows.single()
        // The freshest record is the base; the ID matched, so this is the
        // Bluetooth one heard 15 s later.
        assertEquals(bluetooth.key, row.key)
        assertTrue(row.viaBluetooth)
        assertTrue(row.viaWifi)
        // Position came from the WiFi record, and so did its age.
        assertEquals(40.7128, row.latitude!!, 1e-9)
        assertEquals(61.5, row.heightMeters!!, 1e-9)
        assertTrue(row.hasOperatorLocation)
        assertEquals(5_000L, row.wifiPositionElapsed)
        assertEquals(5_000L, row.wifiLastSeenElapsed)
        // Strongest signal of the two.
        assertEquals(-55, row.rssi)
    }

    @Test
    fun `a fresher Bluetooth position is not aged by the WiFi record`() {
        val withPosition = bluetooth.copy(latitude = 40.7130, longitude = -74.0062, wifiPositionElapsed = null)
        val row = mergeDronesById(listOf(withPosition, wifi)).single()
        assertEquals(40.7130, row.latitude!!, 1e-9)
        assertNull("the position shown is Bluetooth's, so no WiFi age applies", row.wifiPositionElapsed)
    }

    @Test
    fun `different serials stay apart`() {
        val other = wifi.copy(uasId = "OTHER-DRONE-01")
        assertEquals(2, mergeDronesById(listOf(bluetooth, other)).size)
    }

    @Test
    fun `same string under a different ID type is not assumed to match`() {
        val session = wifi.copy(idType = 4)
        assertEquals(2, mergeDronesById(listOf(bluetooth, session)).size)
    }

    @Test
    fun `drones without an ID are never merged with anything`() {
        val silentA = bluetooth.copy(key = "bt:a", uasId = null, idType = null)
        val silentB = bluetooth.copy(key = "bt:b", uasId = "", idType = 0)
        val rows = mergeDronesById(listOf(silentA, silentB, wifi))
        assertEquals(3, rows.size)
    }

    @Test
    fun `result stays strongest-first`() {
        val weak = wifi.copy(key = "wifi:weak", uasId = "WEAK", rssi = -90)
        val strong = wifi.copy(key = "wifi:strong", uasId = "STRONG", rssi = -40)
        val keys = mergeDronesById(listOf(weak, bluetooth, strong)).map { it.key }
        assertEquals(listOf("wifi:strong", "bt:11:22:33:44:55:66", "wifi:weak"), keys)
    }

    @Test
    fun `a test frame on one radio marks the merged row`() {
        val row = mergeDronesById(listOf(bluetooth, wifi.copy(isTest = true))).single()
        assertTrue(row.isTest)
    }
}
