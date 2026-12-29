package com.katydid.app

import androidx.compose.ui.graphics.Color
import com.katydid.app.design.KatydidColors
import com.katydid.app.design.NightPalette
import com.katydid.app.design.NightVisionFilter
import com.katydid.app.design.Verdict
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Night mode covers every screen, survives a restart, and keeps the warnings
 * readable.
 *
 * ## The three failures this is about
 *
 * 1. **One screen only.** `stealth` was a local of `KatydidScreen` handed to
 *    `NearbyDevicesScreen`. Scan went red; Map and Following stayed bright,
 *    and nothing said they should not. A per-screen opt-in to "emit no light"
 *    fails the first time a screen is added by someone who has not read that
 *    file - so the filter is now applied once at the root, and the test for
 *    that is a source check, because no amount of colour arithmetic can see a
 *    screen that was never wrapped.
 *
 * 2. **Forgotten on exit.** It was session state by choice, on the grounds that
 *    the app stored nothing. It now stores exactly one boolean.
 *
 * 3. **The warnings got harder to read, quietly.** This is the interesting
 *    one. The filter maps every pixel to its luminance, and Katydid's warnings
 *    are saturated red and amber - precisely where luminance is lowest. The
 *    screen looked correctly red while the alert band's text fell to about
 *    2.3:1 against its own card, below the WCAG floor for large text. The
 *    tests below compute that number rather than describing it, and they also
 *    assert that the SHIPPED colours fail it, so the fix cannot be deleted and
 *    leave a green suite behind.
 */
class NightModeTest {

    /** WCAG AA for body text. */
    private val bodyTextFloor = 4.5f

    /**
     * WCAG AA for a non-text graphic: the band's icon and its 1dp border.
     *
     * The right floor for these, and a lower one than for the words, because
     * an icon that is merely locatable still works - the sentence beside it is
     * what has to be legible.
     */
    private val graphicFloor = 3.0f

    /** The band fill is translucent, so it is seen against this. */
    private fun bandOver(verdict: Verdict, night: Boolean): Color =
        NightPalette.composite(
            NightPalette.dim(verdict.bandFill, night),
            KatydidColors.BackgroundBase,
        )

    // ---- warnings stay readable ------------------------------------------

    @Test
    fun `every verdict band is readable in night mode`() {
        for (verdict in Verdict.entries) {
            val fill = bandOver(verdict, night = true)
            val accent = NightPalette.warning(verdict.accent, night = true)
            val support = NightPalette.warning(verdict.supportText, night = true)
            val headline = KatydidColors.TextPrimary

            val accentContrast = NightPalette.effectiveContrast(accent, fill, night = true)
            val supportContrast = NightPalette.effectiveContrast(support, fill, night = true)
            val headlineContrast = NightPalette.effectiveContrast(headline, fill, night = true)

            assertTrue(
                "$verdict accent only reaches $accentContrast:1 in night mode",
                accentContrast >= graphicFloor,
            )
            assertTrue(
                "$verdict subline only reaches $supportContrast:1 in night mode",
                supportContrast >= bodyTextFloor,
            )
            assertTrue(
                "$verdict headline only reaches $headlineContrast:1 in night mode",
                headlineContrast >= bodyTextFloor,
            )
        }
    }

    @Test
    fun `the shipped colours really would have been too dark`() {
        // Without the boost, the alert band - the loudest warning the app has -
        // falls below the floor for LARGE text once filtered. If this ever
        // starts passing, the boost has stopped being necessary and the test
        // above has stopped proving anything.
        // The alert band's icon and border, which is the loudest thing the app
        // draws. Unboosted it lands at about 2.2:1 once filtered - below the
        // floor for a non-text graphic, so the alert icon on a night screen was
        // a shape you could hardly find.
        val verdict = Verdict.ALERT
        val unboosted = NightPalette.effectiveContrast(
            verdict.accent,
            bandOver(verdict, night = true),
            night = true,
        )
        assertTrue(
            "unboosted night contrast was $unboosted:1, so the boost is not doing anything",
            unboosted < graphicFloor,
        )
        // And it was comfortably fine before the filter, which is why this was
        // invisible in review: nothing is wrong with the colours, only with
        // what the filter does to them.
        val daylight = NightPalette.effectiveContrast(
            verdict.accent,
            bandOver(verdict, night = false),
            night = false,
        )
        assertTrue("daylight contrast was only $daylight:1", daylight >= bodyTextFloor)
    }

