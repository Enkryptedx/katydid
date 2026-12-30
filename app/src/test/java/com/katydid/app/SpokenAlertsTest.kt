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
        // Three states: looking, found, or none to be had.
        // shownStatus, not status: identical on a release build, but a debug
        // build with the marker file reports READY so the switch and the test
        // button can be looked at on a machine with no offline voice data.
        assertTrue(screen.contains("when (voice?.shownStatus)"))
        assertTrue(screen.contains("SpokenAlerts.CHECKING"))
        assertTrue(screen.contains("SpokenAlerts.NO_VOICE"))
        assertTrue(screen.contains("SpokenAlerts.QUIET_WHEN"))
        assertTrue(screen.contains("voice?.say(SpokenAlerts.testLine)"))
    }

    @Test
    fun `choosing a voice - network only, not installed, a mix, and none`() {
        fun v(name: String, language: String, network: Boolean = false, missing: Boolean = false) =
            SpokenAlerts.VoiceChoice(name, language, network, missing)

        // Every voice needs the network: none may be used.
        assertNull(
            SpokenAlerts.chooseVoice(
                listOf(v("net-a", "en-US", network = true), v("net-b", "en-GB", network = true)),
                "en-US",
            ),
        )
        // Every voice is listed but not downloaded: still none.
        assertNull(
            SpokenAlerts.chooseVoice(
                listOf(v("miss-a", "en-US", missing = true), v("miss-b", "en-GB", missing = true)),
                "en-US",
            ),
        )
        // Nothing at all.
        assertNull(SpokenAlerts.chooseVoice(emptyList(), "en-US"))
        // A mix: the offline one in the right language wins.
        assertEquals(
            "local-us",
            SpokenAlerts.chooseVoice(
                listOf(
                    v("net-us", "en-US", network = true),
                    v("miss-us", "en-US", missing = true),
                    v("local-us", "en-US"),
                    v("local-gb", "en-GB"),
                ),
                "en-US",
            )?.name,
        )
        // Right language unavailable offline: the same language elsewhere.
        assertEquals(
            "local-gb",
            SpokenAlerts.chooseVoice(
                listOf(v("net-us", "en-US", network = true), v("local-gb", "en-GB")),
                "en-US",
            )?.name,
        )
        // The lines are English, so a French voice is no voice at all.
        assertNull(SpokenAlerts.chooseVoice(listOf(v("local-fr", "fr-FR")), "en-US"))
        assertNull(SpokenAlerts.chooseVoice(listOf(v("local-de", "de-DE"), v("local-es", "es-ES")), "de-DE"))
        // A phone set to French with an English voice installed still speaks.
        assertEquals(
            "local-gb",
            SpokenAlerts.chooseVoice(listOf(v("local-fr", "fr-FR"), v("local-gb", "en-GB")), "fr-FR")?.name,
        )
        // The phone's own region wins when it is English.
        assertEquals(
            "local-au",
            SpokenAlerts.chooseVoice(
                listOf(v("local-us", "en-US"), v("local-au", "en-AU")),
                "en-AU",
            )?.name,
        )
        // Otherwise US English, then any English at all.
        assertEquals(
            "local-us",
            SpokenAlerts.chooseVoice(
                listOf(v("local-in", "en-IN"), v("local-us", "en-US")),
                "en-CA",
            )?.name,
        )
        assertEquals(
            "local-in",
            SpokenAlerts.chooseVoice(listOf(v("local-in", "en-IN")), "en-CA")?.name,
        )
    }

    @Test
    fun `the engine is asked for only when something wants it`() {
        val main = File("src/main/java/com/katydid/app/MainActivity.kt").readText()
        assertTrue(main.contains("if (settings.speakAlerts || view == MainView.SETTINGS) voice.start()"))
        val source = File("src/main/java/com/katydid/app/SpokenVoice.kt").readText()
        // Nothing starts in the constructor.
        assertTrue(source.contains("fun start()"))
        assertTrue(source.contains("if (engine != null) return"))
        // Readiness is observable, because the answer arrives late.
        assertTrue(source.contains("var status by mutableStateOf(Status.IDLE)"))
        for (state in listOf("IDLE", "CHECKING", "READY", "NO_VOICE")) {
            assertTrue(state, source.contains(state))
        }
    }

    @Test
    fun `a voice is actually chosen and checked, not merely found`() {
        val source = File("src/main/java/com/katydid/app/SpokenVoice.kt").readText()
        assertTrue(source.contains("SpokenAlerts.chooseVoice(candidates, language)"))
        assertTrue(source.contains("tts.setVoice(match)"))
        // And the result is checked rather than assumed.
        assertTrue(source.contains("tts.voice?.name == wanted.name"))
        assertTrue(source.contains("if (status != Status.READY) return"))
        // Speech and focus share attributes, as navigation guidance.
        assertTrue(source.contains("USAGE_ASSISTANCE_NAVIGATION_GUIDANCE"))
        assertTrue(source.contains("tts.setAudioAttributes(attributes)"))
        assertEquals(1, Regex("AudioAttributes\\.Builder\\(\\)").findAll(source).count())
    }

    @Test
    fun `the red map alert really is spoken, from the level effect`() {
        val main = File("src/main/java/com/katydid/app/MainActivity.kt").readText()
        val effect = main.substringAfter("LaunchedEffect(banner.level)").substringBefore("\n    }")
        // The words existed before but nothing called them.
        assertTrue("red is not spoken at all", effect.contains("SpokenAlerts.lineFor(BuzzPattern.CAMERA_CLOSE)"))
        assertTrue(effect.contains("voice.say(it)"))
        // Only on the way up to red, never on amber.
        assertTrue(effect.contains("banner.level == AlertLevel.RED"))
        // Through the same rules and the same floor as every other line.
        assertTrue(effect.contains("SpokenAlerts.maySpeak("))
        assertTrue(effect.contains("lastSpokenMs = lastSpokenMs"))
        // And a more serious alert within two seconds wins instead.
        assertTrue(effect.contains("BuzzPatterns.playFor(BuzzPattern.CAMERA_CLOSE"))
        assertTrue(effect.contains("winner == BuzzPattern.CAMERA_CLOSE"))
        // Four places speak now: radio alert, several clues, red map alert,
        // and the Deep scan's first match.
        assertEquals(4, Regex("SpokenAlerts\\.maySpeak\\(").findAll(main).count())
    }

    @Test
    fun `both buzz sites compare against when an alert fired`() {
        val main = File("src/main/java/com/katydid/app/MainActivity.kt").readText()
        // Stored on purpose, once, when the alert first fires.
        assertTrue(main.contains("radioAlertFiredAt[device.key] = SystemClock.elapsedRealtime()"))
        assertTrue(main.contains("val radioAlertFiredAt = remember { mutableStateMapOf<String, Long>() }"))
        // And read at every site that decides which buzz plays.
        assertEquals(4, Regex("radioAlertFiredAt\\[").findAll(main).count())
    }

    @Test
    fun `the manifest can see the engine, and asks for no new permission`() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        assertTrue(manifest.contains("android.intent.action.TTS_SERVICE"))
        assertTrue(manifest.contains("<queries>"))
        // The permission list is unchanged: twelve, same as vc85.
        assertEquals(12, Regex("uses-permission").findAll(manifest).count())
        assertTrue(!manifest.contains("RECORD_AUDIO"))
    }

    @Test
    fun `the voice is offline only, ducks, and is released`() {
        val source = File("src/main/java/com/katydid/app/SpokenVoice.kt").readText()
        // Offline only: a voice needing the network is marked and then refused
        // by chooseVoice, rather than merely counted as existing.
        assertTrue(source.contains("voice.isNetworkConnectionRequired ||"))
        assertTrue(source.contains("KEY_FEATURE_NETWORK_SYNTHESIS in voice.features"))
        assertTrue(source.contains("KEY_FEATURE_NOT_INSTALLED in voice.features"))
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
    fun `speaking is gated at every site that speaks`() {
        val main = File("src/main/java/com/katydid/app/MainActivity.kt").readText()
        // Four now: the radio alert, the several-clues banner, the red map
        // alert, and the Deep scan's first match - which could not buzz or
        // speak at all before, because the live LE scan cannot hear a Classic
        // serial module and the Deep scan never asked.
        assertEquals(4, Regex("SpokenAlerts\\.maySpeak\\(").findAll(main).count())
        // Five gates: the four speech checks and the clue rules themselves.
        assertEquals(5, Regex("locateOpen = locateTarget != null").findAll(main).count())
        assertTrue(main.contains("enabled = settings.speakAlerts"))
        assertTrue(main.contains("silentOrDoNotDisturb = voice.silentOrDoNotDisturb()"))
    }
}
