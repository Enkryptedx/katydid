package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Item 3: four plain answers about working with no internet, read from real things. */
class OfflineReadyTest {

    private fun facts(
        cameraCount: Int? = 199_517,
        cameraDate: String? = "2026-12-28",
        cameraBuiltIn: Boolean = true,
        stateCode: String? = "IN",
        stateName: String? = "Indiana",
        stateInstalled: Boolean = true,
        statePublished: Boolean = true,
        locationGranted: Boolean = true,
        locationProviderEnabled: Boolean = true,
        followingSetUp: Boolean = true,
        followingOn: Boolean = true,
    ) = OfflineReady.Facts(
        cameraCount, cameraDate, cameraBuiltIn, stateCode, stateName,
        stateInstalled, statePublished, locationGranted, locationProviderEnabled, followingSetUp,
        followingOn,
    )

    @Test
    fun `four rows, in order`() {
        val titles = OfflineReady.rows(facts()).map { it.title }
        assertEquals(
            listOf("Camera list", "Street map for where you are", "Camera alerts", "Following"),
            titles,
        )
        assertTrue(OfflineReady.allReady(facts()))
    }

    @Test
    fun `the camera list says how many and how old, and where it came from`() {
        val row = OfflineReady.rows(facts())[0]
        assertTrue(row.ready)
        assertEquals("199,517 cameras on this phone, 2026-12-28 (built in)", row.status)
        assertNull(row.fix)
        // A downloaded list does not claim to be built in.
        assertEquals(
            "199,517 cameras on this phone, 2026-12-29",
            OfflineReady.rows(facts(cameraBuiltIn = false, cameraDate = "2026-12-29"))[0].status,
        )
        // None loaded: one button to fix it.
        val none = OfflineReady.rows(facts(cameraCount = null, cameraDate = null))[0]
        assertFalse(none.ready)
        assertEquals(OfflineReady.Fix.UPDATE_CAMERAS, none.fix)
        assertEquals("Load the list", none.fixLabel)
    }

    @Test
    fun `the state map offers the state you are actually in`() {
        assertTrue(OfflineReady.rows(facts())[1].ready)
        assertEquals("Indiana is on this phone", OfflineReady.rows(facts())[1].status)

        val missing = OfflineReady.rows(facts(stateInstalled = false))[1]
        assertFalse(missing.ready)
        assertEquals("Indiana is not downloaded", missing.status)
        assertEquals(OfflineReady.Fix.GET_STATE_MAP, missing.fix)
        assertEquals("Get the Indiana map", missing.fixLabel)

        // No fix yet: nothing to offer, and no button that would guess.
        val nowhere = OfflineReady.rows(facts(stateCode = null, stateName = null, stateInstalled = false))[1]
        assertFalse(nowhere.ready)
        assertEquals("Waiting for a location", nowhere.status)
        assertNull(nowhere.fix)

        // Somewhere Katydid does not publish: say so rather than offer nothing.
        val unpublished = OfflineReady.rows(
            facts(stateCode = "PR", stateName = "Puerto Rico", stateInstalled = false, statePublished = false),
        )[1]
        assertFalse(unpublished.ready)
        assertEquals("Puerto Rico is not published yet", unpublished.status)
        assertNull(unpublished.fix)
    }

    @Test
    fun `alerts name the one thing in the way`() {
        assertEquals("On, and they work with no internet", OfflineReady.rows(facts())[2].status)

        val noPermission = OfflineReady.rows(facts(locationGranted = false))[2]
        assertEquals(OfflineReady.Fix.ALLOW_LOCATION, noPermission.fix)
        assertEquals("Allow location", noPermission.fixLabel)

        val providerOff = OfflineReady.rows(facts(locationProviderEnabled = false))[2]
        assertEquals(OfflineReady.Fix.OPEN_LOCATION_SETTINGS, providerOff.fix)
        assertEquals("Open location settings", providerOff.fixLabel)

        val noList = OfflineReady.rows(facts(cameraCount = 0))[2]
        assertEquals(OfflineReady.Fix.UPDATE_CAMERAS, noList.fix)

        // Permission comes first: it is the one that stops everything.
        val both = OfflineReady.rows(facts(locationGranted = false, cameraCount = null))[2]
        assertEquals(OfflineReady.Fix.ALLOW_LOCATION, both.fix)
    }

