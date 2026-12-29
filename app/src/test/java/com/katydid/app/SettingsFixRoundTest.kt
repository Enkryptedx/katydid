package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlinx.coroutines.launch

/** Fix round on settings: map start rule, wording, the live master switch, fallback row, readable map, spelling. */
class SettingsFixRoundTest {

    private fun src(name: String) = File("src/main/java/com/katydid/app/$name").readText()
    private fun st(hasFix: Boolean, centred: Boolean, moved: Boolean, pending: Boolean) =
        MapStartRule.State(hasFix = hasFix, centredOnce = centred, userMoved = moved, locatePending = pending)

    // ---- 1 ----
    @Test
    fun `cold start with a fix centres once at street zoom`() {
        assertEquals(MapStartRule.Action.CENTRE_ON_FIX, MapStartRule.onFix(st(true, false, false, false)))
        // ...and never again on later fixes.
        assertEquals(MapStartRule.Action.STAY, MapStartRule.onFix(st(true, true, false, false)))
    }

    @Test
    fun `a late fix still centres - unless the user panned first`() {
        assertEquals(MapStartRule.Action.STAY, MapStartRule.onFix(st(false, false, false, false)))      // no fix yet: nothing
        assertEquals(MapStartRule.Action.CENTRE_ON_FIX, MapStartRule.onFix(st(true, false, false, false))) // it arrives
        assertEquals(MapStartRule.Action.STAY, MapStartRule.onFix(st(true, false, true, false)))        // they moved first
    }

    @Test
    fun `Locate tapped before a fix is honoured when the fix arrives, even after a pan`() {
        assertEquals(MapStartRule.Action.CENTRE_ON_FIX, MapStartRule.onFix(st(true, false, true, true)))
        assertEquals(MapStartRule.Action.CENTRE_ON_FIX, MapStartRule.onFix(st(true, true, true, true)))
    }

    @Test
    fun `no permission - open where the map was left, else the US`() {
        val left = MapCameraPosition(38.2, -85.7, 15.0)
        assertEquals(left, MapStartRule.startPosition(handedOver = null, remembered = left))
        val handed = MapCameraPosition(39.0, -86.0, 12.0)
        assertEquals(handed, MapStartRule.startPosition(handedOver = handed, remembered = left))
        assertEquals(null, MapStartRule.startPosition(null, null))
        val nm = src("NewMapScreen.kt")
        assertTrue(nm.contains("MapStartRule.remembered(context)"))
        assertTrue(nm.contains("REASON_API_GESTURE"))
        assertTrue(nm.contains("LaunchedEffect(userLocation, libreMap, styleRef, follow.following, headingUp)"))
        assertTrue(nm.contains("startState = startState.copy(locatePending = true)"))
    }

    // ---- 2 ----
    @Test
    fun `privacy sentences are exact and the old ones are gone`() {
        assertTrue(SettingsWording.SAVE_AREA_LINE.endsWith("The map server can see your internet address and the area you asked for. A state map gives away less."))
        assertTrue(SettingsWording.STATE_MAPS_LINE.endsWith("GitHub can see your internet address and which state you downloaded."))
        assertTrue(SettingsWording.AUTO_UPDATE_LINE.endsWith("GitHub can see your internet address. The list is the same for everyone."))
        assertEquals("Your cameras, trackers and records stay on this phone.", SettingsWording.DATA_STAYS)
        assertEquals("Katydid never uploads them. A report leaves only if you share it.", SettingsWording.DATA_STAYS_LINE)
        val all = File("src/main/java/com/katydid/app").listFiles()!!.filter { it.name.endsWith(".kt") }.joinToString { it.readText() }
        assertFalse(all.contains("Your data stays on this phone"))
        assertFalse(all.contains("sends nothing about you"))
    }

