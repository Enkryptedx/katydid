package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** Item 4: one offer on a brand new install, and "Not now" is final. */
@RunWith(RobolectricTestRunner::class)
class FirstRunOfferTest {

    @Test
    fun `a brand new install in a published state gets the offer`() {
        assertTrue(
            FirstRunOffer.shouldOffer(
                alreadyAsked = false, anyStateInstalled = false, stateCode = "IN", statePublished = true,
            ),
        )
    }

    @Test
    fun `Not now is never asked again`() {
        assertFalse(
            FirstRunOffer.shouldOffer(
                alreadyAsked = true, anyStateInstalled = false, stateCode = "IN", statePublished = true,
            ),
        )
    }

    @Test
    fun `nothing to offer when a map is already here, the state is unknown, or it is not published`() {
        assertFalse(
            FirstRunOffer.shouldOffer(
                alreadyAsked = false, anyStateInstalled = true, stateCode = "IN", statePublished = true,
            ),
        )
        assertFalse(
            FirstRunOffer.shouldOffer(
                alreadyAsked = false, anyStateInstalled = false, stateCode = null, statePublished = true,
            ),
        )
        assertFalse(
            FirstRunOffer.shouldOffer(
                alreadyAsked = false, anyStateInstalled = false, stateCode = "PR", statePublished = false,
            ),
        )
    }

    @Test
    fun `the question carries the size`() {
        val indiana = StateMapCatalog.entry("IN")!!
        val title = FirstRunOffer.title(indiana.name, indiana.sizeBytes)
        assertEquals("Get the Indiana map (137.7 MB)?", title)
        assertTrue(FirstRunOffer.BODY.contains("no internet"))
    }

    @Test
    fun `the answer survives a restart`() {
        val context: android.content.Context = org.robolectric.RuntimeEnvironment.getApplication()
        context.getSharedPreferences("katydid_settings", android.content.Context.MODE_PRIVATE)
            .edit().clear().commit()
        assertFalse(Settings.stateOfferAsked(context))
        val settings = SettingsState(context)
        assertFalse(settings.stateOfferAsked)
        settings.markStateOfferAsked()
        assertTrue(settings.stateOfferAsked)
        // A fresh read, as a later start would do.
        assertTrue(Settings.stateOfferAsked(context))
        assertTrue(SettingsState(context).stateOfferAsked)
    }

    @Test
    fun `the map screen asks once, on the phone, with the same question as any download`() {
        val main = File("src/main/java/com/katydid/app/MainActivity.kt").readText()
        // Marked the moment it is shown.
        assertTrue(main.contains("firstRunOffer = entry\n        settings.markStateOfferAsked()"))
        // Which state, from the outlines in the APK - not from the network.
        assertTrue(main.contains("stateCode = code,"))
        assertTrue(main.contains("val suggestedState = remember(userLocation) {"))
        assertTrue(main.contains("StateOutlines.load(context)?.stateAt("))
        // The same dialog as every other download, so the mobile data question is the same one.
        assertTrue(main.contains("DownloadDialog(\n                    title = FirstRunOffer.title("))
        assertTrue(main.contains("metered = firstRunMetered,"))
        assertTrue(main.contains("StateMapDownloader.networkState(context).metered"))
        // "Not now" just closes it; nothing is downloaded.
        assertTrue(main.contains("onDismiss = { firstRunOffer = null },"))
    }
}
