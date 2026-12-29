package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The drone card's words stay honest.
 *
 * Four things every version of the WiFi note must say, and one thing nothing
 * on the card may ever say:
 *
 * - WiFi scans complete about every 35 s, so a WiFi position can be that old;
 * - drones using only WiFi Aware are still missed;
 * - drones that do not broadcast are missed;
 * - everything a drone sends is its own claim;
 * - never "no drones" - an empty list is silence, not a clear sky.
 */
class DroneWordingTest {

    private val notes = listOf(
        wifiNote(wifiAwareSupported = false, wifiBeaconReadable = false),
        wifiNote(wifiAwareSupported = false, wifiBeaconReadable = true),
        wifiNote(wifiAwareSupported = true, wifiBeaconReadable = false),
        wifiNote(wifiAwareSupported = true, wifiBeaconReadable = true),
    )

    @Test
    fun `every WiFi note carries the four admissions`() {
        for (note in notes) {
            assertTrue(note, "WiFi Aware" in note && "missed" in note)
            assertTrue(note, "do not broadcast" in note)
            assertTrue(note, "own claim" in note)
            assertTrue(note, "Bluetooth 5 Long Range" in note)
        }
    }

    @Test
    fun `when beacons are readable the note states the WiFi scan cadence`() {
        val seconds = (Tuning.WIFI_SCAN_INTERVAL_MS / 1000L).toInt()
        assertEquals(35, seconds)
        val note = wifiNote(wifiAwareSupported = false, wifiBeaconReadable = true)
        assertTrue(note, "every $seconds seconds" in note)
        assertTrue(note, "how old" in note)
    }

    @Test
    fun `when beacons are not readable the note says WiFi-only drones are missed`() {
        val note = wifiNote(wifiAwareSupported = true, wifiBeaconReadable = false)
        assertTrue(note, "only over WiFi is missed" in note)
    }

    @Test
    fun `nothing on the card says no drones`() {
        val everything = notes + listOf(
            DRONE_SILENCE_NOTE,
            DRONE_SELF_REPORT_NOTE,
            SignatureCategory.DRONE_REMOTE_ID.label,
            droneTransportLabel(viaBluetooth = true, viaWifi = false),
            droneTransportLabel(viaBluetooth = false, viaWifi = true),
            droneTransportLabel(viaBluetooth = true, viaWifi = true),
            wifiPositionAgeLabel(0L),
            wifiPositionAgeLabel(34_000L),
        )
        for (text in everything) {
            assertFalse(text, DRONE_FORBIDDEN_PHRASE in text.lowercase())
        }
        assertTrue(DRONE_SILENCE_NOTE, "nothing announced itself" in DRONE_SILENCE_NOTE)
    }

    @Test
    fun `WiFi position age is said in seconds`() {
        assertEquals("WiFi position \u00b7 just read", wifiPositionAgeLabel(0L))
        assertEquals("WiFi position \u00b7 just read", wifiPositionAgeLabel(1_500L))
        assertEquals("WiFi position \u00b7 2 s old", wifiPositionAgeLabel(2_000L))
        assertEquals("WiFi position \u00b7 34 s old", wifiPositionAgeLabel(34_900L))
        // A clock that ran backwards must not print a negative age.
        assertEquals("WiFi position \u00b7 just read", wifiPositionAgeLabel(-5_000L))
    }

    @Test
    fun `transport label names the radios heard`() {
        assertEquals("heard on Bluetooth", droneTransportLabel(viaBluetooth = true, viaWifi = false))
        assertEquals("heard on WiFi", droneTransportLabel(viaBluetooth = false, viaWifi = true))
        assertEquals("heard on Bluetooth and WiFi", droneTransportLabel(viaBluetooth = true, viaWifi = true))
    }
}
