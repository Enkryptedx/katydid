package com.katydid.app

import com.katydid.app.design.NightVisionFilter
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The map goes dark red too, and survives being switched.
 *
 * ## Why the map needed its own answer
 *
 * Night mode is applied as one filter at the root of the app, which covers
 * every Compose surface and the old osmdroid map with it - osmdroid draws into
 * the ordinary view canvas, so it is inside that layer. MapLibre does not: it
 * renders to a surface, outside the view hierarchy's draw pass, so the filter
 * cannot reach it. A filtered app with a full-brightness map in the middle is
 * what applying the filter at the root would have produced on its own.
 *
 * So the new map gets a real dark red STYLE, and the old map gets its tiles
 * darkened before the filter sees them - the filter supplies the hue, the
 * darkening supplies the lack of glare. A white OpenStreetMap sheet run through
 * a luminance filter is a bright salmon sheet.
 *
 * ## The dangerous part is the swap
 *
 * `setStyle` discards EVERY source and layer the app added: seven camera
 * sources plus the combined one, their cluster, count and point layers, the
 * accuracy ring, the location dot and the saved-tile raster. Twenty-seven
 * layers and ten sources, all gone, and the map still renders - just empty.
 * Taps then find nothing, filters apply to layers that are not there, and a
 * camera-list refresh writes into sources that no longer exist.
 *
 * None of that can be proved without a device, so what is proved here is the
 * STRUCTURE that makes it safe: one code path for loading a style, every
 * add-layer effect keyed on the published style, and the publication happening
 * last. The tests read the source for those properties, because a geometry or
 * a colour test cannot see a missing layer.
 */
class NightMapTest {

    private val dayStyle by lazy { asset("style-app.json") }
    private val nightStyle by lazy { asset("style-app-night.json") }

    // ---- the night style is the day style, in the dark --------------------

    @Test
    fun `the night style has the same sources and layers, in the same order`() {
        // This is what makes the swap survivable at all. The app inserts its
        // layers relative to the style's own - addLayerBelow(PLACES_LAYER) -
        // and reads one named source. A night style that renamed, reordered or
        // dropped any of that would take the camera layers down with it, and
        // the map would come up looking fine and empty.
        assertEquals(
            "layer ids differ between day and night",
            layerIds(dayStyle),
            layerIds(nightStyle),
        )
        assertEquals(
            "source ids differ between day and night",
            sourceIds(dayStyle),
            sourceIds(nightStyle),
        )
        assertTrue(
            "the night style must still carry the layer the app anchors to",
            layerIds(nightStyle).contains(NewMap.PLACES_LAYER),
        )
    }

    @Test
    fun `every surface in the night style is dark`() {
        // Fills, lines and the background. Not the place labels - a map whose
        // labels are as dark as the land it draws them on is a map you cannot
        // read, and "dark" is not the requirement for text. Those are checked
        // against contrast instead, below.
        val bright = paintColours(nightStyle)
            .filterNot { it.first.contains("text") }
            .filter { (_, color) ->
                NightVisionFilter.relativeLuminance(color.first, color.second, color.third) > 0.08f
            }
        assertTrue("night style has bright surfaces: $bright", bright.isEmpty())
    }

    @Test
    fun `place labels stay readable without being a glare source`() {
        val background = paintColours(nightStyle)
            .first { it.first == "background-color" }
            .second
        val text = paintColours(nightStyle).first { it.first == "text-color" }.second
        val bgLuma = NightVisionFilter.relativeLuminance(background.first, background.second, background.third)
        val textLuma = NightVisionFilter.relativeLuminance(text.first, text.second, text.third)
        val contrast = NightVisionFilter.contrastRatio(textLuma, bgLuma)
        assertTrue("night labels only reach $contrast:1", contrast >= 4.5f)
        // And not so bright that the labels become the glare the mode exists to
        // remove. The land around them is below 0.08.
        assertTrue("night labels are a glare source: $textLuma", textLuma < 0.35f)
        // The halo is what makes a label readable over a saved raster patch, so
        // it has to be dark rather than the day style's white.
        val halo = paintColours(nightStyle).first { it.first == "text-halo-color" }.second
        val haloLuma = NightVisionFilter.relativeLuminance(halo.first, halo.second, halo.third)
        assertTrue("the label halo is still bright: $haloLuma", haloLuma < 0.02f)
    }

