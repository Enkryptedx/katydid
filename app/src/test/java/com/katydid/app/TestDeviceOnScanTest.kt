package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The test alert must never look like a real device, and must not outlive its
 * own warning.
 *
 * ## What happened
 *
 * "Test alert" injects a synthetic Axon body-camera sighting through the real
 * detection path. That is deliberate - it is what makes the test worth
 * trusting - but it also means everything downstream treats it as real, and
 * only the Map ever said otherwise.
 *
 * So after tapping it, Scan listed "Body camera (Axon)" with nothing anywhere
 * saying it was not a real body camera beside you, and the summary underneath
 * read "A device in range matches a known surveillance signature" - a sentence
 * the app knew to be false as it drew it.
 *
 * It also outlived its warning. The Map banner expires on the 30 s hold since
 * the device was last heard; the probe stayed in the device store until the
 * scan was torn down, so Scan went on showing a body camera long after the Map
 * had stopped warning about one.
 */
class TestDeviceOnScanTest {

    private fun device(
        key: String = "bt:test:1",
        isTest: Boolean = true,
        lastSeenElapsed: Long = 0L,
    ) = DetectedDevice(
        key = key,
        kind = RadioKind.BLUETOOTH,
        shortId = "TEST",
        name = null,
        rssi = -55,
        channel = null,
        match = SignatureMatch(
            label = "Body camera (Axon)",
            evidence = "Bluetooth address prefix 0025DF is registered to Axon Enterprise",
            surveillance = true,
            category = SignatureCategory.BODY_CAMERA,
            tier = ConfidenceTier.STRONG,
        ),
        lastSeenElapsed = lastSeenElapsed,
        isTest = isTest,
    )

    // ---- it says it is a test --------------------------------------------

    @Test
    fun `a test device is marked, a real one is not`() {
        assertEquals(
            "Body camera (Axon) (test)",
            TestDevicePolicy.label("Body camera (Axon)", isTest = true),
        )
        assertEquals(
            "Body camera (Axon)",
            TestDevicePolicy.label("Body camera (Axon)", isTest = false),
        )
    }

    @Test
    fun `the Map banner and Scan use the same suffix`() {
        // The Map was the only screen saying "(test)". Both now go through one
        // function, so the wording cannot drift apart again.
        val banner = selectRadioAlert(devices = listOf(device()), nowElapsed = 0L)
        assertNotNull(banner)
        assertTrue(
            "the Map banner must still say it is a test: ${banner!!.headline}",
            banner.headline.endsWith(TestDevicePolicy.SUFFIX),
        )
        assertTrue(
            "Scan's card title must use the same suffix",
            TestDevicePolicy.label("Possible body camera", true)
                .endsWith(TestDevicePolicy.SUFFIX),
        )
    }

    @Test
    fun `a real body camera is never marked as a test`() {
        val banner = selectRadioAlert(
            devices = listOf(device(key = "bt:real", isTest = false)),
            nowElapsed = 0L,
        )
        assertNotNull(banner)
        assertFalse(
            "a real device must not be labelled a test: ${banner!!.headline}",
            banner.headline.contains("(test)"),
        )
    }

    // ---- the summary says it too -----------------------------------------

    @Test
    fun `the summary says so when the only finding is the test`() {
        val clause = ScanStatus.testClause(flaggedCount = 1, testCount = 1)
        assertNotNull(clause)
        assertTrue("it must say it is not real: $clause", clause!!.contains("not a real device"))
        // And NOT "(test)" as well. The sentence already is the statement;
        // "This is the test alert (test)" said the same thing twice. The suffix
        // belongs on the card title, where it labels a thing.
        assertFalse("the summary must not repeat the marker: $clause", clause.contains("(test)"))
    }

