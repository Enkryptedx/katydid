package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Item 1: makers that own a 28- or 36-bit block must be matched on their whole
 * block, and never on the 24 bits above it - that part belongs to IEEE and is
 * shared with thousands of other firms.
 */
class LongerAddressesTest {

    @Test
    fun `the container list is generated from the registries and covers the known blocks`() {
        val containers = SignatureTables.CONTAINER_PREFIXES
        assertTrue("expected hundreds of containers, got ${containers.size}", containers.size > 400)
        // Every block the new gear sits inside.
        for (block in listOf("70B3D5", "8C1F64", "3873EA", "1C8259", "58E876", "5C6CBB", "E41E0A")) {
            assertTrue(block, block in containers)
        }
        // All six hex digits, upper case.
        assertTrue(containers.all { Regex("^[0-9A-F]{6}$").matches(it) })
    }

    @Test
    fun `a container is never named as the maker of anything`() {
        // 70:B3:D5 covers over four thousand companies and MA-L calls it only
        // "IEEE Registration Authority". Six digits of it must say nothing.
        for (bssid in listOf("70:B3:D5:00:00:01", "8C:1F:64:00:00:02", "5C:6C:BB:00:00:03")) {
            val match = Signatures.matchWifi(ssid = null, bssid = bssid)
            if (match != null) {
                assertFalse(match.evidence, match.evidence.contains("IEEE Registration Authority"))
                assertFalse(match.label, match.label.contains("IEEE Registration"))
            }
        }
    }

    @Test
    fun `an ordinary 24-bit vendor still matches on six digits`() {
        // A plain MA-L assignment is unaffected by any of this.
        val vendor = WifiOuiTable.BY_PREFIX.keys.firstOrNull { it !in SignatureTables.CONTAINER_PREFIXES }
        assertTrue("the generic table should hold at least one plain MA-L prefix", vendor != null)
        val bssid = vendor!!.chunked(2).joinToString(":") + ":11:22:33"
        assertTrue(Signatures.matchWifi(ssid = null, bssid = bssid) != null)
    }

    @Test
    fun `addresses are read the same however they are written`() {
        val source = File("src/main/java/com/katydid/app/Signatures.kt").readText()
        // One normaliser, used by both transports.
        assertTrue(source.contains("private fun hexOf(address: String?)"))
        assertTrue(source.contains("""?.replace("-", "")"""))
        assertTrue(source.contains("val hex = hexOf(address) ?: return null"))
        assertTrue(source.contains("val hex = hexOf(bssid)"))
        // Longest first, and only these three lengths.
        assertTrue(source.contains("private val PREFIX_LENGTHS = intArrayOf(9, 7, 6)"))
        // The generic table refuses containers.
        assertTrue(source.contains("prefix !in SignatureTables.CONTAINER_PREFIXES"))
    }

    @Test
    fun `nonsense in, nothing out`() {
        assertNull(Signatures.matchWifi(ssid = null, bssid = null))
        assertNull(Signatures.matchWifi(ssid = null, bssid = "zz:zz:zz:zz:zz:zz"))
        assertNull(Signatures.matchWifi(ssid = null, bssid = "70:B3"))
    }

    @Test
    fun `the build tool reads all three IEEE registries and the SIG list`() {
        val tool = File("../tools/build-signature-tables/build_signature_tables.py").readText()
        assertTrue(tool.contains("oui28/mam.csv"))
        assertTrue(tool.contains("oui36/oui36.csv"))
        assertTrue(tool.contains("standards-oui.ieee.org/oui/oui.csv"))
        assertTrue(tool.contains("company_identifiers.yaml"))
        assertTrue(tool.contains("def container_prefixes()"))
        // And it is still not taking anything from a GPL project.
        assertTrue(tool.contains("Nothing here is derived from RF Sentinel"))
    }

    @Test
    fun `the generated table says where it came from`() {
        val generated = File("src/main/java/com/katydid/app/SignatureTables.kt").readText()
        assertTrue(generated.contains("GENERATED DATA"))
        assertTrue(generated.contains("CONTAINER_PREFIXES"))
        assertEquals(0, Regex("""clear""", RegexOption.IGNORE_CASE).findAll(
            generated.lines().filter { it.trimStart().startsWith("\"") }.joinToString("\n"),
        ).count())
    }
}
