package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Item 4, the hookup rather than the rules.
 *
 * The first hookup read the alert list, which holds only devices whose match
 * may alert - and every anchor a valid combination needs has alerts = false.
 * No router or radio could ever reach the rules, so the banner could never
 * appear, and not one rules test could have caught it. These build real
 * DetectedDevice records through the real matcher.
 */
class PoliceVehicleHookupTest {

    private val now = 5_000_000L

    private fun bssidOf(prefix: String) = prefix.chunked(2).joinToString(":") + ":11:22:33"

    private fun wifiDevice(key: String, prefix: String, at: Long = now): DetectedDevice {
        val bssid = bssidOf(prefix)
        return DetectedDevice(
            key = key,
            kind = RadioKind.WIFI,
            shortId = bssid,
            name = null,
            rssi = -55,
            channel = 6,
            match = Signatures.matchWifi(ssid = null, bssid = bssid),
            lastSeenElapsed = at,
        )
    }

    private val everyFamily = SignatureCategory.entries.toSet()

    private fun candidates(devices: List<DetectedDevice>, enabled: Set<SignatureCategory> = everyFamily) =
        policeVehicleCandidates(
            bluetooth = devices.filter { it.kind == RadioKind.BLUETOOTH },
            wifi = devices.filter { it.kind == RadioKind.WIFI },
            enabledCategories = enabled,
            suppressed = { false },
        )

    private val sierra = SignatureTables.OUI_SIERRA_WIRELESS.first()
    private val motorola = SignatureTables.OUI_MOTOROLA_SOLUTIONS.first()
    private val safetyVision = SignatureTables.OUI_SAFETY_VISION.first()

    @Test
    fun `a real Sierra Wireless router and a real Motorola radio give the banner`() {
        val router = wifiDevice("r", sierra)
        val radio = wifiDevice("p", motorola)
        // The matcher really did recognise both, in the right families.
        assertEquals(SignatureCategory.VEHICLE_ROUTER, router.match?.category)
        assertEquals(SignatureCategory.PUBLIC_SAFETY, radio.match?.category)
        // Neither may alert on its own - which is why the old hookup failed.
        assertFalse(router.match!!.mayAlert)
        assertFalse(radio.match!!.mayAlert)

        val clues = candidates(listOf(router, radio))
        assertEquals(2, clues.size)
        val verdict = PoliceVehicleClues.evaluate(clues, now, strongClueBuzzed = false)
        assertTrue("the banner must appear", verdict.show)
        assertTrue(verdict.buzz)
        assertEquals(2, verdict.clues.size)
    }

    @Test
    fun `a router on its own shows nothing and buzzes nothing`() {
        val clues = candidates(listOf(wifiDevice("r", sierra)))
        assertEquals(1, clues.size)
        val verdict = PoliceVehicleClues.evaluate(clues, now, strongClueBuzzed = false)
        assertFalse(verdict.show)
        assertFalse(verdict.buzz)
        assertTrue(verdict.clues.isEmpty())
    }

    @Test
    fun `a router and bus video is not a police car`() {
        val clues = candidates(listOf(wifiDevice("r", sierra), wifiDevice("v", safetyVision)))
        assertEquals(2, clues.size)
        assertFalse(PoliceVehicleClues.evaluate(clues, now, strongClueBuzzed = false).show)
    }

    @Test
    fun `quiet gear stays out of the alert path entirely`() {
        // Nothing a clue rests on may alert, so none of it can reach the red
        // banner, the buzz path or the worth-a-look count.
        for (prefix in listOf(sierra, motorola, safetyVision)) {
            val device = wifiDevice("x", prefix)
            assertFalse(prefix, device.match!!.mayAlert)
            assertFalse(prefix, device.match!!.category!!.alerts)
        }
    }

    @Test
    fun `a family switched off is not a clue`() {
        val devices = listOf(wifiDevice("r", sierra), wifiDevice("p", motorola))
        // Both on: a vehicle.
        assertTrue(PoliceVehicleClues.evaluate(candidates(devices), now, false).show)
        // Routers switched off: the anchor is gone, so no vehicle.
        val withoutRouters = everyFamily - SignatureCategory.VEHICLE_ROUTER
        val clues = candidates(devices, withoutRouters)
        assertEquals(1, clues.size)
        assertFalse(PoliceVehicleClues.evaluate(clues, now, false).show)
    }

    @Test
    fun `test advertisements and the user's own devices are left out`() {
        val router = wifiDevice("r", sierra)
        val radio = wifiDevice("p", motorola)
        // A test advertisement never counts.
        val withTest = policeVehicleCandidates(
            bluetooth = emptyList(),
            wifi = listOf(router, radio.copy(isTest = true)),
            enabledCategories = everyFamily,
            suppressed = { false },
        )
        assertEquals(1, withTest.size)
        // Nor does anything claimed as mine or snoozed.
        val suppressed = policeVehicleCandidates(
            bluetooth = emptyList(),
            wifi = listOf(router, radio),
            enabledCategories = everyFamily,
            suppressed = { key -> key == "p" },
        )
        assertEquals(1, suppressed.size)
        assertFalse(PoliceVehicleClues.evaluate(suppressed, now, false).show)
    }

