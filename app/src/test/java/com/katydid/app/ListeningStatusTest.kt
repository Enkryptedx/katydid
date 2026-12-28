package com.katydid.app

import com.katydid.app.design.ChipTone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Whether the app claims to be listening, and whether that claim is true.
 *
 * ## Two opposite lies, in two consecutive builds
 *
 * vc61 decided this from `RadioScanState.scanning`, which follows the 8 s on /
 * 7 s off duty cycle - so a perfectly healthy scan announced "Scanning is
 * paused" for seven seconds in every fifteen.
 *
 * vc62 removed that branch and said "Listening." unconditionally, which then
 * kept claiming to listen with Bluetooth switched off, permission denied, or
 * the scan refused by the platform.
 *
 * Neither the duty cycle nor a fixed string can answer the question. The
 * radios can, so the answer is derived from them - once - and the subline, the
 * chip and the icon all read that one value.
 */
class ListeningStatusTest {

    private val ready = RadioAvailability.READY
    private val off = RadioAvailability.RADIO_OFF
    private val denied = RadioAvailability.NEEDS_PERMISSION
    private val unsupported = RadioAvailability.UNSUPPORTED

    // ---- the healthy case, including the rest phase ---------------------

    @Test
    fun `both radios usable reads as listening`() {
        val status = resolveListening(ready, ready)
        assertEquals(ListeningKind.LISTENING, status.kind)
        assertEquals("listening", status.chipLabel)
        assertTrue(status.listening)
        assertTrue(status.message.startsWith("Listening."))
    }

    @Test
    fun `the rest phase of the duty cycle still reads as listening`() {
        // The whole point. resolveListening takes no scanning flag at all, so
        // there is no way for the 7 s gap between windows to reach it. If a
        // future change adds one, this test is where it has to be argued.
        val duringWindow = resolveListening(ready, ready)
        val duringRest = resolveListening(ready, ready)
        assertEquals(duringWindow, duringRest)
        assertEquals(ListeningKind.LISTENING, duringRest.kind)
        assertEquals("listening", duringRest.chipLabel)
    }

    @Test
    fun `listening never promises an empty room`() {
        // Even at its most healthy, the line admits the blind spots.
        val message = resolveListening(ready, ready).message
        assertTrue(message, message.contains("silent") || message.contains("can't be identified"))
    }

    // ---- exactly what is wrong, named ----------------------------------

    @Test
    fun `bluetooth off is named, not hidden behind 'listening'`() {
        val status = resolveListening(off, ready)
        assertEquals(ListeningKind.PARTIAL, status.kind)
        assertEquals("partly listening", status.chipLabel)
        assertTrue(status.message, status.message.contains("Bluetooth is off"))
        // And it says what IS still working, so the user knows the shape of
        // the gap rather than just that there is one.
        assertTrue(status.message, status.message.contains("WiFi only"))
    }

    @Test
    fun `wifi off names wifi and says bluetooth still works`() {
        val status = resolveListening(ready, off)
        assertEquals(ListeningKind.PARTIAL, status.kind)
        assertTrue(status.message, status.message.contains("WiFi is off"))
        assertTrue(status.message, status.message.contains("Bluetooth only"))
    }

    @Test
    fun `permission denied is named as a permission problem`() {
        val status = resolveListening(denied, ready)
        assertTrue(
            status.message,
            status.message.contains("Bluetooth permission is denied"),
        )
    }

    @Test
    fun `a refused scan is named, and is not the same as the rest phase`() {
        // start() coming back false is a platform refusal. The rest phase is
        // not a refusal and must never be reported as one.
        val refused = resolveListening(ready, ready, bluetoothFailed = true)
        assertEquals(ListeningKind.PARTIAL, refused.kind)
        assertTrue(refused.message, refused.message.contains("refused"))
    }

    @Test
    fun `hardware that cannot scan says so plainly`() {
        val status = resolveListening(unsupported, ready)
        assertTrue(
            status.message,
            status.message.contains("no Bluetooth scanner"),
        )
    }

    // ---- nothing working at all -----------------------------------------

    @Test
    fun `both radios off reads as not listening and names both`() {
        val status = resolveListening(off, off)
        assertEquals(ListeningKind.NOT_LISTENING, status.kind)
        assertEquals("not listening", status.chipLabel)
        assertFalse(status.listening)
        assertTrue(status.message, status.message.startsWith("Not listening:"))
    }