    @Test
    fun `boosting never makes a warning dimmer`() {
        // The boost is a multiply toward a target. A colour already brighter
        // than the target must be left alone, not pulled down to it - asking
        // for a brighter warning must never return a darker one.
        val colors = listOf(
            Color.White,
            KatydidColors.Red,
            KatydidColors.Amber,
            KatydidColors.Green,
            Color(0xFF222222),
            Color(0xFF000000),
        )
        for (color in colors) {
            val before = NightVisionFilter.luma(color.red, color.green, color.blue)
            val after = NightPalette.boostWarning(color).let {
                NightVisionFilter.luma(it.red, it.green, it.blue)
            }
            assertTrue("$color got dimmer: $before -> $after", after >= before - 0.0001f)
        }
    }

    @Test
    fun `black cannot be boosted, and is not divided by zero`() {
        val boosted = NightPalette.boostWarning(Color.Black)
        assertEquals(0f, boosted.red, 0.0001f)
        assertEquals(0f, boosted.green, 0.0001f)
        assertEquals(0f, boosted.blue, 0.0001f)
    }

    @Test
    fun `the filter preserves brightness order`() {
        // The whole design rests on this: category colours stop being different
        // hues and become different BRIGHTNESSES, in the order a dark-adapted
        // eye would rank them. If the filter ever reordered two inputs, a
        // louder warning could come out dimmer than a quieter one.
        var previous = -1f
        var step = 0
        while (step <= 100) {
            val v = step / 100f
            val filtered = NightVisionFilter.filter(v, v, v)
            val luminance = NightVisionFilter.relativeLuminance(
                filtered[0],
                filtered[1],
                filtered[2],
            )
            assertTrue("filter reordered brightness at $v", luminance >= previous)
            previous = luminance
            step += 1
        }
    }

    @Test
    fun `the filter emits red, not grey`() {
        val filtered = NightVisionFilter.filter(0.5f, 0.5f, 0.5f)
        assertTrue("red channel should lead", filtered[0] > filtered[1])
        assertTrue("red channel should lead", filtered[0] > filtered[2])
        assertTrue("green and blue should be close, for a salmon not a primary", 
            kotlin.math.abs(filtered[1] - filtered[2]) < 0.05f)
    }

    // ---- it covers every screen ------------------------------------------

    @Test
    fun `the night filter is applied once, at the root`() {
        // The actual bug. Applied per screen it covers whichever screens
        // somebody remembered; applied at the root it covers every screen that
        // exists and every screen added later. Applied in BOTH places it
        // filters an already-filtered layer and leaves one screen a different
        // red from the rest.
        val main = source("MainActivity.kt")
        assertTrue(
            "the root host must apply the filter",
            main.contains("KatydidNightModeHost"),
        )
        assertTrue("the root host must apply the filter", main.contains(".nightVision("))
        assertFalse(
            "Scan must not filter itself a second time",
            source("NearbyDevicesScreen.kt").contains(".nightVision("),
        )
        assertFalse(
            "Following must not filter itself a second time",
            source("FollowMeScreen.kt").contains(".nightVision("),
        )
        // The dialog modifier is allowed: a dialog window is outside the
        // root overlay and would otherwise be bright at night.
        assertTrue(source("FollowMeScreen.kt").contains(".nightVisionDialog("))
    }

