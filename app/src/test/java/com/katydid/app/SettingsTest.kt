package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Settings: defaults match today's behaviour, new things are off, the master
 * switch blocks every network path, units convert everywhere, and the About
 * line is only said because the inventory holds.
 */
class SettingsTest {

    private fun src(name: String) = File("src/main/java/com/katydid/app/$name").readText()

    @Test
    fun `defaults - today's behaviour kept, new things as specified`() {
        assertTrue(Settings.DEFAULT_AUTO_UPDATE_CAMERAS)   // the list refreshed itself before; still does
        assertFalse(Settings.DEFAULT_OFFLINE_ONLY)         // new, off
        assertTrue(Settings.DEFAULT_MAP_STYLE_NEW)         // item 3: new map is the normal map
        assertFalse(Settings.DEFAULT_METRIC)               // item 4: feet and miles
    }

    @Test
    fun `the master switch blocks everything, the feature switch only its own`() {
        assertTrue(Settings.networkAllowed(offlineOnly = false, featureSwitch = true))
        assertFalse(Settings.networkAllowed(offlineOnly = false, featureSwitch = false))
        assertFalse(Settings.networkAllowed(offlineOnly = true, featureSwitch = true))
        assertFalse(Settings.networkAllowed(offlineOnly = true, featureSwitch = false))
    }

    @Test
    fun `every network call site asks Settings first - the inventory`() {
        // The complete list of places that open a connection. If a fourth
        // appears, this test is where it must be added, with its gate.
        val callers = listOf("CameraData.kt", "StateMapDownloader.kt", "SaveAreaDownloader.kt")
        val all = File("src/main/java/com/katydid/app").listFiles()!!.filter { it.name.endsWith(".kt") }
        val opening = all.filter { it.readText().contains("openConnection()") }.map { it.name }.sorted()
        assertEquals(callers.sorted(), opening)
        // Each one is gated before the connection.
        val cam = src("CameraData.kt")
        assertTrue(cam.indexOf("Settings.mayAutoUpdateCameras(context)") < cam.indexOf("openConnection()"))
        assertTrue(cam.contains("Settings.mayConnectOnTap(context)"))
        val sm = src("StateMapDownloader.kt")
        assertTrue(sm.indexOf("if (offlineOnly())") < sm.indexOf("openConnection()"))
        val sa = src("SaveAreaDownloader.kt")
        assertTrue(sa.indexOf("if (offlineOnly()) return SaveResult.Failed(Settings.BLOCKED_BY_OFFLINE)") < sa.indexOf("openConnection()"))
        // Nothing else reaches the network: styles, fonts and sprites are assets; osmdroid has no downloader.
        for (style in listOf("style-app.json", "style-app-night.json")) {
            val j = File("src/main/assets/$style").readText()
            assertFalse(j.contains("http://") || j.contains("https://"))
        }
        assertTrue(src("MainActivity.kt").contains("setUseDataConnection(false)"))
        assertFalse(all.any { it.readText().contains("MapTileDownloader(") })
    }

    @Test
    fun `the About line is justified by the inventory and the words are exact`() {
        assertEquals("Your cameras, trackers and records stay on this phone.", SettingsWording.DATA_STAYS)
        assertEquals("Never use the internet", SettingsWording.OFFLINE_ONLY)
        assertTrue(SettingsWording.AUTO_UPDATE_LINE.contains("seven days"))
        assertTrue(SettingsWording.AUTO_UPDATE_LINE.contains("without a tap"))
        for (t in listOf(SettingsWording.OFFLINE_ONLY_LINE, SettingsWording.DATA_STAYS_LINE, SettingsWording.MAP_STYLE_LINE, SettingsWording.UNITS_LINE)) {
            assertFalse(t, t.lowercase().contains("clear"))
        }
        assertTrue(SettingsWording.CREDITS.any { it.first == "Camera data" && it.second.contains("OpenStreetMap") && it.second.contains("ODbL") })
        assertTrue(SettingsWording.CREDITS.any { it.first == "Fonts" && it.second.contains("Open Font License") })
        assertTrue(SettingsWording.CREDITS.any { it.second.contains("MapLibre") && it.second.contains("osmdroid") })
        assertEquals("Katydid 0.9.46 (build 80)", SettingsWording.versionLine("0.9.46", 80))
    }