    @Test
    fun `every colour in the night style is red-dominant`() {
        for ((property, c) in paintColours(nightStyle)) {
            val (r, g, b) = c
            assertTrue("$property is not red-dominant", r >= g && r >= b)
        }
    }

    @Test
    fun `the day style really is bright, so the test above means something`() {
        // Sensitivity. If the day style were already dark, "every night colour
        // is dark" would pass without the night style existing.
        val bright = paintColours(dayStyle).filter { (_, color) ->
            NightVisionFilter.relativeLuminance(color.first, color.second, color.third) > 0.08f
        }
        assertTrue("the day style should have bright colours", bright.size >= 3)
    }

    // ---- the swap re-adds everything --------------------------------------

    @Test
    fun `there is exactly one place a style is loaded`() {
        // The first load used to happen in the map factory. Adding a swap
        // somewhere else would be two code paths that must agree about what
        // gets re-added afterwards, and the second one is where things go
        // missing. One path, keyed on night mode, serves both.
        val source = source("NewMapScreen.kt")
        assertEquals(
            "a style is loaded in more than one place",
            1,
            Regex("""\.setStyle\(""").findAll(source).count(),
        )
        assertTrue(
            "the style load must be keyed on night mode",
            source.contains("LaunchedEffect(libreMap, night)"),
        )
    }

    @Test
    fun `the old style is retired before the new one is published`() {
        val source = source("NewMapScreen.kt")
        val effect = source.substringAfter("LaunchedEffect(libreMap, night)")
            .substringBefore("// ---- the user's own position")
        val clear = effect.indexOf("styleRef = null")
        val load = effect.indexOf(".setStyle(")
        val publish = effect.indexOf("styleRef = style")
        assertTrue("styleRef must be cleared before the load", clear in 0 until load)
        assertTrue("styleRef must be published after the load starts", publish > load)
        // The raster is anchored below one of the style's own layers, so it can
        // only be added once the style has loaded - and it has to be in place
        // before anything keyed on styleRef runs.
        val raster = effect.indexOf("addSavedAreaRaster")
        assertTrue("the raster must be re-added inside the load callback", raster in 0 until publish)
    }

    @Test
    fun `everything the app adds is keyed on the published style`() {
        // A style swap re-runs exactly the effects keyed on styleRef, so any
        // layer added from an effect that is NOT keyed on it is a layer that
        // disappears on the first switch and never comes back.
        val source = source("NewMapScreen.kt")
        val keyed = Regex("""LaunchedEffect\(styleRef""").findAll(source).count()
        assertTrue("expected several styleRef-keyed effects, found $keyed", keyed >= 4)
        // Camera data, the dot, the filters and the saved raster: the four
        // things that have to come back.
        for (marker in listOf("addCameraLayers", "applyFilters", "ME_SOURCE", "SAVED_SOURCE")) {
            assertTrue("$marker is not re-applied after a swap", source.contains(marker))
        }
    }

    @Test
    fun `the layer and source enumerations match what the map draws`() {
        // Five layers on the national cell source (bubble, count, cell bubble,
        // cell count, lone pin), three per kind, then the accuracy ring, the
        // location dot, its invisible placement claim, the saved raster and
        // the dark red wash over it.
        // ...plus the arrow that replaces the dot while moving.
        // ...plus two for the place pins: the ring round a picked one, and the pins.
        val expectedLayers = 5 + CameraKind.entries.size * 3 + 6 + 2
        assertEquals(expectedLayers, NewMap.appLayerIds().size)
        // The national cell source, one per kind, the dot's source, the raster
        // and the place pins.
        assertEquals(1 + CameraKind.entries.size + 3, NewMap.appSourceIds().size)
        // No duplicates: a repeated id would mean two layers fighting over one
        // name, and MapLibre silently keeps whichever was added last.
        assertEquals(NewMap.appLayerIds().size, NewMap.appLayerIds().toSet().size)
        assertEquals(NewMap.appSourceIds().size, NewMap.appSourceIds().toSet().size)
        // And none of them collides with a basemap layer, which the swap would
        // then overwrite.
        val basemap = layerIds(nightStyle).toSet()
        assertTrue(
            "an app layer shadows a basemap layer",
            NewMap.appLayerIds().none { it in basemap },
        )
    }

