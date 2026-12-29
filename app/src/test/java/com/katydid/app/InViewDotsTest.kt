package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * "4 cameras in view" with one dot showing: the pill now says the dot count
 * when cameras are grouped, and the test switch is off the map.
 */
class InViewDotsTest {

    @Test
    fun `grouped cameras say how many dots are drawn`() {
        assertEquals("4 cameras in view \u00b7 1 dot", MapViewportRules.inViewText(4, false, dots = 1))
        assertEquals("12 cameras in view \u00b7 3 dots", MapViewportRules.inViewText(12, false, dots = 3))
        assertEquals("4 cameras in view \u00b7 1 dot (filtered)", MapViewportRules.inViewText(4, true, dots = 1))
    }

    @Test
    fun `one mark per camera says nothing extra`() {
        assertEquals("4 cameras in view", MapViewportRules.inViewText(4, false, dots = 4))
        assertEquals("1 camera in view", MapViewportRules.inViewText(1, false, dots = 1))
        assertEquals("No cameras in view", MapViewportRules.inViewText(0, false, dots = 0))
        // Unknown dot count, or a stale higher one, never prints.
        assertEquals("4 cameras in view", MapViewportRules.inViewText(4, false, dots = null))
        assertEquals("4 cameras in view", MapViewportRules.inViewText(4, false, dots = 9))
        assertEquals("4 cameras in view", MapViewportRules.inViewText(4, false, dots = 0))
    }

    @Test
    fun `the two-argument form is unchanged`() {
        assertEquals("1,234 cameras in view", MapViewportRules.inViewText(1234, false))
        assertEquals(null, MapViewportRules.inViewText(null, false))
    }

    @Test
    fun `the test switch is in the chrome under the map, not on it`() {
        val main = File("src/main/java/com/katydid/app/MainActivity.kt").readText()
        val chrome = main.substring(main.indexOf("private fun MapBottomChrome("))
        assertTrue(chrome.contains("NewMapSwitch("))
        // Only that one call site remains.
        assertEquals(1, Regex("NewMapSwitch\\(").findAll(main).count())
        val switch = File("src/main/java/com/katydid/app/NewMapScreen.kt").readText()
        assertFalse(switch.contains("Color(0xE61F6FEB)"))
    }
}
