package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Item 3: gear that is listed but never buzzes.
 *
 * Every assertion calls the matcher with a real address. Each maker is
 * checked on its own block and on the block one hex digit along, which
 * belongs to somebody else entirely.
 */
class QuietGearTest {

    private fun wifi(bssid: String) = Signatures.matchWifi(ssid = null, bssid = bssid)

    /** Bluetooth, with the platform vouching that the address is public. */
    private fun btPublic(address: String) = Signatures.matchBluetooth(
        record = null, advertisedName = null, address = address,
        addressKind = Signatures.BluetoothAddressKind.PUBLIC,
    )

    private fun hitsBoth(address: String, label: String) {
        assertEquals("WiFi $address", label, wifi(address)?.label)
        assertEquals("Bluetooth $address", label, btPublic(address)?.label)
    }

    private fun missesBoth(address: String, label: String) {
        assertTrue("WiFi $address wrongly matched", wifi(address)?.label != label)
        assertTrue("Bluetooth $address wrongly matched", btPublic(address)?.label != label)
    }

    @Test
    fun `Selex ES on its 36-bit blocks, and the block next door`() {
        hitsBoth("70:B3:D5:52:10:01", "Possible plate reader (ELSAG)")
        hitsBoth("70:B3:D5:52:1F:FF", "Possible plate reader (ELSAG)")
        hitsBoth("70:B3:D5:F5:E0:01", "Possible plate reader (ELSAG)")
        missesBoth("70:B3:D5:52:20:01", "Possible plate reader (ELSAG)")
        missesBoth("70:B3:D5:52:00:01", "Possible plate reader (ELSAG)")
        missesBoth("70:B3:D5:F5:F0:01", "Possible plate reader (ELSAG)")
    }

    @Test
    fun `Applied Concepts on its 28-bit block, and the block next door`() {
        hitsBoth("1C:82:59:D0:00:01", "Possible speed radar (Stalker)")
        hitsBoth("1C:82:59:DF:FF:FF", "Possible speed radar (Stalker)")
        missesBoth("1C:82:59:C0:00:01", "Possible speed radar (Stalker)")
        missesBoth("1C:82:59:E0:00:01", "Possible speed radar (Stalker)")
    }

    @Test
    fun `Tait on its 36-bit block, and the block next door`() {
        hitsBoth("8C:1F:64:A7:80:01", "Public-safety vendor gear (Tait)")
        hitsBoth("8C:1F:64:A7:8F:FF", "Public-safety vendor gear (Tait)")
        missesBoth("8C:1F:64:A7:90:01", "Public-safety vendor gear (Tait)")
        missesBoth("8C:1F:64:A7:70:01", "Public-safety vendor gear (Tait)")
        // Tait also owns a plain 24-bit block, which matches on six digits.
        hitsBoth("00:0D:CA:11:22:33", "Public-safety vendor gear (Tait)")
    }

    @Test
    fun `Kustom Signals, LVT and Safety Vision, each beside its neighbour`() {
        hitsBoth("58:E8:76:C0:00:01", "Possible speed radar (Kustom Signals)")
        missesBoth("58:E8:76:D0:00:01", "Possible speed radar (Kustom Signals)")
        missesBoth("58:E8:76:B0:00:01", "Possible speed radar (Kustom Signals)")

        hitsBoth("5C:6C:BB:50:00:01", "Possible surveillance trailer (LVT)")
        missesBoth("5C:6C:BB:60:00:01", "Possible surveillance trailer (LVT)")
        missesBoth("5C:6C:BB:40:00:01", "Possible surveillance trailer (LVT)")

        hitsBoth("E4:1E:0A:B0:00:01", "Possible vehicle or building video (Safety Vision)")
        missesBoth("E4:1E:0A:C0:00:01", "Possible vehicle or building video (Safety Vision)")
        missesBoth("E4:1E:0A:A0:00:01", "Possible vehicle or building video (Safety Vision)")
    }

