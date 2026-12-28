package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Which alert the Map shows when several are active.
 *
 * ## The bug
 *
 * The Map held ONE device. The second alert overwrote the first, so a tile
 * tracker arriving after a body camera replaced it outright - the more serious
 * warning evicted by the less serious one, with nothing on screen to say it
 * had happened.
 *
 * ## The order
 *
 * Real before test, first and absolutely. Then body cameras - a body camera
 * beside you is the thing this app exists to tell you about, and it must not
 * be pushed aside by a louder tracker in someone's bag. Within a family the
 * strongest signal wins, because that is the nearest one. Everything else is
 * counted as "+N more" so it is never silently hidden.
 */
class RadioAlertPriorityTest {

    private fun device(
        key: String,
        category: SignatureCategory,
        rssi: Int = -60,
        lastSeenElapsed: Long = 1_000L,
        isTest: Boolean = false,
    ) = DetectedDevice(
        key = key,
        kind = RadioKind.BLUETOOTH,
        shortId = key.takeLast(4),
        name = null,
        rssi = rssi,
        channel = null,
        match = SignatureMatch(
            label = "Something",
            evidence = "test",
            surveillance = true,
            category = category,
            tier = ConfidenceTier.STRONG,
        ),
        lastSeenElapsed = lastSeenElapsed,
        isTest = isTest,
    )

    /** The Test alert button's synthetic advertisement: body camera, -55 dBm. */
    private fun testAlert(key: String = "bt:test:1", rssi: Int = -55) =
        device(key, SignatureCategory.BODY_CAMERA, rssi = rssi, isTest = true)

    private val now = 2_000L

    // ---- body cameras always come first ---------------------------------

    @Test
    fun `a body camera beats a tracker even when the tracker is louder`() {
        val banner = selectRadioAlert(
            devices = listOf(
                device("bt:tile", SignatureCategory.TRACKER, rssi = -40),
                device("bt:axon", SignatureCategory.BODY_CAMERA, rssi = -90),
            ),
            nowElapsed = now,
        )
        assertNotNull(banner)
        assertEquals("bt:axon", banner!!.deviceKey)
        assertEquals("Possible body camera nearby", banner.headline)
    }

    @Test
    fun `order of arrival does not decide it`() {
        // The eviction bug was order-dependent: whichever alert fired last
        // won. Both orderings must now pick the body camera.
        val first = selectRadioAlert(
            listOf(
                device("bt:axon", SignatureCategory.BODY_CAMERA, rssi = -90),
                device("bt:tile", SignatureCategory.TRACKER, rssi = -40),
            ),
            now,
        )
        val second = selectRadioAlert(
            listOf(
                device("bt:tile", SignatureCategory.TRACKER, rssi = -40),
                device("bt:axon", SignatureCategory.BODY_CAMERA, rssi = -90),
            ),
            now,
        )
        assertEquals("bt:axon", first!!.deviceKey)
        assertEquals("bt:axon", second!!.deviceKey)
    }

    @Test
    fun `the strongest body camera wins when there are two`() {
        val banner = selectRadioAlert(
            listOf(
                device("bt:far", SignatureCategory.BODY_CAMERA, rssi = -95),
                device("bt:near", SignatureCategory.BODY_CAMERA, rssi = -45),
            ),
            now,
        )
        assertEquals("bt:near", banner!!.deviceKey)
    }

    @Test
    fun `with no body camera the strongest alert wins`() {
        val banner = selectRadioAlert(
            listOf(
                device("bt:weak", SignatureCategory.TRACKER, rssi = -95),
                device("bt:strong", SignatureCategory.RECORDING_GLASSES, rssi = -45),
            ),
            now,
        )
        assertEquals("bt:strong", banner!!.deviceKey)
    }

    // ---- nothing is silently hidden -------------------------------------

    @Test
    fun `a second active alert is counted, not dropped`() {
        val banner = selectRadioAlert(
            listOf(
                device("bt:axon", SignatureCategory.BODY_CAMERA),
                device("bt:tile", SignatureCategory.TRACKER),
            ),
            now,
        )
        assertEquals(1, banner!!.othersCount)
        assertTrue(banner.detailWithOthers(), banner.detailWithOthers().endsWith("+1 more"))
    }

    @Test
    fun `three alerts read as plus two more`() {
        val banner = selectRadioAlert(
            listOf(
                device("bt:axon", SignatureCategory.BODY_CAMERA),
                device("bt:tile", SignatureCategory.TRACKER),
                device("bt:glass", SignatureCategory.RECORDING_GLASSES),
            ),
            now,
        )
        assertEquals(2, banner!!.othersCount)
        assertTrue(banner.detailWithOthers().endsWith("+2 more"))
    }

    @Test
    fun `a lone alert says nothing about others`() {
        val banner = selectRadioAlert(
            listOf(device("bt:axon", SignatureCategory.BODY_CAMERA)),
            now,
        )
        assertEquals(0, banner!!.othersCount)
        assertEquals(banner.detail, banner.detailWithOthers())
        assertTrue(banner.detailWithOthers(), !banner.detailWithOthers().contains("more"))
    }

    // ---- what counts as active ------------------------------------------

    @Test
    fun `an expired alert is neither shown nor counted`() {
        val banner = selectRadioAlert(
            listOf(
                device("bt:axon", SignatureCategory.BODY_CAMERA, lastSeenElapsed = 1_000L),
                // Went quiet long enough ago that its hold has run out.
                device("bt:old", SignatureCategory.TRACKER, lastSeenElapsed = 1_000L - RADIO_ALERT_HOLD_MS - 5_000L),
            ),
            nowElapsed = 1_500L,
        )
        assertEquals("bt:axon", banner!!.deviceKey)
        assertEquals("an expired alert must not inflate the count", 0, banner.othersCount)
    }