    @Test
    fun `the pins are dimmed but still tell the kinds apart`() {
        // Dimmed, not recoloured. The pin colours are the only thing that
        // distinguishes a plate reader from a speed camera, and collapsing them
        // to one red would remove that on the one screen built to show it.
        assertTrue(NewMap.NIGHT_PIN_OPACITY > 0f)
        assertTrue(NewMap.NIGHT_PIN_OPACITY < 1f)
        assertFalse(
            "the pins must not be recoloured per kind at night",
            source("NewMapScreen.kt").contains("nightPinColor"),
        )
    }

    @Test
    fun `saved raster tiles are darkened, not merely faded`() {
        // Opacity alone leaves a pale grey haze that still reads as a light
        // patch over the exact area the user saved. Brightness and saturation
        // are what actually put them into the same map.
        assertTrue(NewMap.NIGHT_RASTER_OPACITY < 1f)
        assertTrue(NewMap.NIGHT_RASTER_BRIGHTNESS_MAX < 1f)
        assertTrue("saturation must pull toward the red basemap", NewMap.NIGHT_RASTER_SATURATION < 0f)
        val source = source("NewMapScreen.kt")
        for (property in listOf("rasterOpacity", "rasterBrightnessMax", "rasterSaturation")) {
            assertTrue("$property is not applied", source.contains(property))
        }
        // Day values must be restored on the way back, not left dark.
        assertTrue(
            "switching back must restore full brightness",
            source.contains("PropertyFactory.rasterBrightnessMax(1.0f)"),
        )
    }

    // ---- no white flash ---------------------------------------------------

    @Test
    fun `nothing white is drawn while a style loads`() {
        // MapLibre fills with a near-white default before a style is ready and
        // between one style being discarded and the next arriving. That is a
        // full-screen white frame on every launch and on every swap, landing
        // exactly when the user has asked for less light.
        assertTrue(
            "the map must not flash white while loading",
            source("NewMapScreen.kt").contains("setBackgroundColor(AndroidColor.BLACK)"),
        )
    }

    @Test
    fun `the window itself comes up dark on a cold start`() {
        val themes = resource("values/themes.xml")
        assertTrue(
            "windowBackground must be the dark base colour",
            themes.contains("""<item name="android:windowBackground">@color/katydid_background_base"""),
        )
        val base = Regex("""name="katydid_background_base">#([0-9A-Fa-f]{6,8})<""")
            .find(resource("values/colors.xml"))
        assertTrue("katydid_background_base must be defined", base != null)
        val rgb = hexToRgb(base!!.groupValues[1].takeLast(6))
        val luminance = NightVisionFilter.relativeLuminance(rgb.first, rgb.second, rgb.third)
        assertTrue("the cold-start window is not dark: $luminance", luminance < 0.02f)
    }

    @Test
    fun `the compose root sits on black, not on the default surface`() {
        val main = source("MainActivity.kt")
        val host = main.substringAfter("fun KatydidNightModeHost(").substringBefore("fun KatydidScreen")
        assertTrue("the night host must sit on black", host.contains("background(Color.Black)"))
    }

    // ---- the old map, which is still the default --------------------------

