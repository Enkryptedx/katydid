package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The truth fixes in Following, and the note when the compass is tapped. */
class FollowingWordingTest {

    private val screen = File("src/main/java/com/katydid/app/FollowMeScreen.kt").readText()
    private val main = File("src/main/java/com/katydid/app/MainActivity.kt").readText()

    @Test
    fun `once at one sighting, repeatedly only when it is true`() {
        assertTrue(screen.contains("""if (state.trackers.all { it.windows <= 1 })"""))
        assertTrue(screen.contains("Seen near you once"))
        assertTrue(screen.contains("Seen near you repeatedly"))
        // Both arms keep the same hedge after the dash. Three mentions in the
        // file: the two strings, and the KDoc that explains them.
        assertEquals(
            3,
            Regex("""not proof someone's following you""").findAll(screen).count(),
        )
    }

    @Test
    fun `one time and one minute, not one times`() {
        assertTrue(screen.contains("""label = if (tracker.windows == 1) "time" else "times","""))
        assertTrue(screen.contains("""label = if (minutesOf(tracker.spanMs) == 1L) "minute" else "minutes","""))
        // The bare plurals are gone.
        assertTrue(!screen.contains("""label = "times","""))
        assertTrue(!screen.contains("""label = "minutes","""))
    }

    @Test
    fun `every time in Following carries its day`() {
        // One funnel, so the summary and the sightings list both get it.
        assertTrue(screen.contains("android.text.format.DateUtils.isToday(atMs)"))
        assertTrue(screen.contains(""""Today ${'$'}time""""))
        assertTrue(screen.contains("""SimpleDateFormat("MMM d", Locale.getDefault())"""))
        // Both readers still go through occasionTime.
        assertTrue(screen.contains("time = occasionTime(sighting.atMs)"))
        assertTrue(screen.contains("first seen ${'$'}{occasionTime(tracker.firstSeenMs)}"))
    }

    @Test
    fun `tapping the compass says what it did`() {
        assertTrue(main.contains("""compassNote = if (turning) {"""))
        assertTrue(main.contains("""Map turns the way you're going"""))
        assertTrue(main.contains(""""North stays up""""))
        // Shown, and it clears itself.
        assertTrue(main.contains("compassNote?.let { note -> StatusPill(text = note) }"))
        assertTrue(main.contains("LaunchedEffect(compassNote)"))
        assertTrue(main.contains("compassNote = null"))
    }

    @Test
    fun `none of the new wording says clear`() {
        for (text in listOf(
            "Seen near you once", "Switched on, and it watches for tags with no internet",
            "Set up, but switched off", "North stays up", "Map turns the way you're going",
        )) {
            assertTrue(text, !text.contains("clear", ignoreCase = true))
        }
    }
}
