package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Leaving the recovery-code screen asks first, with the exact words. */
class RecoveryLeaveTest {

    @Test
    fun `the words are exact`() {
        assertEquals("Have you saved your recovery code? It won't be shown again.", RecoveryLeaveWording.QUESTION)
        assertEquals("Go back", RecoveryLeaveWording.GO_BACK)
        assertEquals("Leave", RecoveryLeaveWording.LEAVE)
    }

    @Test
    fun `tabs and Back both go through the guard only on that screen`() {
        val panel = File("src/main/java/com/katydid/app/FollowMeScreen.kt").readText()
        assertTrue(panel.contains("0 -> guarded(onOpenScan)"))
        assertTrue(panel.contains("1 -> guarded(onOpenMap)"))
        assertTrue(panel.contains("if (recoveryShowing) leaveTarget = action else action()"))
        val main = File("src/main/java/com/katydid/app/MainActivity.kt").readText()
        assertTrue(main.contains("if (view == MainView.FOLLOWING && recoveryShowing) recoveryBackRequest++ else view = backTargetFrom(lastTab)"))
    }

    @Test
    fun `the metered dialog says Not now and how to get the download`() {
        assertEquals("Not now", StateMapsScreenWording.NOT_NOW)
        assertEquals("Connect to WiFi, then tap Download.", StateMapsScreenWording.WIFI_HINT)
        val src = File("src/main/java/com/katydid/app/StateMapsScreen.kt").readText()
        assertTrue(!src.contains("Wait for WiFi"))
        // Every state-map pop-up goes through the night-aware dialog: the
        // shared DownloadDialog (one state / all states) and the delete.
        // One shared dialog, now internal so the first-start offer in
        // MainActivity asks the very same mobile-data question.
        assertTrue(src.contains("internal fun DownloadDialog("))
        assertTrue(
            File("src/main/java/com/katydid/app/MainActivity.kt").readText()
                .contains("DownloadDialog(\n                    title = FirstRunOffer.title("),
        )
        assertTrue(Regex("NightAwareDialog\\(").findAll(src).count() >= 3)
    }

    @Test
    fun `the old map is recreated whole on a release`() {
        val main = File("src/main/java/com/katydid/app/MainActivity.kt").readText()
        assertTrue(main.contains("androidx.compose.runtime.key(mapRelease) {"))
        assertTrue(!main.contains("val mapView = remember(releaseKey)"))
    }
}