    @Test
    fun `night mode is ambient, so a new screen cannot forget it`() {
        val night = source("design/NightMode.kt")
        assertTrue(night.contains("staticCompositionLocalOf"))
        // And the host wraps the content rather than a named screen, so adding
        // a fourth view needs no night-mode work at all.
        assertTrue(
            source("MainActivity.kt").contains("fun KatydidNightModeHost(content"),
        )
    }

    @Test
    fun `there is a visible on-off control that states its state in words`() {
        val components = source("design/KatydidComponents.kt")
        assertTrue("the switch must live in the shared bottom bar", components.contains("NightModeSwitch("))
        // Labelled with the NOUN. "Night off" read as the name of a button
        // that turns night off - a control stating its state and a control
        // stating its action are indistinguishable at a glance.
        assertTrue(components.contains("text = \"Night\","))
        // Checked as a Text LITERAL, not as a bare string: the KDoc above the
        // composable quotes the old wording to explain why it changed, and a
        // plain contains() matched the explanation.
        assertFalse(
            "the state must not be back in the label",
            components.contains("text = \"Night on\"") || components.contains("text = \"Night off\""),
        )
        assertFalse(
            components.contains("if (enabled) \"Night on\" else \"Night off\""),
        )
        // The state is carried by the moon's FILL, which is a difference in
        // area rather than hue, so it survives the night filter as a word did.
        assertTrue(components.contains("if (enabled) {"))
        assertTrue("filled when on", components.contains("drawCircle(color = tint, radius = r, center = c)"))
        assertTrue("outlined when off", components.contains("style = Stroke("))
        // And the whole sentence is still spoken.
        assertTrue(components.contains("\"Night mode, on. Tap to turn off.\""))
        assertTrue(components.contains("\"Night mode, off. Tap to turn on.\""))
        // And the long-press stays as a shortcut, not as the only way in.
        assertTrue(source("design/KatydidComponents.kt").contains("onLongPress"))
    }

    // ---- it survives the app closing --------------------------------------

    @Test
    fun `night mode is stored, and starts off`() {
        assertFalse("a first run must not hand the user a red screen", NightModeStore.DEFAULT)
        assertEquals("night_mode", NightModeStore.KEY_NIGHT_MODE)
        assertEquals("katydid_settings", NightModeStore.FILE)
    }

    @Test
    fun `the only thing stored is the one boolean`() {
        // The app's privacy claim is that it writes nothing it observed. One
        // display preference does not breach that; a second key might, so this
        // asserts the store has exactly one.
        val store = source("NightModeStore.kt")
        val writes = Regex("""put(Boolean|String|Int|Long|Float|StringSet)\(""")
            .findAll(store)
            .count()
        assertEquals("the settings store grew a second write", 1, writes)
        // Exactly one key constant, so a second setting cannot be slipped in
        // under the same write.
        val keys = Regex("""const val KEY_""").findAll(store).count()
        assertEquals("the settings store grew a second key", 1, keys)
    }

    @Test
    fun `the claims that the app stores nothing have been corrected`() {
        // Three files asserted "the app writes no SharedPreferences". That is
        // now false, and a false privacy claim is worse than no claim: it is
        // the sentence a reader would trust instead of checking.
        val stale = listOf("OfflineTileStore.kt", "MainActivity.kt")
        for (name in stale) {
            val text = source(name)
            assertFalse(
                "$name still claims the app writes no SharedPreferences",
                text.contains("the app writes no SharedPreferences") ||
                    text.contains("persists no preference of its own at all"),
            )
        }
    }

    /** Read a source file, found by walking up from the test runner's cwd. */
    private fun source(relative: String): String {
        val suffix = "src/main/java/com/katydid/app/$relative"
        var dir: File? = File(".").absoluteFile
        while (dir != null) {
            for (candidate in listOf(File(dir, suffix), File(dir, "app/$suffix"))) {
                if (candidate.isFile) return candidate.readText()
            }
            dir = dir.parentFile
        }
        throw AssertionError("could not find $relative from ${File(".").absolutePath}")
    }
}
