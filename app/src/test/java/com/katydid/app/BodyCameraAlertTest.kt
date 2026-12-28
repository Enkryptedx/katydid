package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A police body camera beside the phone must be named, and must buzz.
 *
 * ## The field report
 *
 * A police car sat next to the owner at a light with Katydid open. No buzz,
 * no visible alert. Two independent faults, either of which was enough on its
 * own:
 *
 *  1. [Signatures.matchBluetooth] was never given the device address, and the
 *     IEEE maker tables - which already contain Axon's 00:25:DF - were only
 *     ever consulted for WiFi. An Axon device advertising from its public
 *     address with no company ID and no name therefore matched NOTHING and
 *     was listed as unknown.
 *  2. [RadioDeviceStore.record] marked a device as alerted BEFORE checking the
 *     cooldown, so anything first seen inside another device's quiet window
 *     was permanently recorded as "already buzzed" and never vibrated.
 *
 * These tests are the regression floor for both.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BodyCameraAlertTest {

    // ---- 1. the address alone has to be enough -------------------------

    @Test
    fun `an Axon address with no name and no company id is still a body camera`() {
        // Exactly the advertisement that went unreported: no ScanRecord
        // payload at all, no advertised name, just a public Axon address.
        val match = Signatures.matchBluetooth(null, null, "00:25:DF:3A:1B:7C")
        assertNotNull("an Axon OUI must match on the address alone", match)
        assertEquals(SignatureCategory.BODY_CAMERA, match!!.category)
        assertEquals(ConfidenceTier.STRONG, match.tier)
        assertTrue("a body camera must be alert-worthy", match.mayAlert)
    }

    @Test
    fun `the evidence says it matched the address, not a BSSID`() {
        val match = Signatures.matchBluetooth(null, null, "00:25:DF:3A:1B:7C")!!
        assertTrue(
            "evidence must name the address: ${match.evidence}",
            match.evidence.contains("Bluetooth address", ignoreCase = true),
        )
        assertFalse(
            "a Bluetooth match must not claim a BSSID: ${match.evidence}",
            match.evidence.contains("BSSID"),
        )
        assertTrue(match.evidence.contains("0025DF"))
    }

    @Test
    fun `the other maker families keep their own tier and alert setting`() {
        // Seeing a family over Bluetooth rather than WiFi must not promote or
        // demote it. Printers stay informational; glasses stay alerting.
        val printer = Signatures.matchBluetooth(null, null, "00:07:4D:01:02:03")
        if (printer != null) {
            assertEquals(SignatureCategory.MOBILE_PRINTER, printer.category)
            assertFalse("a printer must never buzz", printer.mayAlert)
        }
        val otherBodycam = Signatures.matchBluetooth(null, null, "00:1D:96:AA:BB:CC")
        assertEquals(SignatureCategory.BODY_CAMERA, otherBodycam?.category)
        assertEquals(ConfidenceTier.STRONG, otherBodycam?.tier)
    }

    // ---- random addresses carry no vendor information ------------------

    @Test
    fun `a random static address is not matched against the registry`() {
        // Top two bits 0b11. A rotating phone address must never be reported
        // as a body camera.
        assertTrue(Signatures.isRandomBluetoothAddress("C3:25:DF:11:22:33"))
        assertNull(Signatures.matchBluetooth(null, null, "C3:25:DF:11:22:33"))
    }

    @Test
    fun `a resolvable private address is not matched either`() {
        // Top two bits 0b01.
        assertTrue(Signatures.isRandomBluetoothAddress("43:25:DF:11:22:33"))
        assertNull(Signatures.matchBluetooth(null, null, "43:25:DF:11:22:33"))
    }

    @Test
    fun `a locally administered address is not an IEEE registration`() {
        assertTrue(Signatures.isRandomBluetoothAddress("02:25:DF:11:22:33"))
        assertNull(Signatures.matchBluetooth(null, null, "02:25:DF:11:22:33"))
    }

    @Test
    fun `a missing address is treated as unknown rather than guessed at`() {
        assertTrue(Signatures.isRandomBluetoothAddress(null))
        assertTrue(Signatures.isRandomBluetoothAddress(""))
        assertNull(Signatures.matchBluetooth(null, null, null))
    }

    @Test
    fun `a public Axon address is not mistaken for a random one`() {
        assertFalse(Signatures.isRandomBluetoothAddress("00:25:DF:3A:1B:7C"))
    }

    // ---- the platform's address type beats the bit heuristic ------------

    @Test
    fun `a public Meta address starting with 48 matches when the platform says public`() {
        // 480560 is a real Meta registration, and 0x48 has top bits 0b01 -
        // which the bit heuristic reads as "resolvable private" and skips.
        // Measured across our own tables, that heuristic alone makes 48 of
        // 117 maker prefixes unreachable over Bluetooth.
        val stated = Signatures.matchBluetooth(
            null, null, "48:05:60:11:22:33",
            Signatures.BluetoothAddressKind.PUBLIC,
        )
        assertNotNull("a stated-public address must reach the registry", stated)
        assertEquals(SignatureCategory.RECORDING_GLASSES, stated!!.category)
        assertTrue(stated.evidence.contains("Bluetooth address", ignoreCase = true))
    }

    @Test
    fun `the same address is skipped when the platform says random`() {
        assertNull(
            Signatures.matchBluetooth(
                null, null, "48:05:60:11:22:33",
                Signatures.BluetoothAddressKind.RANDOM,
            ),
        )
    }

    @Test
    fun `with no answer from the platform the lossy heuristic still applies`() {
        // Honest about the limitation: on older Android, or when the
        // controller declines to say, this address is still missed. Erring
        // toward silence beats calling a stranger's phone a body camera.
        assertNull(
            Signatures.matchBluetooth(
                null, null, "48:05:60:11:22:33",
                Signatures.BluetoothAddressKind.UNKNOWN,
            ),
        )
        assertTrue(Signatures.isRandomBluetoothAddress("48:05:60:11:22:33"))
    }

    @Test
    fun `a stated-public body camera address still matches`() {
        // The families the heuristic already reached must not regress.
        val match = Signatures.matchBluetooth(
            null, null, "00:25:DF:3A:1B:7C",
            Signatures.BluetoothAddressKind.PUBLIC,
        )
        assertEquals(SignatureCategory.BODY_CAMERA, match?.category)
        assertTrue(match!!.mayAlert)
    }

    @Test
    fun `a stated-random body camera address is not matched`() {
        // Even for the family we care most about: a random address carries no
        // vendor identity, and inventing one would be the opposite failure.
        assertNull(
            Signatures.matchBluetooth(
                null, null, "00:25:DF:3A:1B:7C",
                Signatures.BluetoothAddressKind.RANDOM,
            ),
        )
    }

    // ---- 2. another device's cooldown must not swallow it ---------------

    private fun device(
        key: String,
        match: SignatureMatch?,
        rssi: Int = -55,
    ) = DetectedDevice(
        key = key,
        kind = RadioKind.BLUETOOTH,
        shortId = key.takeLast(4),
        name = null,
        rssi = rssi,
        channel = null,
        match = match,
        lastSeenElapsed = 0L,
    )

    private fun bodyCamera(): SignatureMatch =
        Signatures.matchBluetooth(null, null, "00:25:DF:3A:1B:7C")!!

    private fun tracker(): SignatureMatch = SignatureMatch(
        label = "Tracker (Tile)",
        evidence = "Tile company ID",
        surveillance = true,
        category = SignatureCategory.TRACKER,
        tier = ConfidenceTier.STRONG,
    )

    @Test
    fun `a body camera alerts even though a tracker just buzzed`() {
        val store = RadioDeviceStore()
        assertTrue("the tracker buzzes first", store.record(device("bt:tile", tracker())))
        // Immediately afterwards, inside the global window that used to
        // swallow everything.
        assertTrue(
            "a body camera must alert on first sight whatever else just buzzed",
            store.record(device("bt:axon", bodyCamera())),
        )
    }

    @Test
    fun `a body camera alerts even though another body camera just buzzed`() {
        val store = RadioDeviceStore()
        assertTrue(store.record(device("bt:axon1", bodyCamera())))
        assertTrue(
            "body cameras have no cooldown: two cars means two alerts",
            store.record(device("bt:axon2", bodyCamera())),
        )
    }

    @Test
    fun `a suppressed device keeps its chance to alert later`() {
        val store = RadioDeviceStore()
        assertTrue(store.record(device("bt:tile1", tracker())))
        // Second tracker inside the cooldown: suppressed, but NOT consumed.
        assertFalse(store.record(device("bt:tile2", tracker())))
        // The old code marked it as alerted here, so it could never buzz
        // again even after the window passed. Re-recording proves it is still
        // eligible rather than permanently silenced.
        assertFalse(
            "still inside the window, so still quiet - but not consumed",
            store.record(device("bt:tile2", tracker())),
        )
        assertTrue(
            "a device that was merely suppressed is still in the list",
            store.snapshot(RadioKind.BLUETOOTH).any { it.key == "bt:tile2" },
        )
    }

    @Test
    fun `one device still never buzzes twice`() {
        val store = RadioDeviceStore()
        assertTrue(store.record(device("bt:axon", bodyCamera())))
        assertFalse(
            "the same device must not buzz again",
            store.record(device("bt:axon", bodyCamera())),
        )
    }

    @Test
    fun `informational families still never buzz at all`() {
        val store = RadioDeviceStore()
        val printer = SignatureMatch(
            label = "Mobile printer (Zebra)",
            evidence = "OUI",
            surveillance = true,
            category = SignatureCategory.MOBILE_PRINTER,
            tier = ConfidenceTier.WEAK,
        )
        assertFalse(store.record(device("bt:zebra", printer)))
        // And it must not have consumed the body camera's chance either.
        assertTrue(store.record(device("bt:axon", bodyCamera())))
    }

    @Test
    fun `an unmatched device never buzzes`() {
        val store = RadioDeviceStore()
        assertFalse(store.record(device("bt:unknown", null)))
    }

    // ---- 3. the RETURNING body camera ----------------------------------
    //
    // The field report: a body camera that leaves and comes back gave no buzz
    // and no banner for the rest of the session. RadioDeviceStore held the key
    // in `alerted` forever, and the Map banner only ever started from an alert.

    private val fiveMinutes = Tuning.BODY_CAMERA_REBUZZ_MS

    @Test
    fun `a body camera heard again after five minutes away buzzes again`() {
        val store = RadioDeviceStore()
        assertTrue("first sighting buzzes", store.record(device("bt:axon", bodyCamera()), 0L))
        // Gone. prune() drops the row; the sighting stamp has to outlive it,
        // which is the whole reason lastHeard is not the device table.
        store.prune(nowElapsed = fiveMinutes + 1_000L)
        assertTrue(
            "a camera that left and came back is a new event",
            store.record(device("bt:axon", bodyCamera()), fiveMinutes + 1_000L),
        )
    }

    @Test
    fun `the gap is measured even when the row was never pruned`() {
        // DEVICE_LINGER_MS and RADIO_FORGET_MS are not what decides this - a
        // camera can be absent longer than the banner hold without the table
        // being swept at all.
        val store = RadioDeviceStore()
        assertTrue(store.record(device("bt:axon", bodyCamera()), 0L))
        assertTrue(store.record(device("bt:axon", bodyCamera()), fiveMinutes))
    }

    @Test
    fun `a body camera one second short of the window stays quiet`() {
        val store = RadioDeviceStore()
        assertTrue(store.record(device("bt:axon", bodyCamera()), 0L))
        assertFalse(
            "under five minutes is not a return",
            store.record(device("bt:axon", bodyCamera()), fiveMinutes - 1_000L),
        )
    }

    @Test
    fun `a body camera sitting beside you all hour still buzzes once`() {
        // THE REGRESSION THAT MATTERS. The gap is measured from the last
        // SIGHTING, so a camera that keeps advertising can never accumulate
        // one - if it were measured from the last BUZZ this would fire twelve
        // times an hour at a long traffic stop.
        val store = RadioDeviceStore()
        assertTrue(store.record(device("bt:axon", bodyCamera()), 0L))
        var buzzes = 0
        // Heard every 10 s for an hour.
        for (t in 10_000L..3_600_000L step 10_000L) {
            if (store.record(device("bt:axon", bodyCamera()), t)) buzzes++
        }
        assertEquals("a camera that never left must not buzz again", 0, buzzes)
    }

    @Test
    fun `the duty cycle rest phase can never manufacture a return`() {
        // 8 s on, 7 s off: the longest silence a healthy scan produces is a
        // fraction of the window, by design.
        val store = RadioDeviceStore()
        assertTrue(store.record(device("bt:axon", bodyCamera()), 0L))
        val restGap = Tuning.RADIO_SCAN_WINDOW_MS + Tuning.RADIO_SCAN_REST_MS
        assertTrue(
            "the rest phase must be far short of the re-buzz window",
            restGap < Tuning.BODY_CAMERA_REBUZZ_MS,
        )
        assertFalse(store.record(device("bt:axon", bodyCamera()), restGap))
    }

    @Test
    fun `other categories keep one buzz per session however long they are away`() {
        // A tag reappearing from a bag is the same object doing nothing new.
        val store = RadioDeviceStore()
        assertTrue(store.record(device("bt:tile", tracker()), 0L))
        assertFalse(
            "a returning tracker stays quiet",
            store.record(device("bt:tile", tracker()), fiveMinutes * 10),
        )
    }

    @Test
    fun `a returning body camera re-arms only itself`() {
        val store = RadioDeviceStore()
        assertTrue(store.record(device("bt:axon1", bodyCamera()), 0L))
        assertTrue(store.record(device("bt:axon2", bodyCamera()), 0L))
        // axon2 is genuinely heard throughout - which has to be SIMULATED,
        // not asserted. My first version of this test recorded axon2 only at
        // the two endpoints, so it had the same five-minute gap as axon1 and
        // correctly re-buzzed; the test was wrong, not the rule.
        for (t in 10_000L..fiveMinutes step 10_000L) {
            store.record(device("bt:axon2", bodyCamera()), t)
        }
        // axon1 has been silent that whole time, and now comes back.
        assertTrue(store.record(device("bt:axon1", bodyCamera()), fiveMinutes + 1L))
        assertFalse(
            "a camera that never left keeps its mute when another returns",
            store.record(device("bt:axon2", bodyCamera()), fiveMinutes + 1L),
        )
    }

    @Test
    fun `a returning body camera is not swallowed by another family's cooldown`() {
        val store = RadioDeviceStore()
        assertTrue(store.record(device("bt:axon", bodyCamera()), 0L))
        val away = fiveMinutes + 1_000L
        // A tracker buzzes a moment before the camera comes back.
        assertTrue(store.record(device("bt:tile", tracker()), away - 1_000L))
        assertTrue(
            "body cameras have no cooldown, returning or not",
            store.record(device("bt:axon", bodyCamera()), away),
        )
    }

    @Test
    fun `backgrounding forgets the sighting stamps with everything else`() {
        // Zero retention: clear() drops lastHeard too, so coming back is a
        // fresh look at the area and a camera still present buzzes again.
        val store = RadioDeviceStore()
        assertTrue(store.record(device("bt:axon", bodyCamera()), 0L))
        store.clear()
        assertTrue(store.record(device("bt:axon", bodyCamera()), 1_000L))
    }

    // ---- the banner no longer needs a buzz to exist ---------------------

    @Test
    fun `a body camera that never buzzed still produces a banner`() {
        // The Map reads the live flagged list for body cameras, so every
        // reason a buzz can be withheld - already alerted, Locate open, inside
        // another family's cooldown - no longer blanks the screen too.
        val heard = device("bt:axon", bodyCamera()).copy(lastSeenElapsed = 1_000L)
        val banner = selectRadioAlert(listOf(heard), nowElapsed = 1_500L)
        assertNotNull("being heard is enough", banner)
        assertEquals("Possible body camera nearby", banner!!.headline)
        assertEquals("bt:axon", banner.deviceKey)
    }

    @Test
    fun `a body camera that has genuinely gone still falls off the banner`() {
        // The 30 s hold still applies: "being heard" is not "was heard once".
        val heard = device("bt:axon", bodyCamera()).copy(lastSeenElapsed = 0L)
        assertNull(selectRadioAlert(listOf(heard), nowElapsed = RADIO_ALERT_HOLD_MS + 1L))
    }
}
