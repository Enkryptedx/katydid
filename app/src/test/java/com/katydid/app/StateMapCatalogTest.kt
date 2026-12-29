package com.katydid.app

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * The map list the app ships: every state listed, the published ones carrying
 * a fingerprint that matches the build tool's record byte for byte.
 */
@RunWith(RobolectricTestRunner::class)
class StateMapCatalogTest {

    @Test
    fun `all fifty states and DC are listed, once each`() {
        assertEquals(51, StateMapCatalog.allStates.size)
        assertEquals(51, StateMapCatalog.allStates.map { it.first }.toSet().size)
        assertTrue(StateMapCatalog.allStates.any { it.first == "DC" })
        assertTrue(StateMapCatalog.allStates.all { it.first.length == 2 && it.first == it.first.uppercase() })
    }

    @Test
    fun `every published entry is a listed state with a complete fingerprint`() {
        val codes = StateMapCatalog.allStates.map { it.first }.toSet()
        for (entry in StateMapCatalog.available) {
            assertTrue(entry.code, entry.code in codes)
            assertTrue(entry.sha256, Regex("^[0-9a-f]{64}$").matches(entry.sha256))
            assertTrue(entry.sizeBytes > 1_000_000L)
            assertTrue(entry.url, entry.url.startsWith("https://github.com/Enkryptedx/katydid/releases/download/"))
            assertTrue(entry.url, entry.url.endsWith("katydid-${entry.code}-z14-${entry.versionDate}.pmtiles"))
            assertEquals(8, entry.versionDate.length)
            // Versioned names: a newer download lands beside the old one.
            assertEquals("${entry.code}-${entry.versionDate}.pmtiles", entry.fileName)
            assertEquals("${entry.code}-${entry.versionDate}.pmtiles.part", entry.partFileName)
        }
        assertEquals(StateMapCatalog.available.size, StateMapCatalog.available.map { it.code }.toSet().size)
    }

    @Test
    fun `every published state matches its build record`() {
        assertEquals(51, StateMapCatalog.available.size)
        for (code in StateMapCatalog.available.map { it.code }) {
            val entry = StateMapCatalog.entry(code) ?: error("$code missing")
            val record = JSONObject(File("../tools/build-state-maps/records/$code.json").readText())
            assertEquals(record.getLong("bytes"), entry.sizeBytes)
            assertEquals(record.getString("sha256"), entry.sha256)
            assertEquals(record.getString("protomaps_build"), entry.versionDate)
            assertEquals(record.getInt("maxzoom"), entry.maxZoom)
            assertTrue(entry.url.endsWith("/" + record.getString("file")))
        }
        // All 51 are published now; a code that is not a state still is not.
        assertTrue(StateMapCatalog.isAvailable("KY"))
        assertTrue(StateMapCatalog.isAvailable("TX"))
        assertFalse(StateMapCatalog.isAvailable("ZZ"))
        assertNull(StateMapCatalog.entry("ZZ"))
    }

    @Test
    fun `the build tool and the app agree on the state list`() {
        val script = File("../tools/build-state-maps/build_state_map.py").readText()
        val fromTool = Regex("\"([A-Z]{2})\": \"([^\"]+)\"").findAll(script)
            .map { it.groupValues[1] to it.groupValues[2] }
            .toList()
        assertEquals(StateMapCatalog.allStates, fromTool)
    }

    @Test
    fun `labels read as people say them`() {
        assertEquals("105.7 MB", StateMapCatalog.sizeLabel(105_729_755L))
        assertEquals("137.7 MB", StateMapCatalog.sizeLabel(137_703_050L))
        assertEquals("1.20 GB", StateMapCatalog.sizeLabel(1_200_000_000L))
        assertEquals("2026-12-28", StateMapCatalog.versionLabel("20261228"))
    }
}
