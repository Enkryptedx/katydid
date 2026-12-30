package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Item 2: the body and in-car cameras, and the holster sensor.
 *
 * These call the matcher with real addresses rather than reading the source,
 * including the near misses that must stay unmatched.
 */
class NewGearThatBuzzesTest {

    private fun wifi(bssid: String) = Signatures.matchWifi(ssid = null, bssid = bssid)
    private fun bt(address: String) =
        Signatures.matchBluetooth(record = null, advertisedName = null, address = address)

    @Test
    fun `body and in-car camera makers match, on both radios`() {
        // Utility, Inc - two 24-bit blocks, and a public address on both radios.
        for (address in listOf("00:09:BC:11:22:33", "00:16:ED:44:55:66")) {
            val w = wifi(address)
            assertTrue(address, w?.label == "Possible body or in-car camera (Utility)")
            assertEquals(address, SignatureCategory.BODY_CAMERA, w?.category)
            assertTrue(address, bt(address)?.category == SignatureCategory.BODY_CAMERA)
        }
        // ICOP Digital.
        assertTrue(wifi("00:1B:BE:01:02:03")?.label == "Possible in-car camera (ICOP Digital)")
        assertTrue(bt("00:1B:BE:01:02:03")?.category == SignatureCategory.BODY_CAMERA)
    }

    @Test
    fun `VIEVU matches on WiFi, and on Bluetooth only when the platform vouches for the address`() {
        assertTrue(wifi("FC:01:9E:AA:BB:CC")?.label == "Possible body camera (VIEVU)")
        // FC has top bits 0b11, which is also how a static random BLE address
        // looks. Without the platform saying otherwise it is left alone: a
        // rotating phone address must never be called a body camera.
        assertNull(bt("FC:01:9E:AA:BB:CC"))
        // When the platform reports a public address, the prefix counts.
        assertEquals(
            SignatureCategory.BODY_CAMERA,
            Signatures.matchBluetooth(
                record = null, advertisedName = null, address = "FC:01:9E:AA:BB:CC",
                addressKind = Signatures.BluetoothAddressKind.PUBLIC,
            )?.category,
        )
    }

    @Test
    fun `L-3 Mobile-Vision matches on its 28-bit block, and its neighbours do not`() {
        // 38:73:EA:0 is the whole assignment.
        val hit = wifi("38:73:EA:0A:BB:CC")
        assertEquals("Possible in-car camera (L-3 Mobile-Vision)", hit?.label)
        assertEquals(SignatureCategory.BODY_CAMERA, hit?.category)
        assertEquals(SignatureCategory.BODY_CAMERA, bt("38:73:EA:0F:00:01")?.category)
        // One hex digit along is a different company's block entirely.
        for (near in listOf("38:73:EA:1A:BB:CC", "38:73:EA:9A:BB:CC", "38:73:EA:FA:BB:CC")) {
            val miss = wifi(near)
            assertTrue("$near wrongly matched ${miss?.label}", miss?.label != "Possible in-car camera (L-3 Mobile-Vision)")
            assertTrue(near, bt(near)?.category != SignatureCategory.BODY_CAMERA)
        }
        // And the container above it names nobody.
        assertTrue("3873EA" in SignatureTables.CONTAINER_PREFIXES)
    }

    @Test
    fun `a random Bluetooth address never matches`() {
        for (random in listOf(
            "C0:09:BC:11:22:33",   // top bits 0b11, random static
            "40:09:BC:11:22:33",   // top bits 0b01, resolvable private
            "02:09:BC:11:22:33",   // locally administered
            "3A:73:EA:0A:BB:CC",   // locally administered, inside a real block
        )) {
            assertNull(random, bt(random))
            assertTrue(random, Signatures.isRandomBluetoothAddress(random))
        }
    }

    @Test
    fun `the holster sensor is its own family, and says what it cannot know`() {
        val category = SignatureCategory.HOLSTER_SENSOR
        assertEquals("Possible gun holster sensor", category.label)
        assertTrue("it is in the group that buzzes", category.alerts)
        assertTrue(SignatureTables.SIG_YARDARM.isNotEmpty())
        assertTrue(0x025F in SignatureTables.SIG_YARDARM.keys)
        assertTrue(SignatureTables.SIG_YARDARM[0x025F]!!.contains("Yardarm"))
        val source = java.io.File("src/main/java/com/katydid/app/Signatures.kt").readText()
        val block = source.substringAfter("SignatureTables.SIG_YARDARM").substringBefore("// ---- Public-safety")
        assertTrue("must not claim a weapon was drawn", block.contains("it does not mean a weapon has been drawn"))
        assertTrue(block.contains("names who registered it"))
    }

    @Test
    fun `every new card hedges, and none of them says clear`() {
        val labels = listOf(
            wifi("FC:01:9E:AA:BB:CC"), wifi("00:09:BC:11:22:33"),
            wifi("00:1B:BE:01:02:03"), wifi("38:73:EA:0A:BB:CC"),
        )
        for (match in labels) {
            assertTrue(match!!.label, match.label.startsWith("Possible"))
            assertTrue(match.label, match.bestEffort)
            assertFalse_(match.label.contains("clear", ignoreCase = true))
            assertFalse_(match.evidence.contains("clear", ignoreCase = true))
            // Plain words about what else it could be.
            assertTrue(match.evidence, match.evidence.contains("could") || match.evidence.contains("may be") || match.evidence.contains("likely"))
        }
    }

    private fun assertFalse_(condition: Boolean) = assertTrue(!condition)
}
