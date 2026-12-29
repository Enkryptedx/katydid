package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Part A: a taller map, nothing covering a dot, and a dot count that is
 * re-read once rendering is finished.
 */
class BiggerMapTest {

    private val main = File("src/main/java/com/katydid/app/MainActivity.kt").readText()
    private val newMap = File("src/main/java/com/katydid/app/NewMapScreen.kt").readText()

    @Test
    fun `the top block lost its title line and the bottom chrome its two text blocks`() {
        assertFalse(main.contains("ScreenTitle(title = \"What's mapped in view\""))
        // The heading survives for TalkBack.
        assertTrue(main.contains("contentDescription = \"What's mapped in view\""))
        // The caveat is behind the info button, not inline.
        assertTrue(main.contains("MAP_COVERAGE_NOTE"))
        assertTrue(MAP_COVERAGE_NOTE.startsWith("Shows mapped surveillance only"))
        assertTrue(main.contains("\"What this map covers\""))
        // "Add a camera" and its note are gone until it works.
        assertFalse(main.contains("label = \"Add a camera\""))
        assertFalse(main.contains("is drawn but not wired"))
    }

    @Test
    fun `the credits are under the map, not over it, and still present`() {
        val chrome = main.substring(main.indexOf("private fun MapBottomChrome("))
        assertTrue("credits are the first line of the bottom chrome", chrome.indexOf("MapAttribution(") < chrome.indexOf("LegendEntry("))
        // No floating attribution aligned to the map's bottom edge any more.
        assertEquals(1, Regex("MapAttribution\\(\\s*\\n\\s*newMap").findAll(main).count())
        assertTrue(main.contains("Map data \u00a9 OpenStreetMap contributors \u00b7 Base: Natural Earth"))
        assertTrue(main.contains("Map data \u00a9 OpenStreetMap contributors \u00b7 Protomaps \u00b7 MapLibre"))
    }

    @Test
    fun `both maps shift their logical centre clear of the control column`() {
        assertEquals(64f, MapControlLayout.CONTROL_COLUMN_DP, 0.01f)
        assertEquals(32f, MapControlLayout.CENTRE_SHIFT_DP, 0.01f)
        assertTrue(main.contains("setMapCenterOffset((-MapControlLayout.CENTRE_SHIFT_DP * density).toInt(), 0)"))
        assertTrue(newMap.contains("map.setPadding(0, 0, (MapControlLayout.CONTROL_COLUMN_DP * density).toInt(), 0)"))
    }

    @Test
    fun `the dot count is re-read when the renderer goes idle`() {
        assertTrue(newMap.contains("MapView.OnDidBecomeIdleListener {"))
        assertTrue(newMap.contains("mapView.addOnDidBecomeIdleListener(idleListener)"))
        assertTrue(newMap.contains("mapView.removeOnDidBecomeIdleListener(idleListener)"))
    }
}

class SavePromptStaysSmallTest {
    @org.junit.Test
    fun `the save prompt is two single lines so it cannot grow over the map at large text`() {
        val src = java.io.File("src/main/java/com/katydid/app/OfflineMapPanel.kt").readText()
        val prompt = src.substring(src.indexOf("fun SaveThisAreaPrompt("))
        org.junit.Assert.assertEquals(2, Regex("maxLines = 1").findAll(prompt.substring(0, prompt.indexOf("\\u2715"))).count())
        org.junit.Assert.assertFalse(prompt.contains("the map never fetches on its own"))
    }
}
