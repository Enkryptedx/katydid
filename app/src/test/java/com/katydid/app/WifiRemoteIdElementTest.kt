package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Remote ID over the WiFi Beacon transport.
 *
 * A drone's beacon carries an IEEE 802.11 vendor-specific element (ID 221):
 * OUI FA:0B:BC, OUI type 0x0D, a counter, then the message pack. The layout
 * was checked against the Apache-2.0 reference before the decoder was written
 * - `opendroneid-core-c/libopendroneid/wifi.c`
 * (`odid_wifi_build_message_pack_beacon_frame`) and
 * `receiver-android/.../WiFiBeaconScanner.java` - and these tests pin it.
 *
 * Every rejection path matters as much as the happy one: the element list of
 * an ordinary access point is full of vendor elements from other OUIs, and
 * none of them may ever become a drone.
 */
class WifiRemoteIdElementTest {

    private fun pack(): ByteArray = RemoteIdFrames.pack(
        listOf(
            RemoteIdFrames.basicId(idType = 1, uaType = 2, uasId = "WIFI-SERIAL-0042"),
            RemoteIdFrames.location(
                status = 2,
                trackDegrees = 90,
                speedMetersPerSecond = 4.0,
                latitude = 38.8977,
                longitude = -77.0365,
                altitudeGeoMeters = 50.0,
                heightMeters = 30.0,
            ),
            RemoteIdFrames.system(
                operatorLocationType = 0,
                operatorLatitude = 38.8970,
                operatorLongitude = -77.0360,
                operatorAltitudeGeoMeters = 20.0,
            ),
        ),
    )

    @Test
    fun `element body layout is OUI, type, counter, pack`() {
        val body = RemoteIdFrames.wifiVendorElement(pack(), counter = 9)
        assertEquals(0xFA, body[0].toInt() and 0xFF)
        assertEquals(0x0B, body[1].toInt() and 0xFF)
        assertEquals(0xBC, body[2].toInt() and 0xFF)
        assertEquals(0x0D, body[3].toInt() and 0xFF)
        assertEquals(9, body[4].toInt() and 0xFF)
        // Pack header starts at byte 5: type 0xF in the high nibble.
        assertEquals(0xF, (body[5].toInt() and 0xFF) shr 4)
        assertEquals(221, DroneRemoteId.WIFI_VENDOR_ELEMENT_ID)
    }

    @Test
    fun `a drone beacon element decodes through the shared parser`() {
        val messages = DroneRemoteId.parseWifiVendorElement(RemoteIdFrames.wifiVendorElement(pack()))
        assertEquals(3, messages.size)
        val id = messages.filterIsInstance<RemoteIdMessage.BasicId>().single()
        assertEquals("WIFI-SERIAL-0042", id.uasId)
        val location = messages.filterIsInstance<RemoteIdMessage.Location>().single()
        assertEquals(38.8977, location.latitude!!, 1e-6)
        assertEquals(-77.0365, location.longitude!!, 1e-6)
        assertEquals(90, location.trackDegrees)
    }

    @Test
    fun `another vendor's element is not a drone`() {
        // Wi-Fi Alliance OUI (WPA/WMM elements on practically every AP).
        val body = RemoteIdFrames.wifiVendorElement(pack()).also {
            it[0] = 0x00; it[1] = 0x50; it[2] = 0xF2.toByte()
        }
        assertTrue(DroneRemoteId.parseWifiVendorElement(body).isEmpty())

        // Right OUI, wrong OUI type.
        val wrongType = RemoteIdFrames.wifiVendorElement(pack()).also { it[3] = 0x0C }
        assertTrue(DroneRemoteId.parseWifiVendorElement(wrongType).isEmpty())
    }

    @Test
    fun `short and malformed bodies are ignored, never partially decoded`() {
        assertTrue(DroneRemoteId.parseWifiVendorElement(null).isEmpty())
        assertTrue(DroneRemoteId.parseWifiVendorElement(ByteArray(0)).isEmpty())
        // Header present but not one whole message behind it.
        val headerOnly = DroneRemoteId.WIFI_OUI + byteArrayOf(0x0D, 0x00) + ByteArray(24)
        assertTrue(DroneRemoteId.parseWifiVendorElement(headerOnly).isEmpty())
        // Correct OUI and type, pack header claims nine messages, only one
        // is present: the decoder returns the one it can see and invents
        // nothing for the rest.
        val oneOfNine = RemoteIdFrames.wifiVendorElement(pack()).also { it[5 + 2] = 9 }
        assertEquals(3, DroneRemoteId.parseWifiVendorElement(oneOfNine).size)
    }

    @Test
    fun `a WiFi sighting records the transport and the position age`() {
        val device = DetectedDevice(
            key = "wifi:AA:BB:CC:DD:EE:FF",
            kind = RadioKind.WIFI,
            shortId = "EE:FF",
            name = "DJI-1234",
            rssi = -61,
            channel = 6,
            match = Signatures.droneRemoteId(RadioKind.WIFI),
            lastSeenElapsed = 10_000L,
            remoteId = DroneRemoteId.parseWifiVendorElement(RemoteIdFrames.wifiVendorElement(pack())),
        )
        val sighting = foldSighting(null, device, now = 10_000L)
        assertTrue(sighting.viaWifi)
        assertFalse(sighting.viaBluetooth)
        assertEquals(10_000L, sighting.wifiLastSeenElapsed)
        assertEquals(10_000L, sighting.wifiPositionElapsed)
        assertEquals("WIFI-SERIAL-0042", sighting.uasId)
        assertTrue(sighting.hasDroneLocation)
        assertFalse(sighting.isTest)

        // A later Bluetooth Location message makes the position fresh again.
        val overBluetooth = device.copy(
            key = "bt:11:22:33:44:55:66",
            kind = RadioKind.BLUETOOTH,
            remoteId = DroneRemoteId.parseServiceData(
                RemoteIdFrames.bluetoothServiceData(
                    RemoteIdFrames.location(2, 91, 4.0, 38.8978, -77.0366, 50.0, 31.0),
                ),
            ),
        )
        val refreshed = foldSighting(sighting, overBluetooth, now = 12_000L)
        assertTrue(refreshed.viaBluetooth)
        assertTrue(refreshed.viaWifi)
        assertNull(refreshed.wifiPositionElapsed)
        assertEquals(10_000L, refreshed.wifiLastSeenElapsed)
    }

    @Test
    fun `the drone label is informational on both radios`() {
        for (kind in RadioKind.values()) {
            val match = Signatures.droneRemoteId(kind)
            assertEquals("Drone (Remote ID)", match.label)
            assertEquals(SignatureCategory.DRONE_REMOTE_ID, match.category)
            assertFalse("a compliant drone must never raise the alert", match.mayAlert)
        }
    }
}