    @Test
    fun `two different faults are both reported`() {
        // Fixing one still leaves the user half deaf; they should know that
        // before they trust the screen.
        val status = resolveListening(off, denied)
        assertEquals(ListeningKind.NOT_LISTENING, status.kind)
        assertTrue(status.message, status.message.contains("Bluetooth is off"))
        assertTrue(status.message, status.message.contains("WiFi permission is denied"))
    }

    @Test
    fun `both radios are named even when the fault is the same kind`() {
        // Deliberately NOT de-duplicated. My first attempt asserted the
        // opposite and failed, which was the test being wrong rather than the
        // code: each fault names its own radio, so "Bluetooth is off" and
        // "WiFi is off" are never the same string. Collapsing them would hide
        // a whole radio, and which radio is dead is the part that matters -
        // body cameras are found over Bluetooth.
        assertEquals(
            "Not listening: Bluetooth is off, and WiFi is off",
            resolveListening(off, off).message,
        )
    }

    @Test
    fun `not listening never reads as a clear or an all-clear`() {
        for (bluetooth in listOf(off, denied, unsupported)) {
            for (wifi in listOf(off, denied, unsupported)) {
                val status = resolveListening(bluetooth, wifi)
                assertFalse(status.listening)
                assertFalse(
                    status.message,
                    status.message.contains("Nothing", ignoreCase = true),
                )
                assertFalse(status.message, status.message.contains("clear", ignoreCase = true))
            }
        }
    }

    // ---- the fault wording itself ---------------------------------------

    @Test
    fun `a usable radio reports no fault`() {
        assertEquals(null, radioFault("Bluetooth", ready, failed = false))
    }

    @Test
    fun `availability outranks a stale failure flag`() {
        // If the radio is off, "the scan was refused" is the less useful
        // truth: switching Bluetooth on is the action, so that is what it says.
        assertEquals("Bluetooth is off", radioFault("Bluetooth", off, failed = true))
    }

    // ---- ONE chip, shared by Scan and the Map ---------------------------
    //
    // The Map's top chrome rendered RadioScanState.scanning directly and so
    // showed "paused" for seven seconds in every fifteen - seen on the Map in
    // vc64 - while the Scan screen beside it said "listening". Worse, it said
    // "scanning" with Bluetooth switched off, because a duty-cycle flag cannot
    // know whether a radio is even on. Both screens now render listeningChip
    // from the single resolved status.

    @Test
    fun `the chip says listening in green when both radios are usable`() {
        val chip = listeningChip(resolveListening(ready, ready))
        assertEquals("listening", chip.label)
        assertEquals(ChipTone.GREEN, chip.tone)
    }

    @Test
    fun `the chip never says paused or scanning`() {
        // The two words that came from the duty cycle. "Paused" was a lie
        // about a healthy scan; "scanning" was a lie about a dead radio.
        for (bluetooth in listOf(ready, off, denied, unsupported)) {
            for (wifi in listOf(ready, off, denied, unsupported)) {
                val chip = listeningChip(resolveListening(bluetooth, wifi))
                assertNotEquals("paused", chip.label)
                assertNotEquals("scanning", chip.label)
                assertTrue(chip.label, chip.label.contains("listening"))
            }
        }
    }

    @Test
    fun `a dead radio never reads as a healthy green chip`() {
        assertEquals(ChipTone.RED, listeningChip(resolveListening(off, off)).tone)
        assertEquals("not listening", listeningChip(resolveListening(off, off)).label)
        // One radio down is amber, not green: half deaf is not healthy, and
        // body cameras are found over Bluetooth.
        assertEquals(ChipTone.AMBER, listeningChip(resolveListening(off, ready)).tone)
        assertEquals(ChipTone.AMBER, listeningChip(resolveListening(ready, off)).tone)
        assertEquals("partly listening", listeningChip(resolveListening(off, ready)).label)
    }

    @Test
    fun `the tone follows the kind for every reachable state`() {
        // The mapping lives in exactly one function, so this is the whole of
        // it - there is no second copy on another screen to drift.
        for (bluetooth in listOf(ready, off, denied, unsupported)) {
            for (wifi in listOf(ready, off, denied, unsupported)) {
                val status = resolveListening(bluetooth, wifi)
                val chip = listeningChip(status)
                assertEquals(status.chipLabel, chip.label)
                val expected = when (status.kind) {
                    ListeningKind.LISTENING -> ChipTone.GREEN
                    ListeningKind.PARTIAL -> ChipTone.AMBER
                    ListeningKind.NOT_LISTENING -> ChipTone.RED
                }
                assertEquals(status.message, expected, chip.tone)
            }
        }
    }
}