    @Test
    fun `informational families are excluded entirely`() {
        // A shop's label printer is listed on Scan and must never reach the
        // Map, nor pad the "+N more" count.
        val banner = selectRadioAlert(
            listOf(
                device("bt:axon", SignatureCategory.BODY_CAMERA),
                device("bt:zebra", SignatureCategory.MOBILE_PRINTER),
                device("bt:ring", SignatureCategory.HOME_CAMERA),
            ),
            now,
        )
        assertEquals("bt:axon", banner!!.deviceKey)
        assertEquals(0, banner.othersCount)
    }

    @Test
    fun `no active alerts means no banner`() {
        assertNull(selectRadioAlert(emptyList(), now))
        assertNull(
            selectRadioAlert(listOf(device("bt:zebra", SignatureCategory.MOBILE_PRINTER)), now),
        )
    }

    // ---- REAL BEFORE TEST ------------------------------------------------
    //
    // The synthetic advertisement is built at a fixed -55 dBm, stronger than
    // most genuine detections ever produce. Signal strength being the
    // tie-break inside a family therefore let a tapped test take the banner
    // off a real body camera across the room.

    @Test
    fun `a test never outranks a real body camera, however much louder`() {
        val banner = selectRadioAlert(
            listOf(
                testAlert(rssi = -30),
                device("bt:axon", SignatureCategory.BODY_CAMERA, rssi = -95),
            ),
            now,
        )
        assertEquals("bt:axon", banner!!.deviceKey)
        assertFalse("the real detection must not be labelled a test", banner.isTest)
        assertFalse(banner.headline, banner.headline.contains("(test)"))
    }

    @Test
    fun `arrival order does not let a test win either`() {
        val first = selectRadioAlert(
            listOf(device("bt:axon", SignatureCategory.BODY_CAMERA, rssi = -95), testAlert(rssi = -30)),
            now,
        )
        val second = selectRadioAlert(
            listOf(testAlert(rssi = -30), device("bt:axon", SignatureCategory.BODY_CAMERA, rssi = -95)),
            now,
        )
        assertEquals("bt:axon", first!!.deviceKey)
        assertEquals("bt:axon", second!!.deviceKey)
    }

    @Test
    fun `a real tracker also comes before a test body camera`() {
        // "Real devices always come first" is the top key, above the family
        // order: a genuine detection of anything that alerts is a fact about
        // the world, and the test is a synthetic the user caused themselves.
        val banner = selectRadioAlert(
            listOf(testAlert(rssi = -30), device("bt:tile", SignatureCategory.TRACKER, rssi = -90)),
            now,
        )
        assertEquals("bt:tile", banner!!.deviceKey)
        assertFalse(banner.isTest)
    }

    @Test
    fun `a test on its own still shows, and still says test`() {
        // The button has to prove the whole path, so with nothing real around
        // it must absolutely still raise the banner.
        val banner = selectRadioAlert(listOf(testAlert()), now)
        assertNotNull(banner)
        assertTrue(banner!!.isTest)
        assertTrue(banner.headline, banner.headline.endsWith("(test)"))
        assertEquals(0, banner.othersCount)
    }

    // ---- tests never pad "+N more" ---------------------------------------

    @Test
    fun `a test does not count as another device out there`() {
        // "+1 more" is read as another thing in the street. Sending someone
        // looking for a device that exists only because they pressed a button
        // is the same lie as a fake banner.
        val banner = selectRadioAlert(
            listOf(device("bt:axon", SignatureCategory.BODY_CAMERA, rssi = -70), testAlert()),
            now,
        )
        assertEquals("bt:axon", banner!!.deviceKey)
        assertEquals(0, banner.othersCount)
        assertFalse(banner.detailWithOthers(), banner.detailWithOthers().contains("more"))
    }

    @Test
    fun `several tests still count for nothing`() {
        val banner = selectRadioAlert(
            listOf(
                device("bt:axon", SignatureCategory.BODY_CAMERA, rssi = -70),
                testAlert("bt:test:1"),
                testAlert("bt:test:2"),
                testAlert("bt:test:3"),
            ),
            now,
        )
        assertEquals("bt:axon", banner!!.deviceKey)
        assertEquals(0, banner.othersCount)
    }

    @Test
    fun `real devices behind a test banner are still counted`() {
        // The test is chosen only because nothing real is active... but if
        // something real IS active it wins, so the only way a test is on
        // screen is with no real device behind it. Belt and braces: the count
        // excludes the chosen device by identity, never by subtracting one.
        val banner = selectRadioAlert(
            listOf(
                device("bt:axon", SignatureCategory.BODY_CAMERA, rssi = -70),
                device("bt:tile", SignatureCategory.TRACKER, rssi = -80),
                testAlert(),
            ),
            now,
        )
        assertEquals("bt:axon", banner!!.deviceKey)
        assertEquals("the real tracker still counts, the test does not", 1, banner.othersCount)
    }

    @Test
    fun `an expired test is not counted either`() {
        val banner = selectRadioAlert(
            listOf(
                device("bt:axon", SignatureCategory.BODY_CAMERA, lastSeenElapsed = 1_000L),
                testAlert().copy(lastSeenElapsed = 1_000L - RADIO_ALERT_HOLD_MS - 5_000L),
            ),
            nowElapsed = 1_500L,
        )
        assertEquals("bt:axon", banner!!.deviceKey)
        assertEquals(0, banner.othersCount)
    }
}
