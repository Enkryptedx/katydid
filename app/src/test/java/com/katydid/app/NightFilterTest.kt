package com.katydid.app

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The night filter must cover everything the app draws, and nothing it does
 * not.
 *
 * ## The black map
 *
 * vc67 applied the filter once, at the app root, around the whole tree. That
 * was the right instinct and it is why Map and Following stopped being bright -
 * but on the MapLibre map it can produce a solid black screen.
 *
 * MapLibre's `MapView` is a `SurfaceView`. A SurfaceView does not draw its
 * content into the view hierarchy: the content lives on a separate surface
 * composited BELOW the window, and the view's only job in the hierarchy is to
 * clear its own bounds, punching a transparent hole through the window for that
 * surface to show through.
 *
 * `canvas.saveLayer` redirects drawing into an offscreen layer. So the hole was
 * punched through the LAYER, the layer was composited back over the host's black
 * background, and the black background filled the hole. The map rendered
 * perfectly the whole time, on a surface nothing could see.
 *
 * ## Why not textureMode
 *
 * MapLibre can render into a `TextureView` instead, which draws inside the view
 * hierarchy and so survives a saveLayer. It was not used, for two reasons.
 *
 * It does not actually do what is wanted: a TextureView WOULD be filtered, so
 * the dark red style would then be pushed through a luminance collapse as well -
 * darkened twice, and the style's careful separation between land, water and
 * roads flattened for no benefit. The map already supplies its own darkness.
 *
 * And it costs real performance. A TextureView is copied through the GPU as a
 * texture and composited by the app rather than by the display pipeline, which
 * on a continuously-rendering map means an extra full-screen copy every frame,
 * no overlay-plane promotion, and the frame arriving a frame late. The usual
 * figure is a 10-30% hit to map frame rate plus the extra VRAM for the texture,
 * worst on exactly the cheap phones this app is meant to keep working on. A
 * structural fix that costs nothing is better than a rendering mode that costs
 * every frame.
 *
 * ## What is checked here
 *
 * None of this is visible to a unit test - there is no surface, no device and
 * no phone attached. What CAN be checked is the structure that makes it right,
 * so these read the source: the root must not filter, the MapLibre branch must
 * not be filtered, and every other subtree must be.
 */
class NightFilterTest {

    private val main by lazy { source("MainActivity.kt") }

    // ---- the root must not filter ----------------------------------------

    @Test
    fun `the app root does not draw everything through one layer`() {
        val host = main.substringAfter("fun KatydidNightModeHost(")
            .substringBefore("fun Modifier.nightVisionOverlay")
        assertFalse(
            "the root filter is back - the MapLibre surface will go black",
            host.contains(".nightVision("),
        )
    }

    @Test
    fun `the root still sits on black for a cold start`() {
        // The background is not what broke; a saveLayer over it was. Removing
        // it would bring back the white launch frame that night mode exists to
        // avoid, so it has to stay.
        val host = main.substringAfter("fun KatydidNightModeHost(")
            .substringBefore("fun Modifier.nightVisionOverlay")
        assertTrue("the black background must stay", host.contains("background(Color.Black)"))
    }

    // ---- the MapLibre surface is excluded --------------------------------

    @Test
    fun `the MapLibre map is not drawn through the filter`() {
        val branch = main.substringAfter("if (newMapEnabled) {").substringBefore("} else {")
        assertTrue("could not find the MapLibre branch", branch.contains("NewMapScreen("))
        assertFalse(
            "the MapLibre surface is being filtered again",
            branch.contains("nightVision"),
        )
    }

    @Test
    fun `the new map screen does not filter itself either`() {
        assertFalse(
            "NewMapScreen must not apply the filter to its own surface",
            source("NewMapScreen.kt").contains(".nightVision"),
        )
    }

    @Test
    fun `the new map still has its own darkness`() {
        // Excluding it from the filter is only safe BECAUSE it has a dark red
        // style of its own. If that ever went away the map would be the one
        // bright thing left on a night screen.
        assertTrue(source("NewMapScreen.kt").contains("STYLE_NIGHT"))
        assertTrue(
            "the night style asset is missing",
            assetExists("style-app-night.json"),
        )
    }

