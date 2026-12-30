package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The debug-only way to look at the voice section's READY branch. */
class DebugVoiceReadyTest {

    @Test
    fun `the debug build can force it, the release build cannot`() {
        val debug = File("../app/src/debug/java/com/katydid/app/DebugVoiceReady.kt")
            .takeIf { it.exists() }
            ?: File("src/debug/java/com/katydid/app/DebugVoiceReady.kt")
        val release = File("src/release/java/com/katydid/app/DebugVoiceReady.kt")
        assertTrue("debug variant must exist", debug.exists())
        assertTrue("release variant must exist", release.exists())
        assertTrue(debug.readText().contains("const val AVAILABLE = true"))
        assertTrue(release.readText().contains("const val AVAILABLE = false"))
        // The release twin reads nothing at all.
        val rel = release.readText()
        assertTrue(rel.contains("fun forced(context: Context): Boolean = false"))
        assertTrue("release must not touch the filesystem", !rel.contains("File("))
    }

    @Test
    fun `it is a separate source file, not a BuildConfig guard`() {
        val voice = File("src/main/java/com/katydid/app/SpokenVoice.kt").readText()
        assertTrue(voice.contains("DebugVoiceReady.forced(appContext)"))
        // Not gated on a constant someone could edit.
        val shown = voice.substringAfter("val shownStatus").substringBefore("\n\n")
        assertTrue(!shown.contains("BuildConfig"))
    }

    @Test
    fun `the real status is untouched, so speaking still needs a real voice`() {
        val voice = File("src/main/java/com/katydid/app/SpokenVoice.kt").readText()
        // hasOfflineVoice - the gate maySpeak uses - reads status, never shownStatus.
        assertTrue(voice.contains("val hasOfflineVoice: Boolean get() = status == Status.READY"))
        assertEquals(1, Regex("""shownStatus""").findAll(
            File("src/main/java/com/katydid/app/SettingsScreen.kt").readText(),
        ).count())
    }
}