    @Test
    fun `the old map's tiles are inverted at night`() {
        val main = source("MainActivity.kt")
        // It used to be a MULTIPLY by 0.42, which can only darken
        // proportionally: white land came out mid-bright and the night filter
        // then emitted that as bright red across the biggest area on screen.
        // It is an inversion now - see OldMapTiles, which owns the constants and
        // the arithmetic so the result can be measured after BOTH filters.
        assertTrue(
            "the old map must take a night colour filter",
            main.contains("tilesOverlay?.setColorFilter("),
        )
        assertTrue(
            "the filter must be removed again in day mode",
            main.contains("if (night) NightTiles.DARKEN else null"),
        )
        assertTrue(
            "the matrix must be built from the measured constants",
            main.contains("OldMapTiles.SCALE") && main.contains("OldMapTiles.offset255()"),
        )
        assertFalse(
            "the old proportional multiply is back",
            main.contains("NIGHT_TILE_BRIGHTNESS"),
        )
    }

    @Test
    fun `the old map's matrix inverts without mixing channels`() {
        val main = source("MainActivity.kt")
        // A negative slope on the diagonal with an offset on the fifth column,
        // and nothing off-diagonal: the tiles must be inverted, not hue-shifted.
        // osmdroid is already inside the app's night filter, which supplies the
        // red, so a red matrix here would red-shift an already-red image.
        assertTrue("the slope must invert", OldMapTiles.SCALE < 0f)
        assertTrue("the intercept must lift it back up", OldMapTiles.OFFSET > 0f)
        val block = main.substringAfter("object NightTiles").substringBefore("}\n}")
        assertEquals(
            "the diagonal must carry the slope on all three channels",
            3,
            Regex("""(^|\s)s, 0f, 0f, 0f, o,|0f, s, 0f, 0f, o,|0f, 0f, s, 0f, o,""")
                .findAll(block)
                .count(),
        )
        // Android's ColorMatrix adds the fifth column in 0..255 units, so the
        // offset is scaled and the slope is not. Getting that wrong gives a
        // filter that looks plausible and is off by a factor of 255.
        assertEquals(OldMapTiles.OFFSET * 255f, OldMapTiles.offset255(), 0.001f)
    }

    // ---- helpers ----------------------------------------------------------

    private fun layerIds(style: String): List<String> =
        Regex(""""id"\s*:\s*"([^"]+)"""").findAll(style).map { it.groupValues[1] }.toList()

    private fun sourceIds(style: String): List<String> =
        Regex(""""sources"\s*:\s*\{""").find(style)?.let {
            val body = style.substring(it.range.last + 1)
            Regex("""^\s*"([^"]+)"\s*:""", RegexOption.MULTILINE)
                .findAll(body.substringBefore("\"layers\""))
                .map { m -> m.groupValues[1] }
                .filter { name -> name !in setOf("type", "url", "attribution", "maxzoom", "minzoom") }
                .toList()
        } ?: emptyList()

    /**
     * Every paint colour in the style, as (property name, rgb).
     *
     * Keyed by the property rather than collected as bare hex, because what a
     * colour is allowed to be depends entirely on what it paints: a fill must
     * be dark, a label must be legible, and a halo must be dark again.
     */
    private fun paintColours(style: String): List<Pair<String, Triple<Float, Float, Float>>> =
        Regex(""""([a-z-]*color)"\s*:\s*"#([0-9A-Fa-f]{6})"""")
            .findAll(style)
            .map { it.groupValues[1] to hexToRgb(it.groupValues[2]) }
            .toList()

    private fun hexToRgb(hex: String): Triple<Float, Float, Float> {
        val v = hex.toLong(16)
        return Triple(
            ((v shr 16) and 0xFF) / 255f,
            ((v shr 8) and 0xFF) / 255f,
            (v and 0xFF) / 255f,
        )
    }

    private fun asset(name: String): String = read("src/main/assets/$name")

    private fun resource(name: String): String = read("src/main/res/$name")

    private fun source(name: String): String = read("src/main/java/com/katydid/app/$name")

    private fun read(relative: String): String {
        var dir: File? = File(".").absoluteFile
        while (dir != null) {
            for (candidate in listOf(File(dir, relative), File(dir, "app/$relative"))) {
                if (candidate.isFile) return candidate.readText()
            }
            dir = dir.parentFile
        }
        throw AssertionError("could not find $relative from ${File(".").absolutePath}")
    }
}
