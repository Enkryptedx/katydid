package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A full Remote ID message pack parses end to end.
 *
 * A Bluetooth 5 Long Range advertisement (and a WiFi beacon) carries the
 * drone's whole picture in one message pack: up to nine 25-byte messages
 * behind a three-byte header. Before extended scanning was switched on the
 * app could only ever receive single legacy messages, so the pack path in
 * [DroneRemoteId] had never been exercised with a real-sized frame.
 *
 * Frames are built with [RemoteIdFrames], whose offsets mirror the decoder;
 * a drift between the two fails here rather than on a drone.
 */
class DroneRemoteIdPackTest {

    private fun fullPack(): ByteArray = RemoteIdFrames.pack(
        listOf(
            RemoteIdFrames.basicId(idType = 1, uaType = 2, uasId = "1581F5BKD23890100A4"),
            RemoteIdFrames.basicId(idType = 2, uaType = 2, uasId = "FA3ABCDEF"),
            RemoteIdFrames.location(
                status = 2,
                trackDegrees = 247,
                speedMetersPerSecond = 12.5,
                latitude = 40.712800,
                longitude = -74.006000,
                altitudeGeoMeters = 83.0,
                heightMeters = 61.5,
            ),
            RemoteIdFrames.authPage(0),
            RemoteIdFrames.authPage(1),
            RemoteIdFrames.selfId("Roof inspection"),
            RemoteIdFrames.system(
                operatorLocationType = 1,
                operatorLatitude = 40.711900,
                operatorLongitude = -74.004100,
                operatorAltitudeGeoMeters = 21.0,
            ),
            RemoteIdFrames.operatorId("FIN87astrdge12k8"),
            RemoteIdFrames.authPage(2),
        ),
    )

    @Test
    fun `nine-message pack is exactly the maximum size`() {
        // 3-byte pack header + 9 * 25.
        assertEquals(228, fullPack().size)
    }

    @Test
    fun `every decodable message in a full pack comes out`() {
        val messages = DroneRemoteId.parseServiceData(
            RemoteIdFrames.bluetoothServiceData(fullPack(), counter = 7),
        )

        // Nine in, six out: the three authentication pages are deliberately
        // not decoded (nothing verifies them), everything else is.
        assertEquals(6, messages.size)
        assertEquals(2, messages.count { it is RemoteIdMessage.BasicId })
        assertEquals(1, messages.count { it is RemoteIdMessage.Location })
        assertEquals(1, messages.count { it is RemoteIdMessage.SelfId })
        assertEquals(1, messages.count { it is RemoteIdMessage.System })
        assertEquals(1, messages.count { it is RemoteIdMessage.OperatorId })

        val serial = messages.filterIsInstance<RemoteIdMessage.BasicId>().first()
        assertEquals(1, serial.idType)
        assertEquals(2, serial.uaType)
        assertEquals("1581F5BKD23890100A4", serial.uasId)

        val location = messages.filterIsInstance<RemoteIdMessage.Location>().single()
        assertEquals(2, location.status)
        assertEquals(247, location.trackDegrees)
        assertEquals(12.5, location.speedMetersPerSecond!!, 0.001)
        assertEquals(40.712800, location.latitude!!, 1e-6)
        assertEquals(-74.006000, location.longitude!!, 1e-6)
        assertEquals(83.0, location.altitudeGeoMeters!!, 0.01)
        assertEquals(61.5, location.heightMeters!!, 0.01)
        // Baro altitude was left at the "not reported" encoding.
        assertNull(location.altitudeBaroMeters)

        val system = messages.filterIsInstance<RemoteIdMessage.System>().single()
        assertEquals(1, system.operatorLocationType)
        assertEquals(40.711900, system.operatorLatitude!!, 1e-6)
        assertEquals(-74.004100, system.operatorLongitude!!, 1e-6)
        assertEquals(21.0, system.operatorAltitudeGeoMeters!!, 0.01)

        assertEquals("Roof inspection", messages.filterIsInstance<RemoteIdMessage.SelfId>().single().description)
        assertEquals("FIN87astrdge12k8", messages.filterIsInstance<RemoteIdMessage.OperatorId>().single().operatorId)
    }

    @Test
    fun `a full pack folds into one complete sighting`() {
        var sighting = DroneSighting(key = "bt:AA:BB:CC:DD:EE:FF")
        for (message in DroneRemoteId.parseServiceData(RemoteIdFrames.bluetoothServiceData(fullPack()))) {
            sighting = sighting.with(message)
        }
        // The second Basic ID message (a CAA registration) arrives after the
        // serial and overwrites the ID fields - the last one heard wins, as
        // the decoder has always done.
        assertEquals("FA3ABCDEF", sighting.uasId)
        assertTrue(sighting.hasDroneLocation)
        assertTrue(sighting.hasOperatorLocation)
        assertEquals("FIN87astrdge12k8", sighting.operatorId)
        assertEquals("Roof inspection", sighting.selfDescription)
        assertEquals(61.5, sighting.heightMeters!!, 0.01)
    }

    @Test
    fun `a pack truncated mid-message yields only the whole messages`() {
        val full = RemoteIdFrames.bluetoothServiceData(fullPack())
        // Cut ten bytes into the last message (the third auth page).
        val truncated = full.copyOf(full.size - 10)
        val messages = DroneRemoteId.parseServiceData(truncated)
        // The lost message was an auth page, so the six decodable ones remain;
        // the point is that nothing threw and nothing was invented.
        assertEquals(6, messages.size)

        // Cut into the Operator ID message instead: it must simply be absent.
        val shorter = full.copyOf(full.size - 25 - 10)
        val fewer = DroneRemoteId.parseServiceData(shorter)
        assertEquals(5, fewer.size)
        assertEquals(0, fewer.count { it is RemoteIdMessage.OperatorId })
    }

    @Test
    fun `a pack with a wrong message size or count is ignored whole`() {
        val pack = fullPack()
        val wrongSize = pack.copyOf().also { it[1] = 24 }
        assertTrue(DroneRemoteId.parseServiceData(RemoteIdFrames.bluetoothServiceData(wrongSize)).isEmpty())

        val zeroCount = pack.copyOf().also { it[2] = 0 }
        assertTrue(DroneRemoteId.parseServiceData(RemoteIdFrames.bluetoothServiceData(zeroCount)).isEmpty())

        val tooMany = pack.copyOf().also { it[2] = 10 }
        assertTrue(DroneRemoteId.parseServiceData(RemoteIdFrames.bluetoothServiceData(tooMany)).isEmpty())
    }

    @Test
    fun `a single legacy message still parses`() {
        val single = RemoteIdFrames.basicId(idType = 1, uaType = 1, uasId = "LEGACY0001")
        val messages = DroneRemoteId.parseServiceData(RemoteIdFrames.bluetoothServiceData(single))
        assertEquals(1, messages.size)
        assertEquals("LEGACY0001", (messages.single() as RemoteIdMessage.BasicId).uasId)
    }

    @Test
    fun `wrong application code is not Remote ID`() {
        val data = RemoteIdFrames.bluetoothServiceData(fullPack()).also { it[0] = 0x0C }
        assertTrue(DroneRemoteId.parseServiceData(data).isEmpty())
    }
}
