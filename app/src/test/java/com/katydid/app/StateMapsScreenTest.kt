package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * State maps have their own screen, their download question is a dialog in
 * front, and on metered internet the choice is two real buttons.
 */
class StateMapsScreenTest {

    @Test
    fun `metered button carries the state's real size`() {
        val ky = StateMapCatalog.entry("KY")!!
        val inn = StateMapCatalog.entry("IN")!!
        assertEquals("Use mobile data (105.7 MB)", StateMapsScreenWording.useMobileData(ky.sizeBytes))
        assertEquals("Use mobile data (137.7 MB)", StateMapsScreenWording.useMobileData(inn.sizeBytes))
        assertEquals("Wait for WiFi", StateMapsScreenWording.WAIT_WIFI)
    }

    @Test
    fun `hotspots are named as mobile data`() {
        assertTrue(StateMapsScreenWording.METERED_LINE.contains("hotspot"))
        assertTrue(StateMapsScreenWording.METERED_LINE.contains("mobile data"))
    }

    @Test
    fun `the screen says what happens off-screen while a download runs`() {
        val line = StateMapsScreenWording.offScreenLine(StateMapStatus.Downloading(1, 2))!!
        assertTrue(line.contains("screen turns off"))
        assertTrue(line.contains("Resume"))
        assertNull(StateMapsScreenWording.offScreenLine(StateMapStatus.Installed))
        assertNull(StateMapsScreenWording.offScreenLine(null))
    }

    @Test
    fun `the download question is a dialog, not a card below the list`() {
        val src = File("src/main/java/com/katydid/app/StateMapsScreen.kt").readText()
        assertTrue(src.contains("AlertDialog("))
        // The faint text toggle is gone from the new screen.
        assertTrue(!src.contains("tap to allow mobile data"))
    }

    @Test
    fun `the Offline panel no longer lists state maps`() {
        val panel = File("src/main/java/com/katydid/app/OfflineMapPanel.kt").readText()
        assertTrue(!panel.contains("StateMapsSection("))
        assertTrue(panel.contains("State maps"))
    }

    @Test
    fun `Back from the state maps screen goes to the last tab`() {
        assertEquals(MainView.MAP, backTargetFrom(MainView.STATE_MAPS))
        assertEquals(MainView.NEARBY, backTargetFrom(MainView.NEARBY))
    }
}
