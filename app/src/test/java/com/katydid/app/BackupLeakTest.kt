package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Nothing leaves the phone through a backup; the words say so; labels and counts share the map; zoom taps count as moving. */
class BackupLeakTest {
    private fun src(name: String) = File("src/main/java/com/katydid/app/$name").readText()

    @Test
    fun `backup is off and every domain is excluded for cloud and device transfer`() {
        val m = File("src/main/AndroidManifest.xml").readText()
        assertTrue(m.contains("""android:allowBackup="false""""))
        assertTrue(m.contains("""android:fullBackupContent="@xml/backup_rules""""))
        assertTrue(m.contains("""android:dataExtractionRules="@xml/data_extraction_rules""""))
        val domains = listOf("root", "file", "database", "sharedpref", "external", "device_root", "device_file", "device_database", "device_sharedpref")
        val legacy = File("src/main/res/xml/backup_rules.xml").readText()
        for (d in domains) assertTrue(d, legacy.contains("""<exclude domain="$d" path="." />"""))
        assertFalse(legacy.contains("<include"))
        val rules = File("src/main/res/xml/data_extraction_rules.xml").readText()
        for (section in listOf("cloud-backup", "device-transfer")) {
            val body = rules.substring(rules.indexOf("<$section"), rules.indexOf("</$section>"))
            for (d in domains) assertTrue("$section $d", body.contains("""<exclude domain="$d" path="." />"""))
            assertFalse(body.contains("<include"))
        }
    }

    @Test
    fun `About says it`() {
        assertEquals("Katydid is left out of phone backups. A new phone starts empty.", SettingsWording.NO_BACKUP)
        assertTrue(src("SettingsScreen.kt").contains("text = SettingsWording.NO_BACKUP"))
    }

    @Test
    fun `counts claim their box so place names step aside`() {
        val nm = src("NewMapScreen.kt")
        assertEquals(0, Regex("textIgnorePlacement\\(true\\)").findAll(nm).count())
        // Three count layers plus the invisible claim under the location dot.
        assertEquals(4, Regex("textIgnorePlacement\\(false\\)").findAll(nm).count())
        assertEquals(4, Regex("textAllowOverlap\\(true\\)").findAll(nm).count())
        assertTrue(nm.contains("SymbolLayer(NewMap.ME_CLAIM_LAYER, NewMap.ME_SOURCE)"))
        assertTrue(nm.contains("PropertyFactory.textOpacity(0f)"))
        // State town names MOVE around a claimed box instead of vanishing (variable
        // anchors). The national layer keeps one anchor: with eight, Natural
        // Earth's duplicate city nodes (two Vancouvers, two Torontos) all found
        // room and the US view doubled every big name.
        assertTrue(src("StateMapLayers.kt").contains("PropertyFactory.textVariableAnchor(PLACE_ANCHORS)"))
        for (style in listOf("style-app.json", "style-app-night.json")) {
            val j = File("src/main/assets/$style").readText()
            assertFalse(style, j.contains("\"text-variable-anchor\""))
        }
        // State labels are inserted above the camera layers (below us-places), so they are placed after the counts.
        assertTrue(src("StateMapLayers.kt").contains("""layer.id.endsWith("-road-label") || layer.id.endsWith("-place")"""))
    }

    @Test
    fun `a zoom button tap zooms around the dot and does not stop following`() {
        // Superseded by the follow-me round: + and - keep following (DriveCamera.onZoomButton).
        val nm = src("NewMapScreen.kt")
        val zi = nm.substring(nm.indexOf("zoomControls.zoomIn = {"), nm.indexOf("zoomControls.zoomOut = {"))
        assertFalse(zi.contains("onFollowChange")); assertFalse(zi.contains("userMoved"))
        assertEquals(DriveCamera.Follow.START, DriveCamera.onZoomButton(DriveCamera.Follow.START))
        // A drag before the first fix still means the fix does not pull the map.
        assertFalse(DriveCamera.mayMove(DriveCamera.onUserMoved(DriveCamera.Follow.START), 0, 60_000))
    }
}
