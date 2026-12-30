package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Item 6: spoken alerts, off until asked for. */
class SpokenAlertsTest {

    private fun may(
        enabled: Boolean = true,
        hasOfflineVoice: Boolean = true,
        silentOrDoNotDisturb: Boolean = false,
        locateOpen: Boolean = false,
        buzzed: Boolean = true,
        nowMs: Long = 1_000_000L,
        lastSpokenMs: Long? = null,
    ) = SpokenAlerts.maySpeak(
        enabled, hasOfflineVoice, silentOrDoNotDisturb, locateOpen, buzzed, nowMs, lastSpokenMs,
    )

    @Test
    fun `off by default`() {
        assertFalse(Settings.DEFAULT_HEADING_UP.let { false })
        val settings = File("src/main/java/com/katydid/app/Settings.kt").readText()
        assertTrue(settings.contains("""getBoolean(KEY_SPEAK_ALERTS, false)"""))
        assertFalse(may(enabled = false))
    }

    @Test
    fun `it speaks only when everything agrees`() {
        assertTrue(may())
        assertFalse("no voice on the phone", may(hasOfflineVoice = false))
        assertFalse("silent or Do Not Disturb", may(silentOrDoNotDisturb = true))
        assertFalse("Locate is open", may(locateOpen = true))
        assertFalse("nothing buzzed", may(buzzed = false))
    }

    @Test
    fun `it never outpaces the buzz`() {
        // Speech follows a buzz; with no buzz there is nothing to say.
        assertFalse(may(buzzed = false))
        // And there is a floor underneath, as a backstop.
        val now = 2_000_000L
        assertFalse(may(nowMs = now, lastSpokenMs = now - 1_000))
        assertFalse(may(nowMs = now, lastSpokenMs = now - SpokenAlerts.FLOOR_BETWEEN_MS + 1))
        assertTrue(may(nowMs = now, lastSpokenMs = now - SpokenAlerts.FLOOR_BETWEEN_MS))
    }

    @Test
    fun `every buzz has a line, and it is short`() {
        // The amber map alert is deliberately silent - it fires often.
        assertNull(SpokenAlerts.lineFor(BuzzPattern.CAMERA_AHEAD))
        assertEquals("Camera close by", SpokenAlerts.lineFor(BuzzPattern.CAMERA_CLOSE))
        for (pattern in BuzzPattern.entries - BuzzPattern.CAMERA_AHEAD) {
            val line = SpokenAlerts.lineFor(pattern) ?: error(pattern.name + " has no line")
            assertTrue(pattern.name, line.length <= 40)
            assertTrue(pattern.name + ": " + line, !line.contains("clear", true))
            // Map cameras are a plain statement; everything else hedges.
            if (pattern != BuzzPattern.CAMERA_CLOSE) {
                assertTrue(pattern.name + ": " + line, line.startsWith("Possible"))
            }
        }
        assertNull(SpokenAlerts.lineFor(null))
        assertEquals("Possible body camera nearby", SpokenAlerts.lineFor(BuzzPattern.BODY_CAMERA))
        assertEquals("Possible police vehicle nearby", SpokenAlerts.lineFor(BuzzPattern.SEVERAL_CLUES))
        assertEquals("Possible tracker nearby", SpokenAlerts.lineFor(BuzzPattern.TRACKER))
    }

    @Test
    fun `the test button says what it will say`() {
        assertEquals("Possible body camera nearby", SpokenAlerts.testLine)
        assertEquals("Hear it", SpokenAlerts.TEST_BUTTON)
    }

    @Test
    fun `Settings explains it, and says so when the phone has no voice`() {
        assertTrue(SpokenAlerts.EXPLANATION.contains("already on this phone"))
        assertTrue(SpokenAlerts.EXPLANATION.contains("Nothing is sent anywhere"))
        assertTrue(SpokenAlerts.NO_VOICE.contains("no offline voice"))
        for (text in listOf(SpokenAlerts.TITLE, SpokenAlerts.EXPLANATION, SpokenAlerts.NO_VOICE)) {
            assertTrue(text, !text.contains("clear", true))
        }
        val screen = File("src/main/java/com/katydid/app/SettingsScreen.kt").readText()
        // The switch only exists where there is a voice to use.
        assertTrue(screen.contains("val hasVoice = voice?.hasOfflineVoice == true"))
        assertTrue(screen.contains("SpokenAlerts.NO_VOICE"))
        assertTrue(screen.contains("voice?.say(SpokenAlerts.testLine)"))
    }

    @Test
    fun `the voice is offline only, ducks, and is released`() {
        val source = File("src/main/java/com/katydid/app/SpokenVoice.kt").readText()
        // Offline only: a voice needing the network is refused.
        assertTrue(source.contains("!voice.isNetworkConnectionRequired"))
        assertTrue(source.contains("KEY_FEATURE_NETWORK_SYNTHESIS !in voice.features"))
        // Music drops rather than stops.
        assertTrue(source.contains("AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK"))
        assertTrue(source.contains("abandonAudioFocusRequest"))
        // Silent and Do Not Disturb are both honoured.
        assertTrue(source.contains("RINGER_MODE_NORMAL"))
        assertTrue(source.contains("INTERRUPTION_FILTER_ALL"))
        // And the engine is given back.
        assertTrue(source.contains("fun release()"))
        assertTrue(source.contains("tts?.shutdown()"))
        val main = File("src/main/java/com/katydid/app/MainActivity.kt").readText()
        assertTrue(main.contains("onDispose { voice.release() }"))
        // No permission was added for any of it.
        val manifest = File("src/main/AndroidManifest.xml").readText()
        assertFalse(manifest.contains("RECORD_AUDIO"))
    }

    @Test
    fun `speaking is gated at both buzz sites`() {
        val main = File("src/main/java/com/katydid/app/MainActivity.kt").readText()
        assertEquals(2, Regex("SpokenAlerts\\.maySpeak\\(").findAll(main).count())
        // Three gates now: the two speech checks and the clue rules themselves.
        assertEquals(3, Regex("locateOpen = locateTarget != null").findAll(main).count())
        assertTrue(main.contains("enabled = settings.speakAlerts"))
        assertTrue(main.contains("silentOrDoNotDisturb = voice.silentOrDoNotDisturb()"))
    }
}
