package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The list says exactly what the owner specified before a download and
 * before a delete, shows the size first, and offers the right buttons for
 * each state of a download.
 */
class StateMapWordingTest {

    private val ky = StateMapCatalog.entry("KY")!!

    @Test
    fun `the two sentences are word for word`() {
        assertEquals(
            "Stays on this phone and works with no internet until you delete it. " +
                "If you delete Katydid, your maps go too.",
            StateMapWording.BEFORE_DOWNLOAD,
        )
        assertEquals(
            "This can't be undone. You'd need internet to download it again.",
            StateMapWording.BEFORE_DELETE,
        )
    }

    @Test
    fun `the size is shown before anything is downloaded`() {
        val line = StateMapWording.statusLine(ky, StateMapStatus.NotInstalled)
        assertTrue(line, line.startsWith("105.7 MB"))
        assertTrue(line, "2026-12-28" in line)
        val none = StateMapWording.statusLine(ky, null)
        assertEquals(line, none)
    }

    @Test
    fun `progress, pause and failure read plainly`() {
        assertEquals(
            "Downloading \u00b7 52.9 MB of 105.7 MB",
            StateMapWording.statusLine(ky, StateMapStatus.Downloading(52_900_000L, ky.sizeBytes)),
        )
        assertEquals("Checking the file\u2026", StateMapWording.statusLine(ky, StateMapStatus.Verifying))
        assertEquals(
            "Connection dropped \u00b7 52.9 MB of 105.7 MB kept",
            StateMapWording.statusLine(ky, StateMapStatus.Paused(52_900_000L, ky.sizeBytes, "Connection dropped")),
        )
        assertEquals("Waiting for WiFi.", StateMapWording.statusLine(ky, StateMapStatus.Failed("Waiting for WiFi.")))
        assertTrue(StateMapWording.statusLine(ky, StateMapStatus.Installed).startsWith("On this phone"))
    }

    @Test
    fun `each state of a download offers the right buttons`() {
        val a = StateMapWording.actions(StateMapStatus.NotInstalled, busyElsewhere = false)
        assertEquals(StateMapWording.Actions(download = true, resume = false, cancel = false, delete = false), a)

        val d = StateMapWording.actions(StateMapStatus.Downloading(1, 2), busyElsewhere = false)
        assertEquals(StateMapWording.Actions(download = false, resume = false, cancel = true, delete = false), d)

        val v = StateMapWording.actions(StateMapStatus.Verifying, busyElsewhere = false)
        assertTrue(v.cancel); assertFalse(v.delete)

        val p = StateMapWording.actions(StateMapStatus.Paused(1, 2, "Cancelled"), busyElsewhere = false)
        assertEquals(StateMapWording.Actions(download = false, resume = true, cancel = false, delete = false), p)

        // Installed: no row-level buttons; each version under the row has its own.
        val i = StateMapWording.actions(StateMapStatus.Installed, busyElsewhere = false)
        assertEquals(StateMapWording.Actions(download = false, resume = false, cancel = false, delete = false), i)

        val f = StateMapWording.actions(StateMapStatus.Failed("x"), busyElsewhere = false)
        assertTrue(f.download); assertFalse(f.delete)
    }

    @Test
    fun `one download at a time - another row cannot start while one runs`() {
        assertFalse(StateMapWording.actions(StateMapStatus.NotInstalled, busyElsewhere = true).download)
        assertFalse(StateMapWording.actions(StateMapStatus.Paused(1, 2, "Cancelled"), busyElsewhere = true).resume)
        // Delete lives on each version row and is never blocked by another
        // download (the per-version buttons do not consult busyElsewhere).
        assertFalse(StateMapWording.actions(StateMapStatus.Installed, busyElsewhere = true).download)
    }

    @Test
    fun `WiFi-only is stated on the list`() {
        assertTrue(StateMapWording.WIFI_NOTE.contains("WiFi only"))
    }
}