    @Test
    fun `a body camera leaving does not buzz a second time`() {
        val router = wifiDevice("r", sierra)
        val radio = wifiDevice("p", motorola)
        val camera = DetectedDevice(
            key = "c", kind = RadioKind.BLUETOOTH, shortId = "00:25:DF:01:02:03", name = null,
            rssi = -60, channel = null,
            match = Signatures.matchBluetooth(
                record = null, advertisedName = null, address = "00:25:DF:01:02:03",
                addressKind = Signatures.BluetoothAddressKind.PUBLIC,
            ),
            lastSeenElapsed = now,
        )
        // While the camera is here it buzzes, and this one does not.
        val withCamera = PoliceVehicleClues.evaluate(
            candidates(listOf(router, radio, camera)), now, strongClueBuzzed = true,
        )
        assertTrue(withCamera.show)
        assertFalse("the camera's own warning is the louder one", withCamera.buzz)
        // The camera goes out of range; the router and radio remain.
        val after = now + 8_000
        val afterCamera = PoliceVehicleClues.evaluate(
            candidates(listOf(wifiDevice("r", sierra, after), wifiDevice("p", motorola, after))),
            after, strongClueBuzzed = false, memory = withCamera.memory,
        )
        assertTrue(afterCamera.show)
        assertFalse("must not buzz when the camera leaves", afterCamera.buzz)
    }

    @Test
    fun `a holster sensor buzzing for itself silences this episode too`() {
        val router = wifiDevice("r", sierra)
        val radio = wifiDevice("p", motorola)
        val holster = DetectedDevice(
            key = "h", kind = RadioKind.BLUETOOTH, shortId = "holster", name = null,
            rssi = -58, channel = null,
            match = SignatureMatch(
                label = SignatureCategory.HOLSTER_SENSOR.label,
                evidence = "Bluetooth company ID 0x025F",
                surveillance = true,
                category = SignatureCategory.HOLSTER_SENSOR,
                tier = ConfidenceTier.STRONG,
                maker = "Yardarm Technologies",
            ),
            lastSeenElapsed = now,
        )
        // The holster sensor is a family that buzzes for itself.
        assertTrue(SignatureCategory.HOLSTER_SENSOR in PoliceVehicleClues.STRONG_CLUE_FAMILIES)
        assertTrue(holster.match!!.mayAlert)

        // It has just buzzed; the banner updates but must not buzz seconds later.
        val withHolster = PoliceVehicleClues.evaluate(
            candidates(listOf(router, radio, holster)), now, strongClueBuzzed = true,
        )
        assertTrue(withHolster.show)
        assertFalse("two warnings for one thing", withHolster.buzz)

        // And when the holster goes out of range, the router and radio left
        // behind must not buzz either.
        val after = now + 9_000
        val afterHolster = PoliceVehicleClues.evaluate(
            candidates(listOf(wifiDevice("r", sierra, after), wifiDevice("p", motorola, after))),
            after, strongClueBuzzed = false, memory = withHolster.memory,
        )
        assertTrue(afterHolster.show)
        assertFalse("must not buzz when the holster sensor leaves", afterHolster.buzz)
    }

    @Test
    fun `nothing buzzes while Locate is open`() {
        val clues = candidates(listOf(wifiDevice("r", sierra), wifiDevice("p", motorola)))
        val open = PoliceVehicleClues.evaluate(clues, now, strongClueBuzzed = false, locateOpen = true)
        assertTrue(open.show)
        assertFalse(open.buzz)
        // And closing Locate does not produce a late surprise.
        val after = now + 4_000
        val closed = PoliceVehicleClues.evaluate(
            candidates(listOf(wifiDevice("r", sierra, after), wifiDevice("p", motorola, after))),
            after, strongClueBuzzed = false, memory = open.memory, locateOpen = false,
        )
        assertTrue(closed.show)
        assertFalse(closed.buzz)
    }

    @Test
    fun `the screen reads both radios, not the alert list`() {
        val main = java.io.File("src/main/java/com/katydid/app/MainActivity.kt").readText()
        assertTrue(main.contains("bluetooth = radio.bluetooth"))
        assertTrue(main.contains("wifi = radio.wifi"))
        assertTrue(main.contains("heard = clueCandidates"))
        assertTrue(main.contains("locateOpen = locateTarget != null"))
        // The once-a-second clock runs for quiet gear too, so the banner expires.
        assertTrue(main.contains("alertSubjects.isEmpty() && clueCandidates.isEmpty()"))
    }
}
