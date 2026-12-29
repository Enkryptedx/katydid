package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Following always has a way out: the tabs are under every Following screen,
 * and system Back returns to the last tab rather than closing the app.
 */
class FollowingWayOutTest {

    @Test
    fun `back from Following goes to the tab the user came from`() {
        assertEquals(MainView.MAP, backTargetFrom(MainView.MAP))
        assertEquals(MainView.NEARBY, backTargetFrom(MainView.NEARBY))
    }

    @Test
    fun `back never lands on Following itself`() {
        assertEquals(MainView.MAP, backTargetFrom(MainView.FOLLOWING))
    }

    @Test
    fun `the tabs are drawn by the panel, once, under every Following screen`() {
        val src = File("src/main/java/com/katydid/app/FollowMeScreen.kt").readText()
        // Exactly one bottom nav in the file, and it lives in FollowMePanel
        // after the `when` that picks the screen - not inside the unlocked list.
        assertEquals(1, Regex("KatydidBottomNav\\(").findAll(src).count())
        val panelStart = src.indexOf("fun FollowMePanel(")
        val watchListStart = src.indexOf("private fun FollowMeWatchList(")
        val nav = src.indexOf("KatydidBottomNav(")
        assertTrue(panelStart in 0 until nav)
        assertTrue(nav < watchListStart)
        assertEquals(2, FOLLOWING_TAB_INDEX)
    }

    @Test
    fun `typed secrets are plain remember state, so leaving the screen drops them`() {
        val lock = File("src/main/java/com/katydid/app/FollowMeLockScreens.kt").readText()
        // No rememberSaveable and no persistence for the entry fields: a
        // typed password lives only while its screen is composed.
        assertTrue(!lock.contains("rememberSaveable"))
        assertTrue(Regex("var entry by remember \\{").containsMatchIn(lock))
    }
}
