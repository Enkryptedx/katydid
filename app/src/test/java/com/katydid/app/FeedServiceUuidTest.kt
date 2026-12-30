package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A tracker can only be scripted through a service UUID. */
@RunWith(RobolectricTestRunner::class)
class FeedServiceUuidTest {

    private fun feedWith(vararg uuids: String, companyId: Int? = null, name: String? = null) =
        DebugFeed(
            20, 30, 300, 0.0, 0.0,
            listOf(
                DebugFeed.Scripted(
                    radio = "bluetooth", address = "11:22:33:44:55:77", name = name,
                    companyId = companyId, serviceUuids = uuids.toList(),
                    rssi = -54, startMs = 0L, stopMs = null,
                ),
            ),
        )

    private fun matchOf(vararg uuids: String) =
        feedWith(*uuids).scripted(1_000L, 0L).single().match

    @Test
    fun `Tile matches, short and in full`() {
        assertEquals(SignatureCategory.TRACKER, matchOf("feed")?.category)
        assertEquals(
            SignatureCategory.TRACKER,
            matchOf("0000feed-0000-1000-8000-00805f9b34fb")?.category,
        )
        assertEquals(SignatureCategory.TRACKER, matchOf("FEEC")?.category)
    }

    @Test
    fun `Samsung SmartTag matches`() {
        assertEquals(SignatureCategory.TRACKER, matchOf("fd5a")?.category)
    }

    @Test
    fun `Chipolo matches`() {
        assertEquals(SignatureCategory.TRACKER, matchOf("fe33")?.category)
    }

    @Test
    fun `an unknown UUID matches nothing`() {
        assertNull(matchOf("abcd"))
        assertNull(matchOf("0000abcd-0000-1000-8000-00805f9b34fb"))
        // A non-Bluetooth-base 128-bit UUID is not a 16-bit short at all.
        assertNull(matchOf("12345678-1234-1234-1234-123456789abc"))
    }

    @Test
    fun `it reads the same table the live scan reads`() {
        // Not a copy: the feed calls into Signatures, which owns SERVICE_UUIDS.
        val feed = java.io.File("src/main/java/com/katydid/app/DebugFeed.kt").readText()
        assertTrue(feed.contains("Signatures.matchServiceUuid(it)"))
        assertTrue("the table must not be duplicated", !feed.contains("SERVICE_UUIDS"))
        assertNotNull(Signatures.matchServiceUuid("feed"))
    }

    @Test
    fun `company data still wins over a service UUID, as in the real scan`() {
        // Axon body camera company id, with a Tile UUID also present.
        val m = feedWith("feed", companyId = 0x025F).scripted(1_000L, 0L).single().match
        assertEquals(SignatureCategory.HOLSTER_SENSOR, m?.category)
    }

    @Test
    fun `the order is company, uuid, address, then name`() {
        val feed = java.io.File("src/main/java/com/katydid/app/DebugFeed.kt").readText()
        val block = feed.substringAfter("val match = if (wifi)").substringBefore("DetectedDevice(")
        val c = block.indexOf("matchCompanyId")
        val u = block.indexOf("matchServiceUuid")
        val b = block.indexOf("matchBluetooth")
        assertTrue("company before uuid", c in 0 until u)
        assertTrue("uuid before address/name", u in 0 until b)
    }
}
