package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * "Feel each one" showed no buzz names at all: one Play button and a column of
 * tall empty rows.
 *
 * [com.katydid.app.design.KatydidGhostButton] called `fillMaxWidth()` **inside
 * itself**, below the caller's own modifier in the chain, so a caller could not
 * override it. In a Row beside a `weight(1f)` column the button therefore
 * claimed the entire width and the label was measured at zero.
 *
 * On-screen assertions would need `ui-test-junit4`, and that drags in
 * `ui-test-manifest`, which merges a **second `<activity>`** into the debug
 * manifest - rejected, correctly, by the one-activity guard test in
 * [ManifestTest]. A green layout test is not worth shipping an extra activity
 * in Charlie's APK, so the geometry is pinned here and the rendering is checked
 * on the emulator by eye.
 */
class FeelEachOneLayoutTest {

    private val panels = File("src/main/java/com/katydid/app/design/KatydidPanels.kt").readText()
    private val settings = File("src/main/java/com/katydid/app/SettingsScreen.kt").readText()

    @Test
    fun `the button no longer forces its width on every caller`() {
        assertTrue(panels.contains("fillWidth: Boolean = true"))
        assertTrue(
            panels.contains("if (fillWidth) Modifier.fillMaxWidth() else Modifier.widthIn(min = 88.dp)"),
        )
        // The unconditional call is gone from the chain.
        val box = panels.substringAfter("fun KatydidGhostButton(").substringBefore("Text(")
        assertTrue("fillMaxWidth must be conditional", !box.contains(".fillMaxWidth()\n"))
    }

    @Test
    fun `a row cannot grow tall, because the button fixes its height`() {
        // 48dp button inside a Row whose other child is two small text lines:
        // the row can only be as tall as the taller child.
        assertTrue(panels.contains(".height(48.dp)"))
        val row = settings.substringAfter("internal fun FeelEachOneRow(").substringBefore("\n}")
        assertTrue(row.contains("verticalAlignment = Alignment.CenterVertically"))
        assertTrue("13.5sp + 11.5sp of text stays far under 100dp", row.contains("13.5.sp"))
        assertTrue(row.contains("11.5.sp"))
    }

    @Test
    fun `the name keeps the width and the button only takes what it needs`() {
        val row = settings.substringAfter("internal fun FeelEachOneRow(").substringBefore("\n}")
        // The label column holds the weight, so it gets the remaining width.
        assertTrue(row.contains("Column(modifier = Modifier.weight(1f))"))
        assertTrue(row.contains("text = pattern.label"))
        val play = row.substringAfter("""label = "Play"""").take(120)
        assertTrue("Play must not fill the row", play.contains("fillWidth = false"))
    }

    @Test
    fun `the screen and any test share one row composable`() {
        // Extracted so the thing checked is the thing shipped, not a copy.
        assertTrue(settings.contains("internal fun FeelEachOneRow("))
        assertTrue(settings.contains("FeelEachOneRow(\n                            pattern = pattern,"))
        assertEquals(1, Regex("""label = "Play"""").findAll(settings).count())
    }

    @Test
    fun `every other Row-placed ghost button asks for its own width`() {
        // The spoken-alerts test button, beside a weight(1f) Text.
        val test = settings.substringAfter("label = SpokenAlerts.TEST_BUTTON").take(140)
        assertTrue("the voice test button must not fill the row", test.contains("fillWidth = false"))
        val identify = File("src/main/java/com/katydid/app/IdentifyDeviceScreen.kt").readText()
        assertTrue(identify.contains("""label = "Close", fillWidth = false"""))
        // Those that pass weight(1f) or width() are already bounded and stay as they are.
        val followMe = File("src/main/java/com/katydid/app/FollowMeScreen.kt").readText()
        assertTrue(followMe.contains("weight(1f)"))
    }
}