    // ---- 3 ----
    @Test
    fun `the master switch is checked inside every download loop and cancels running jobs`() {
        assertTrue(src("StateMapDownloader.kt").contains("OfflineSwitch.checkInLoop()"))
        assertTrue(src("SaveAreaDownloader.kt").contains("OfflineSwitch.checkInLoop()"))
        assertTrue(src("CameraData.kt").contains("OfflineSwitch.checkInLoop()"))
        for (f in listOf("StateMapDownloader.kt", "OfflineMapPanel.kt", "CameraData.kt")) assertTrue(f, src(f).contains("OfflineSwitch.register("))
        val settings = src("Settings.kt")
        assertTrue(settings.contains("if (value) OfflineSwitch.cancelAll()"))
        // Flipping on throws inside a loop; off does not.
        OfflineSwitch.on = false; OfflineSwitch.checkInLoop()
        OfflineSwitch.on = true
        var threw = false
        try { OfflineSwitch.checkInLoop() } catch (e: OfflineSwitch.StoppedBySwitch) { threw = true }
        assertTrue(threw)
        OfflineSwitch.on = false
        assertEquals("Stopped: \u201cNever use the internet\u201d was turned on. What was saved is kept.", OfflineSwitch.STOPPED)
    }

    @Test
    fun `a registered job is cancelled by the switch and the queue empties`() = kotlinx.coroutines.runBlocking {
        val job = this.launch { kotlinx.coroutines.delay(60_000) }
        OfflineSwitch.register(job)
        OfflineSwitch.cancelAll()
        job.join()
        assertTrue(job.isCancelled)
        assertTrue(src("StateMapDownloader.kt").contains("if (OfflineSwitch.on) state.queue = emptyList()"))
    }

    // ---- 4 ----
    @Test
    fun `after a fallback Settings says so and New retries`() {
        assertEquals("Using the old map for now. Tap New to try the new map again.", SettingsWording.USING_OLD_FOR_NOW)
        val ss = src("SettingsScreen.kt")
        assertTrue(ss.contains("selected = if (settings.mapStyleNew && !mapFellBack) 0 else 1"))
        assertTrue(ss.contains("if (it == 0) onRetryNewMap()"))
        assertTrue(src("MainActivity.kt").contains("onRetryNewMap = { mapFellBack = null }"))
    }

    // ---- 5 ----
    @Test
    fun `labels draw above bubbles, counts keep a halo and commas`() {
        val sl = src("StateMapLayers.kt")
        assertTrue(sl.contains("""layer.id.endsWith("-road-label") || layer.id.endsWith("-place")"""))
        val nm = src("NewMapScreen.kt")
        assertEquals(3, Regex("textHaloColor").findAll(nm).count())
        assertEquals(3, Regex("NewMap\\.countText\\(").findAll(nm).count())
        assertTrue(nm.contains("""NumberFormatOption.locale(Expression.literal("en-US"))"""))
        assertEquals("148,984 plate readers", "${"%,d".format(148984)} plate readers")
        assertTrue(src("MainActivity.kt").contains("""label = "${"$"}{"%,d".format(count)} ${"$"}{kind.countLabel(count)}""""))
    }

    // ---- 6 ----
    @Test
    fun `American spelling in everything a person can see`() {
        val british = Regex("""metre|kilometre|centre|colour|neighbour|recognise|favourite|grey\b""")
        val leaks = File("src/main/java/com/katydid/app").listFiles()!!.filter { it.name.endsWith(".kt") }
            .flatMap { f -> f.readLines().mapIndexedNotNull { i, l ->
                val strings = Regex("\"(?:[^\"\\\\]|\\\\.)*\"").findAll(l).map { it.value }.toList()
                if (strings.any { british.containsMatchIn(it) }) "${f.name}:${i + 1}: $l" else null
            } }
        assertTrue("British spellings in strings:\n" + leaks.joinToString("\n"), leaks.isEmpty())
        assertEquals("Meters and kilometers", Units.LABEL_METRIC)
    }
}
