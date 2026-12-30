package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The Deep scan's buzz.
 *
 * A Deep scan used to list its matches in silence, so the one buzz a person
 * most wants in a pocket could never play at all: the live LE scan cannot hear
 * a Classic serial module, and the Deep scan never asked for a buzz.
 */
class DeepScanBuzzTest {

    private val deepScan = File("src/main/java/com/katydid/app/DeepScan.kt").readText()
    private val main = File("src/main/java/com/katydid/app/MainActivity.kt").readText()

    @Test
    fun `the skimmer buzz is labelled for where it can actually come from`() {
        assertEquals("Card skimmer (Deep scan)", BuzzPattern.CARD_SKIMMER.label)
        // The list in Settings is the only place a pattern's label is read.
        val settings = File("src/main/java/com/katydid/app/SettingsScreen.kt").readText()
        assertTrue(settings.contains("pattern.label"))
    }

    @Test
    fun `there is a line to speak, and a pattern to play`() {
        assertNotNull(SpokenAlerts.lineFor(BuzzPattern.CARD_SKIMMER))
        assertEquals("Possible card skimmer nearby", SpokenAlerts.lineFor(BuzzPattern.CARD_SKIMMER))
        assertTrue(BuzzPattern.CARD_SKIMMER.timings.isNotEmpty())
    }

    @Test
    fun `the first match raises it, once per inquiry`() {
        assertTrue(deepScan.contains("onFirstMatch: () -> Unit = {}"))
        assertTrue(deepScan.contains("if (device.match != null && !buzzed[0])"))
        assertTrue(deepScan.contains("buzzed[0] = true"))
        // Reset per run, so a second scan buzzes again.
        assertTrue(deepScan.contains("buzzed[0] = false"))
        val reset = deepScan.indexOf("buzzed[0] = false")
        val start = deepScan.indexOf("state.status = DeepScanStatus.RUNNING")
        assertTrue("reset must happen before the run starts", reset in 1 until start)
    }

    @Test
    fun `a device with no match never raises it`() {
        // The guard is on the match, not merely on being the first device.
        val guard = deepScan.substringAfter("if (seen.add(device.address)) {").take(200)
        assertTrue(guard.contains("device.match != null"))
    }

    @Test
    fun `the caller buzzes then speaks, by the same gate as every other alert`() {
        val block = main.substringAfter("onFirstMatch = {").substringBefore("},")
        assertTrue(block.contains("Haptics.play(vibrator, BuzzPattern.CARD_SKIMMER)"))
        assertTrue(block.contains("SpokenAlerts.maySpeak("))
        assertTrue(block.contains("enabled = settings.speakAlerts"))
        assertTrue(block.contains("hasOfflineVoice = voice.hasOfflineVoice"))
        assertTrue(block.contains("silentOrDoNotDisturb = voice.silentOrDoNotDisturb()"))
        assertTrue(block.contains("lastSpokenMs = lastSpokenMs"))
        assertTrue(block.contains("SpokenAlerts.lineFor(BuzzPattern.CARD_SKIMMER)"))
        // Buzz before speech, as everywhere else.
        assertTrue(block.indexOf("Haptics.play") < block.indexOf("maySpeak"))
    }

    @Test
    fun `speech still obeys the voice switch being off`() {
        assertTrue(
            !SpokenAlerts.maySpeak(
                enabled = false, hasOfflineVoice = true, silentOrDoNotDisturb = false,
                locateOpen = false, buzzed = true, nowMs = 1_000L, lastSpokenMs = null,
            ),
        )
        assertTrue(
            SpokenAlerts.maySpeak(
                enabled = true, hasOfflineVoice = true, silentOrDoNotDisturb = false,
                locateOpen = false, buzzed = true, nowMs = 1_000L, lastSpokenMs = null,
            ),
        )
    }
}