    @Test
    fun `Back from Settings goes to the last tab and the tab is enabled everywhere`() {
        assertEquals(MainView.MAP, backTargetFrom(MainView.SETTINGS))
        for (f in listOf("MainActivity.kt", "NearbyDevicesScreen.kt", "FollowMeScreen.kt", "StateMapsScreen.kt", "SettingsScreen.kt")) {
            assertTrue(f, src(f).contains("katydidNavItems(settingsEnabled = true)"))
        }
        assertFalse(src("NearbyDevicesScreen.kt").contains("katydidNavItems()"))
    }

    @Test
    fun `the map style falls back for the session only and says why`() {
        val main = src("MainActivity.kt")
        assertTrue(main.contains("val newMapEnabled = settings.mapStyleNew && mapFellBack == null"))
        assertTrue(main.contains("mapFellBack = \"the memory guard released it\""))
        assertTrue(main.contains("mapFellBack = \"it failed to load\""))
        assertEquals(
            "Showing the old map for now because the new map failed to load. The new map returns next time Katydid opens.",
            MapStyleWording.fallbackLine("failed to load"),
        )
        // The fps/test readout is gone from the chrome.
        assertFalse(main.contains("newMapReadout = newMapReadout"))
    }
}

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
class UnitsTest {
    @Test
    fun `feet and miles by default, metres and kilometres on request`() {
        assertEquals("466 ft", Units.distance(142.0, metric = false))
        assertEquals("142 m", Units.distance(142.0, metric = true))
        assertEquals("0.8 mi", Units.distance(1300.0, metric = false))
        assertEquals("1.3 km", Units.distance(1300.0, metric = true))
        assertEquals("12 mi", Units.distance(19_000.0, metric = false))
        assertEquals("19 km", Units.distance(19_000.0, metric = true))
        assertEquals("466 ft from you", Units.fromYou(142.0, metric = false))
        assertEquals("131 ft", Units.height(40.0, metric = false))
        assertEquals("40 m", Units.height(40.0, metric = true))
        assertEquals("2 mi", Units.radius(3000.0, metric = false))
        assertEquals("3 km", Units.radius(3000.0, metric = true))
    }

    @Test
    fun `every printed distance goes through Units`() {
        val dir = File("src/main/java/com/katydid/app")
        val leaks = dir.listFiles()!!.filter { it.name.endsWith(".kt") && it.name != "Units.kt" }
            .flatMap { f -> f.readLines().mapIndexedNotNull { i, l -> if (Regex("""roundToInt\(\)\} m\b|%\.1f km|\} km\b""").containsMatchIn(l) && !l.trim().startsWith("//") && !l.trim().startsWith("*")) "${f.name}:${i + 1}: $l" else null } }
        assertTrue("distance strings outside Units:\n" + leaks.joinToString("\n"), leaks.isEmpty())
    }

    @Test
    fun `the alert banner and the drone card use the setting`() {
        Units.metric = false
        val loc = android.location.Location("t").apply { latitude = 38.0; longitude = -85.0; time = System.currentTimeMillis() }
        val index = CameraIndex(doubleArrayOf(38.0), doubleArrayOf(-85.0), arrayOf("ALPR"), byteArrayOf(0))
        val b = resolveBanner(loc, index, 142.0, false, null, 0L, fixAgeMs = 0L)
        assertTrue(b.headline, b.headline.contains("466 ft"))
        Units.metric = true
        val m = resolveBanner(loc, index, 142.0, false, null, 0L, fixAgeMs = 0L)
        assertTrue(m.headline, m.headline.contains("142 m"))
        Units.metric = Settings.DEFAULT_METRIC
    }
}
