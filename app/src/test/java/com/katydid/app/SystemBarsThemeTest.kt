package com.katydid.app

import android.R.attr
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import androidx.compose.ui.graphics.toArgb
import com.katydid.app.design.KatydidColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The phone's own top and bottom bars, which Compose cannot colour.
 *
 * ## The bug
 *
 * `Theme.Katydid` inherited `android:Theme.Material.Light.NoActionBar`. The
 * status bar and the navigation bar are drawn by the PLATFORM from the theme,
 * never from the composition, so a Light parent put a bright white strip across
 * the top and the bottom of an app that is near-black everywhere else, on every
 * screen, and nothing inside Compose could reach it.
 *
 * ## Three attributes, three different reasons
 *
 * - `statusBarColor` / `navigationBarColor` are honoured up to API 34 and are
 *   deprecated no-ops from API 35, where the window is forced edge-to-edge for
 *   `targetSdk = 35`.
 * - `windowBackground` is therefore not optional: it is what shows behind the
 *   bars once they go transparent on API 35+, and what fills the screen on a
 *   cold start before the first composed frame.
 * - `windowLightStatusBar = false` means LIGHT ICONS on a dark bar. The name
 *   describes the bar, not the icons. Reading it backwards is the obvious way
 *   to reintroduce white bars while believing you fixed them, so it is pinned.
 *
 * Light navigation-bar icons only exist from API 27 and `minSdk` is 26, so that
 * half is set from MainActivity through WindowInsetsControllerCompat, which
 * no-ops below 27 instead of crashing. It cannot be asserted from the theme.
 *
 * ## Coverage of "every screen"
 *
 * Katydid is a single Activity: Scan, Map, Following, Locate and Identify are
 * composables inside one window. So one theme plus one controller call is the
 * whole app - and that is only true while there is exactly one Activity, which
 * is asserted here too, so adding a second one that forgets the theme fails
 * this test rather than shipping white bars.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SystemBarsThemeTest {

    // RuntimeEnvironment.getApplication() rather than ApplicationProvider, for
    // the reason already recorded in OverlappingDeleteTest: the latter lives in
    // androidx.test:core, which this project does not carry.
    private fun app(): Context = RuntimeEnvironment.getApplication()

    private fun themed(): Context = app().apply { setTheme(R.style.Theme_Katydid) }

    private fun themeColor(attrId: Int): Int {
        val typed = themed().theme.obtainStyledAttributes(intArrayOf(attrId))
        try {
            return typed.getColor(0, -1)
        } finally {
            typed.recycle()
        }
    }

    private fun themeBoolean(attrId: Int): Boolean {
        val typed = themed().theme.obtainStyledAttributes(intArrayOf(attrId))
        try {
            // Defaulting to TRUE deliberately: if the attribute were missing,
            // this test should fail rather than pass on a convenient default.
            return typed.getBoolean(0, true)
        } finally {
            typed.recycle()
        }
    }

    @Test
    fun `the status bar is the app's dark background`() {
        assertEquals(KatydidColors.BackgroundBase.toArgb(), themeColor(attr.statusBarColor))
    }

    @Test
    fun `the navigation bar is the app's dark background`() {
        assertEquals(KatydidColors.BackgroundBase.toArgb(), themeColor(attr.navigationBarColor))
    }

    @Test
    fun `the window background is dark too, for API 35 and for cold start`() {
        assertEquals(KatydidColors.BackgroundBase.toArgb(), themeColor(attr.windowBackground))
    }

    @Test
    fun `the status bar icons are light`() {
        // false = light icons. See the class comment.
        assertFalse(themeBoolean(attr.windowLightStatusBar))
    }

    @Test
    fun `the XML colour and the Compose token have not drifted apart`() {
        // These are two separate declarations of one colour - the platform
        // cannot read the Compose token, and Compose cannot read the theme
        // attribute. A mismatch shows as a seam along the top and bottom edges
        // on the first frame of a cold start.
        val fromXml = app().getColor(R.color.katydid_background_base)
        assertEquals(KatydidColors.BackgroundBase.toArgb(), fromXml)
    }

    @Test
    fun `the bars are actually dark, not merely set`() {
        // Guards against the whole suite passing with both the token and the
        // resource edited to something pale. Luminance well under halfway,
        // computed from the real channel weights.
        val color = themeColor(attr.statusBarColor)
        val r = (color shr 16) and 0xFF
        val g = (color shr 8) and 0xFF
        val b = color and 0xFF
        val luminance = (0.2126 * r + 0.7152 * g + 0.0722 * b) / 255.0
        assertTrue("status bar luminance $luminance is not dark", luminance < 0.2)
        assertEquals(0xFF, (color shr 24) and 0xFF)
    }

    @Test
    fun `the theme is not a light theme`() {
        // The actual root cause, pinned directly: Material.Light reports
        // isLightTheme true. Any future reparent back to a Light variant trips
        // this even if the explicit colour overrides above are kept.
        val typed = themed().theme.obtainStyledAttributes(intArrayOf(attr.isLightTheme))
        try {
            assertFalse("Theme.Katydid is a light theme again", typed.getBoolean(0, false))
        } finally {
            typed.recycle()
        }
    }

    @Test
    fun `the app declares exactly one activity, so one theme covers every screen`() {
        val context = app()
        val activities = context.packageManager
            .getPackageInfo(context.packageName, PackageManager.GET_ACTIVITIES)
            .activities
            .orEmpty()
        assertEquals(
            "a new Activity needs android:theme=Theme.Katydid and darkSystemBars()",
            1,
            activities.size,
        )
        assertEquals("com.katydid.app.MainActivity", activities.first().name)
        // And it must carry the theme explicitly, not rely on the application
        // default, which is how a themed app ends up with one unthemed screen.
        assertEquals(R.style.Theme_Katydid, activities.first().themeResource)
    }

    @Test
    fun `the dark bars do not depend on the phone being in dark mode`() {
        // No values-night qualifier exists and none should: Katydid is dark
        // unconditionally. If the bars were only fixed in a night-qualified
        // resource, a phone in light mode would still show white bars. Resolve
        // the theme with the configuration explicitly set to NOT night.
        val context = app()
        val config = Configuration(context.resources.configuration).apply {
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                Configuration.UI_MODE_NIGHT_NO
        }
        val dayContext = context.createConfigurationContext(config).apply {
            setTheme(R.style.Theme_Katydid)
        }
        val typed = dayContext.theme.obtainStyledAttributes(intArrayOf(attr.statusBarColor))
        try {
            assertEquals(KatydidColors.BackgroundBase.toArgb(), typed.getColor(0, -1))
        } finally {
            typed.recycle()
        }
    }
}