    @Test
    fun `Following only claims to watch when it is switched on`() {
        // Set up AND on: it really is watching.
        val on = OfflineReady.rows(facts())[3]
        assertTrue(on.ready)
        assertEquals("Switched on, and it watches for tags with no internet", on.status)
        // Set up but switched off: a record on disk is not a thing running.
        val off = OfflineReady.rows(facts(followingOn = false))[3]
        assertFalse(off.ready)
        assertEquals("Set up, but switched off", off.status)
        assertEquals(OfflineReady.Fix.SET_UP_FOLLOWING, off.fix)
        assertTrue(off.status, !off.status.contains("watches for tags"))
        assertFalse(OfflineReady.allReady(facts(followingOn = false)))
    }

    @Test
    fun `Following is set up or it is not`() {
        assertTrue(OfflineReady.rows(facts())[3].ready)
        val missing = OfflineReady.rows(facts(followingSetUp = false))[3]
        assertFalse(missing.ready)
        assertEquals("Not set up", missing.status)
        assertEquals(OfflineReady.Fix.SET_UP_FOLLOWING, missing.fix)
        assertEquals("Set up Following", missing.fixLabel)
        assertFalse(OfflineReady.allReady(facts(followingSetUp = false)))
    }

    @Test
    fun `never the word clear`() {
        val said = mutableListOf(OfflineReady.TITLE, OfflineReady.SUBTITLE)
        for (count in listOf(null, 0, 199_517)) {
            for (installed in listOf(true, false)) {
                for (published in listOf(true, false)) {
                    for (granted in listOf(true, false)) {
                        for (provider in listOf(true, false)) {
                            for (following in listOf(true, false)) {
                                for (code in listOf(null, "IN")) {
                                    OfflineReady.rows(
                                        facts(
                                            cameraCount = count, stateCode = code,
                                            stateName = code?.let { "Indiana" },
                                            stateInstalled = installed, statePublished = published,
                                            locationGranted = granted, locationProviderEnabled = provider,
                                            followingSetUp = following,
                                        ),
                                    ).forEach { said += listOf(it.title, it.status, it.fixLabel ?: "") }
                                }
                            }
                        }
                    }
                }
            }
        }
        val offenders = said.filter { it.contains("clear", ignoreCase = true) }
        assertTrue("the word 'clear' is used: $offenders", offenders.isEmpty())
        // And nowhere in this section's own source, either. (Elsewhere the
        // word is pre-existing and not ours to change this round: the alert
        // level is called "Clear", and alerts must not change.)
        for (name in listOf("OfflineReady.kt")) {
            val text = File("src/main/java/com/katydid/app/$name").readText()
            val strings = Regex("\"(?:[^\"\\\\]|\\\\.)*\"").findAll(text).map { it.value }
            val offending = strings.filter { it.contains("clear", ignoreCase = true) }.toList()
            assertTrue("$name says 'clear': $offending", offending.isEmpty())
        }
        // The one place this round introduced it has been renamed.
        assertFalse(File("src/main/java/com/katydid/app/StateMapsScreen.kt").readText().contains("Clear search"))
    }

    @Test
    fun `the facts are read from real things, not from a flag`() {
        val main = File("src/main/java/com/katydid/app/MainActivity.kt").readText()
        assertTrue(main.contains("java.io.File(context.filesDir, FollowMeFiles.RECORD).exists()"))
        assertTrue(main.contains("stateMaps.store.installedCodes()"))
        assertTrue(main.contains("cameraCount = index?.size"))
        assertTrue(main.contains("locationProviderEnabled = providerEnabled"))
        // One button each, wired to a real action.
        for (fix in OfflineReady.Fix.entries) assertTrue(fix.name, main.contains("OfflineReady.Fix.${fix.name} ->"))
        assertEquals("followme.enc", FollowMeFiles.RECORD)
    }
}