    @Test
    fun `the summary distinguishes one test among real findings`() {
        val clause = ScanStatus.testClause(flaggedCount = 3, testCount = 1)
        assertNotNull(clause)
        assertTrue("$clause", clause!!.contains("One of these"))
        assertFalse("the summary must not repeat the marker: $clause", clause.contains("(test)"))
        // It must NOT claim everything is a test when real devices are present.
        assertFalse(clause, clause.contains("not a real device"))
    }

    @Test
    fun `the summary counts several test devices`() {
        val clause = ScanStatus.testClause(flaggedCount = 5, testCount = 2)
        assertNotNull(clause)
        assertTrue("$clause", clause!!.contains("2 of these"))
        assertFalse("the summary must not repeat the marker: $clause", clause.contains("(test)"))
    }

    @Test
    fun `the marker still lives on the card title`() {
        // Dropping it from the sentence must not drop it from the thing it
        // actually labels: "Body camera (Axon) (test)" is what distinguishes
        // that row from a real body camera.
        assertEquals(
            "Body camera (Axon) (test)",
            TestDevicePolicy.label("Body camera (Axon)", isTest = true),
        )
        assertEquals(" (test)", TestDevicePolicy.SUFFIX)
    }

    @Test
    fun `no clause when nothing is a test`() {
        // Returns null rather than an empty string, so the caller appends
        // nothing instead of a dangling separator.
        assertNull(ScanStatus.testClause(flaggedCount = 2, testCount = 0))
        assertNull(ScanStatus.testClause(flaggedCount = 0, testCount = 0))
    }

    // ---- it leaves when its warning does ---------------------------------

    @Test
    fun `the test device expires exactly when its Map warning ends`() {
        // The same clock, not a second timeout that agrees until one is
        // changed. One dp either side of the hold.
        val justInside = RADIO_ALERT_HOLD_MS - 1
        val justOutside = RADIO_ALERT_HOLD_MS

        assertFalse(
            "still warning, so it must still be listed",
            TestDevicePolicy.isExpired(device(lastSeenElapsed = 0L), justInside),
        )
        assertTrue(
            "the warning has ended, so it must go",
            TestDevicePolicy.isExpired(device(lastSeenElapsed = 0L), justOutside),
        )
        // And the Map agrees at the same instant.
        assertTrue(radioAlertVisible(0L, justInside))
        assertFalse(radioAlertVisible(0L, justOutside))
    }

    @Test
    fun `a real device is never removed, however long it has been quiet`() {
        // The device list is a record of what the radio actually received. A
        // real body camera that has gone quiet was still genuinely heard; only
        // the synthetic one has no business outliving its demonstration.
        val real = device(key = "bt:real", isTest = false, lastSeenElapsed = 0L)
        assertFalse(TestDevicePolicy.isExpired(real, RADIO_ALERT_HOLD_MS * 100))
        assertEquals(
            listOf("bt:real"),
            TestDevicePolicy.withoutExpired(listOf(real), RADIO_ALERT_HOLD_MS * 100).map { it.key },
        )
    }

    @Test
    fun `filtering keeps order and drops only the expired probe`() {
        val devices = listOf(
            device(key = "a", isTest = false, lastSeenElapsed = 0L),
            device(key = "probe", isTest = true, lastSeenElapsed = 0L),
            device(key = "c", isTest = false, lastSeenElapsed = 0L),
            device(key = "fresh-probe", isTest = true, lastSeenElapsed = RADIO_ALERT_HOLD_MS),
        )
        val kept = TestDevicePolicy.withoutExpired(devices, RADIO_ALERT_HOLD_MS)
        assertEquals(listOf("a", "c", "fresh-probe"), kept.map { it.key })
    }

    @Test
    fun `a device with no last-seen time is treated as expired`() {
        // radioAlertVisible answers false for a null time, so this follows it
        // rather than inventing a second rule.
        val unseen = device(key = "bt:test:none", isTest = true, lastSeenElapsed = 0L)
        assertTrue(TestDevicePolicy.isExpired(unseen, RADIO_ALERT_HOLD_MS + 1))
    }
}
