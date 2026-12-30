package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** The debug feed can be told exactly what to present, and matches it for real. */
@RunWith(RobolectricTestRunner::class)
class DebugFeedScriptTest {

    private fun scripted(
        radio: String,
        address: String? = null,
        name: String? = null,
        companyId: Int? = null,
        startMs: Long = 0L,
        stopMs: Long? = null,
    ) = DebugFeed.Scripted(
        radio = radio,
        address = address,
        name = name,
        companyId = companyId,
        rssi = -55,
        startMs = startMs,
        stopMs = stopMs,
    )

    private fun feedOf(vararg devices: DebugFeed.Scripted) =
        DebugFeed(20, 30, 300, 0.0, 0.0, devices.toList())

    @Test
    fun `a device is present only inside its window`() {
        val device = scripted("wifi", startMs = 10_000, stopMs = 20_000)
        assertTrue(!device.presentAt(9_999))
        assertTrue(device.presentAt(10_000))
        assertTrue(device.presentAt(19_999))
        assertTrue(!device.presentAt(20_000))
        // No stop means it stays.
        assertTrue(scripted("wifi", startMs = 0, stopMs = null).presentAt(600_000))
    }

    @Test
    fun `chosen devices go through the real matcher`() {
        val router = SignatureTables.OUI_SIERRA_WIRELESS.first().chunked(2).joinToString(":") + ":11:22:33"
        val radio = SignatureTables.OUI_MOTOROLA_SOLUTIONS.first().chunked(2).joinToString(":") + ":44:55:66"
        val feed = feedOf(scripted("wifi", router), scripted("wifi", radio))
        val present = feed.scripted(nowElapsed = 1_000L, sinceStartMs = 0L)
        assertEquals(2, present.size)
        assertEquals(SignatureCategory.VEHICLE_ROUTER, present[0].match?.category)
        assertEquals(SignatureCategory.PUBLIC_SAFETY, present[1].match?.category)
        // The real maker is carried, not parsed from a label.
        assertTrue(present[0].match?.maker?.contains("Sierra") == true)
    }

    @Test
    fun `a company ID is matched from the same table the radio path uses`() {
        // Yardarm's holster sensor.
        val feed = feedOf(scripted("bluetooth", address = "00:11:22:33:44:55", companyId = 0x025F))
        val match = feed.scripted(1_000L, 0L).single().match
        assertEquals(SignatureCategory.HOLSTER_SENSOR, match?.category)
        assertEquals(Signatures.matchCompanyId(0x025F)?.label, match?.label)
    }

    @Test
    fun `a network name is matched too`() {
        val feed = feedOf(scripted("wifi", address = "AA:BB:CC:DD:EE:FF", name = "Flock-1234"))
        val match = feed.scripted(1_000L, 0L).single().match
        assertEquals("Possible plate reader (Flock Safety)", match?.label)
    }

    @Test
    fun `an unknown device simply matches nothing`() {
        val feed = feedOf(scripted("wifi", address = "02:00:00:00:00:01", name = "Someone's AP"))
        assertNull(feed.scripted(1_000L, 0L).single().match)
    }

    @Test
    fun `the scripted list silences the random crowd`() {
        val source = File("src/main/java/com/katydid/app/RadioScanning.kt").readText()
        assertTrue(source.contains("if (feed.devices.isNotEmpty())"))
        assertTrue(source.contains("feed.scripted(now, now - startedAt).forEach(onDevice)"))
        // Same callback as a real advertisement.
        assertTrue(source.contains("val onDevice: (DetectedDevice) -> Unit"))
    }

    @Test
    fun `release builds have no way in, and every buzz is logged in debug`() {
        val feed = File("src/main/java/com/katydid/app/DebugFeed.kt").readText()
        assertTrue(feed.contains("if (!BuildConfig.DEBUG) return null"))
        val haptics = File("src/main/java/com/katydid/app/Haptics.kt").readText()
        assertTrue(haptics.contains("""if (BuildConfig.DEBUG) android.util.Log.d(BUZZ_TAG, name)"""))
        // The map's own alerts are named the same way the Settings list names them.
        assertTrue(haptics.contains("AlertLevel.AMBER -> note(BuzzPattern.CAMERA_AHEAD.name)"))
        assertTrue(haptics.contains("AlertLevel.RED -> note(BuzzPattern.CAMERA_CLOSE.name)"))
    }

    @Test
    fun `the Following row re-reads when the switch changes`() {
        val main = File("src/main/java/com/katydid/app/MainActivity.kt").readText()
        val keys = main.substringAfter("val offlineFacts = remember(").substringBefore(") {")
        assertTrue("followingActive must be a key", keys.contains("followingActive"))
    }
}