    @Test
    fun `the containers above those blocks name nobody`() {
        for (container in listOf("70:B3:D5", "1C:82:59", "8C:1F:64", "58:E8:76", "5C:6C:BB", "E4:1E:0A")) {
            val hex = container.replace(":", "")
            assertTrue(hex, hex in SignatureTables.CONTAINER_PREFIXES)
            val match = wifi("$container:00:00:00")
            if (match != null) assertTrue(match.evidence, !match.evidence.contains("IEEE Registration Authority"))
        }
    }

    @Test
    fun `a random Bluetooth address never matches, whatever block it sits in`() {
        for (random in listOf(
            "70:B3:D5:52:10:01",   // resolvable-private bits, so left alone without a vouch
            "C2:82:59:D0:00:01",   // locally administered
            "4C:1F:64:A7:80:01",   // resolvable private
        )) {
            assertNull(random, Signatures.matchBluetooth(record = null, advertisedName = null, address = random))
        }
    }

    @Test
    fun `the whole quiet set is listed and silent`() {
        val quiet = listOf(
            "00:BF:15:11:22:33" to "Possible plate reader (Genetec)",
            "00:17:3D:11:22:33" to "Possible plate reader (Neology)",
            "B4:1E:52:11:22:33" to "Possible plate reader (Flock Safety)",
            "D4:11:D6:11:22:33" to "Possible gunshot sensor (ShotSpotter)",
            "6C:18:11:11:22:33" to "Possible speed radar (Decatur)",
            "00:17:C6:11:22:33" to "Possible fingerprint scanner (Cross Match)",
            "00:08:B8:11:22:33" to "Public-safety vendor gear (E.F. Johnson)",
            "00:E1:F8:11:22:33" to "Public-safety vendor gear (BK Technologies)",
            "00:22:AF:11:22:33" to "Possible vehicle or building video (Safety Vision)",
            "9C:83:BF:11:22:33" to "Possible vehicle or building video (Pro-Vision)",
            "D4:2D:C5:11:22:33" to "Possible vehicle or building video (i-PRO)",
            "00:30:44:11:22:33" to "Possible vehicle router (Cradlepoint)",
            "00:A0:D5:11:22:33" to "Possible vehicle router (Sierra Wireless)",
            "00:11:6E:11:22:33" to "Possible vehicle router (Peplink)",
            "A8:C0:EA:11:22:33" to "Possible vehicle router (Pepwave)",
            "00:1A:DD:11:22:33" to "Possible vehicle router (Pepwave)",
            "38:1D:14:11:22:33" to "Possible drone (Skydio)",
        )
        for ((address, label) in quiet) {
            val match = wifi(address) ?: error("$address matched nothing at all")
            assertEquals(address, label, match.label)
            // Never alerts, and never claims certainty.
            assertTrue("$address alerts", match.category?.alerts != true)
            assertTrue("$address is not hedged", match.bestEffort)
            assertTrue("$address says clear", !match.label.contains("clear", true))
            assertTrue("$address says clear", !match.evidence.contains("clear", true))
        }
    }

    @Test
    fun `the cards say what else it could be`() {
        val radar = wifi("1C:82:59:D0:00:01")!!.evidence
        assertTrue(radar, radar.contains("may well be a speed sign"))
        val flock = wifi("B4:1E:52:11:22:33")!!.evidence
        assertTrue(flock, flock.contains("the map of known cameras is the better guide"))
        val router = wifi("A8:C0:EA:11:22:33")!!.evidence
        assertTrue(router, router.contains("Ambulances, buses"))
        assertTrue(router, router.contains("Pepwave"))
        val prints = wifi("00:17:C6:11:22:33")!!.evidence
        assertTrue(prints, prints.contains("hospitals, banks"))
    }

    @Test
    fun `the new families are all silent`() {
        for (family in listOf(
            SignatureCategory.SPEED_RADAR, SignatureCategory.PLATE_READER,
            SignatureCategory.GUNSHOT_SENSOR, SignatureCategory.SURVEILLANCE_TRAILER,
            SignatureCategory.FINGERPRINT_SCANNER, SignatureCategory.FLEET_VIDEO,
            SignatureCategory.VEHICLE_ROUTER, SignatureCategory.DRONE_MAKER,
        )) {
            assertTrue(family.name, !family.alerts)
            assertTrue(family.label, family.label.startsWith("Possible"))
        }
    }
}