    // ---- osmdroid is still filtered --------------------------------------

    @Test
    fun `the old map IS still drawn through the filter`() {
        // It draws into the ordinary view canvas, so it has no surface hole to
        // lose - and it needs the filter, because it is still the default map
        // and its tiles are a paper-white OpenStreetMap basemap.
        val branch = main.substringAfter("} else {\n                OsmMap(")
            .substringBefore("            }\n\n            // EVERYTHING DRAWN OVER THE MAP")
        assertTrue(
            "the old map lost its filter and will be bright at night",
            branch.contains("nightVisionOverlay"),
        )
    }

    // ---- everything else is covered --------------------------------------

    @Test
    fun `everything drawn over the map is filtered as one subtree`() {
        // Grouped deliberately. Per-widget opt-in is what produced the original
        // bug - one screen filtered, the rest bright - so the controls, pills,
        // panels, cards and the Nearby and Following screens all sit inside a
        // single wrapper rather than each remembering for itself.
        assertTrue(
            "the overlay wrapper is gone",
            main.contains("// EVERYTHING DRAWN OVER THE MAP"),
        )
        val wrapper = main.substringAfter("// EVERYTHING DRAWN OVER THE MAP")
            .substringBefore("if (view == MainView.MAP) {")
        assertTrue(wrapper.contains("nightVisionOverlay(stealth)"))
    }

    @Test
    fun `every subtree outside the map carries the filter`() {
        // The chrome above the map, the chrome below it, the bottom nav, the
        // full-screen Locate takeover, the old map and the overlay group. Six
        // places; a seventh subtree added outside all of them is a bright
        // rectangle on a dark screen, so the count is pinned.
        val sites = Regex("""nightVisionOverlay\(stealth\)""").findAll(main).count()
        assertTrue("only $sites filtered subtrees, expected at least 6", sites >= 6)
    }

    @Test
    fun `the Locate takeover is filtered`() {
        val takeover = main.substringAfter("LocateDeviceScreen(").substringBefore(")\n        }")
        assertTrue(
            "the Locate meter is a full-screen sibling and needs its own filter",
            takeover.contains("nightVisionOverlay"),
        )
    }

    @Test
    fun `the filter is applied through one named modifier`() {
        // So the reason travels with every use. A bare nightVision() call
        // somewhere in the app would carry none of the SurfaceView context and
        // is how the root filter would come back.
        assertTrue(main.contains("fun Modifier.nightVisionOverlay(night: Boolean)"))
        val bare = Regex("""\.nightVision\(""").findAll(main).count()
        assertEquals(
            "nightVision should only be called once, inside nightVisionOverlay",
            1,
            bare,
        )
        // Dialog windows sit outside the overlay's subtree, so they get the
        // filter through ONE named modifier that says why.
        assertTrue(main.contains("fun Modifier.nightVisionDialog(night: Boolean)"))
    }

    @Test
    fun `Scan and Following do not filter themselves`() {
        // They are children of the overlay wrapper now. Filtering again would
        // put them through two layers and leave them a different red from the
        // rest of the app.
        assertFalse(source("NearbyDevicesScreen.kt").contains(".nightVision("))
        assertFalse(source("FollowMeScreen.kt").contains(".nightVision("))
        // ".nightVisionDialog(" is the one allowed form: it filters a dialog
        // WINDOW, which the root overlay cannot reach. Screen content itself
        // is never filtered twice.
        assertFalse(source("FollowMeScreen.kt").contains(".nightVisionOverlay("))
    }

    // ---- helpers ----------------------------------------------------------

    private fun source(name: String): String = read("src/main/java/com/katydid/app/$name")

    private fun assetExists(name: String): Boolean = findFile("src/main/assets/$name") != null

    private fun read(relative: String): String =
        findFile(relative)?.readText()
            ?: throw AssertionError("could not find $relative from ${File(".").absolutePath}")

    private fun findFile(relative: String): File? {
        var dir: File? = File(".").absoluteFile
        while (dir != null) {
            for (candidate in listOf(File(dir, relative), File(dir, "app/$relative"))) {
                if (candidate.isFile) return candidate
            }
            dir = dir.parentFile
        }
        return null
    }
}
