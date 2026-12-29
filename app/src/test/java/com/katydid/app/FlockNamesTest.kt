package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Item 3, the part I left out first time: Flock Safety's own names.
 *
 * A name is typed by whoever set the device up, so both of these are weak
 * however exact the spelling - but they are checked before the generic maker
 * table, or a Flock camera with an ordinary WiFi chip gets called a
 * smart-home device and the useful answer is buried.
 */
class FlockNamesTest {

    private val label = "Possible plate reader (Flock Safety)"

    private fun wifi(ssid: String?, bssid: String? = null) = Signatures.matchWifi(ssid, bssid)
    private fun btName(name: String) =
        Signatures.matchBluetooth(record = null, advertisedName = name, address = null)

    @Test
    fun `the WiFi names Flock uses`() {
        for (ssid in listOf("Flock", "flock", "FLOCK", "Flock-1234", "flock-abc", "FLOCK-99")) {
            val match = wifi(ssid) ?: error("$ssid matched nothing")
            assertEquals(ssid, label, match.label)
            assertEquals(ssid, SignatureCategory.PLATE_READER, match.category)
            assertEquals(ssid, ConfidenceTier.WEAK, match.tier)
            assertTrue(ssid, match.bestEffort)
        }
    }

    @Test
    fun `somebody else's network is not a plate reader`() {
        for (ssid in listOf("Flocknet", "The Flock", "Flock of Seagulls", "Flocking", "MyFlock", "Flock Safety Guest")) {
            assertTrue("$ssid wrongly matched", wifi(ssid)?.label != label)
        }
    }

    @Test
    fun `the battery pack's Bluetooth name, exactly`() {
        val match = btName("FS Ext Battery") ?: error("matched nothing")
        assertEquals(label, match.label)
        assertEquals(SignatureCategory.PLATE_READER, match.category)
        assertEquals(ConfidenceTier.WEAK, match.tier)
        assertTrue(match.bestEffort)
        // Never buzzes.
        assertTrue(match.category?.alerts != true)
        // Anything else is not it.
        for (other in listOf("FS Ext Batt", "fs ext battery", "FS Ext Battery 2", "Ext Battery")) {
            assertTrue(other, btName(other)?.label != label)
        }
    }

    @Test
    fun `the name is checked before the generic maker table`() {
        // A prefix the generic vendor table knows, which would otherwise be
        // reported as a camera or smart-home device.
        val generic = WifiOuiTable.BY_PREFIX.keys.first { it !in SignatureTables.CONTAINER_PREFIXES }
        val bssid = generic.chunked(2).joinToString(":") + ":11:22:33"
        // Without the name it is whatever the maker table says.
        val plain = wifi(null, bssid)
        assertTrue("the fixture prefix should match the generic table", plain != null)
        assertTrue(plain!!.label, plain.label != label)
        // With the name, the plate reader wins.
        assertEquals(label, wifi("Flock", bssid)?.label)
        assertEquals(label, wifi("Flock-7", bssid)?.label)
    }

    @Test
    fun `both cards say a name can be typed by anyone`() {
        assertTrue(wifi("Flock")!!.evidence.contains("can be typed by anyone"))
        assertTrue(btName("FS Ext Battery")!!.evidence.contains("can be typed by anyone"))
        // And neither says "clear".
        assertTrue(!wifi("Flock")!!.evidence.contains("clear", true))
        assertTrue(!btName("FS Ext Battery")!!.evidence.contains("clear", true))
    }

    @Test
    fun `nothing is said about a nameless network`() {
        assertNull(wifi(null))
        assertNull(wifi(""))
        assertNull(wifi("   "))
    }

    @Test
    fun `the new cards use American words`() {
        val source = java.io.File("src/main/java/com/katydid/app/Signatures.kt").readText() +
            java.io.File("src/main/java/com/katydid/app/SignatureCategory.kt").readText()
        for (british in listOf("car park", "refuse truck", "number plate", "number-plate", "taxi fleet", "shop back room", "building site")) {
            assertTrue("still says \"$british\"", !source.contains(british, ignoreCase = true))
        }
        for (american in listOf("parking lot", "garbage trucks", "license plate", "cab fleets", "stores", "construction sites")) {
            assertTrue("missing \"$american\"", source.contains(american))
        }
    }
}
