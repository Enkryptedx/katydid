package com.katydid.app

import org.junit.Assert.assertEquals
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
 * Body cameras first, always. A body camera beside you is the thing this app
 * exists to tell you about, and it must not be pushed aside by a louder
 * tracker in someone's bag. Within a family the strongest signal wins, because
 * that is the nearest one. Everything else is counted as "+N more" so it is
 * never silently hidden.
 */
class RadioAlertPriorityTest {

    private fun device(
        key: String,
        category: SignatureCategory,
        rssi: Int = -60,
        lastSeenElapsed: Long = 1_000L,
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
    )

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
}
