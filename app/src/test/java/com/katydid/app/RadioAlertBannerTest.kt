package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Map's warning for an alerting radio match.
 *
 * A police car sat beside the owner at a light with the Map open and nothing
 * showed. The detection itself worked - matched, flagged, buzzed - but the
 * buzz was the entire output, and the Map is the screen you look at while
 * driving.
 *
 * ## Why the hold is measured from the LAST sighting
 *
 * The first version expired 30 s after the alert fired, which meant the
 * warning vanished while the device was still sitting beside you
 * transmitting - precisely the situation it exists for. A police car at a long
 * light outlasts 30 seconds easily. It is now 30 s of grace after the device
 * was last *heard*, which also absorbs the 7 s rest phase of the duty cycle.
 */
class RadioAlertBannerTest {

    private fun device(
        key: String = "bt:axon",
        match: SignatureMatch?,
        rssi: Int = -55,
        lastSeenElapsed: Long = 0L,
        isTest: Boolean = false,
    ) = DetectedDevice(
        key = key,
        kind = RadioKind.BLUETOOTH,
        shortId = "AX0N",
        name = null,
        rssi = rssi,
        channel = null,
        match = match,
        lastSeenElapsed = lastSeenElapsed,
        isTest = isTest,
    )

    private fun match(
        category: SignatureCategory,
        label: String = "Body camera (Axon)",
    ) = SignatureMatch(
        label = label,
        evidence = "Bluetooth address prefix 0025DF is registered to Axon Enterprise",
        surveillance = true,
        category = category,
        tier = ConfidenceTier.STRONG,
    )

    // ---- the wording rule ----------------------------------------------

    @Test
    fun `a body camera says possible body camera, never police`() {
        val headline = radioAlertHeadline(match(SignatureCategory.BODY_CAMERA))
        assertEquals("Possible body camera nearby", headline)
        // The app matched an IEEE registration on a radio advertisement; it
        // did not see a police officer. An Axon camera can sit in a locker, a
        // pawn shop or a film crew's kit bag.
        assertFalse(headline, headline.contains("police", ignoreCase = true))
    }

    @Test
    fun `no alerting family ever claims to have seen police`() {
        for (category in SignatureCategory.entries.filter { it.alerts }) {
            val headline = radioAlertHeadline(match(category, label = "Something"))
            assertFalse(headline, headline.contains("police", ignoreCase = true))
            assertTrue(headline, headline.startsWith("Possible "))
            assertTrue(headline, headline.endsWith(" nearby"))
        }
    }

    @Test
    fun `every headline hedges rather than asserting`() {
        assertTrue(radioAlertHeadline(null).startsWith("Possible "))
        assertEquals(
            "Possible recording glasses nearby",
            radioAlertHeadline(match(SignatureCategory.RECORDING_GLASSES)),
        )
        assertEquals(
            "Possible card skimmer nearby",
            radioAlertHeadline(match(SignatureCategory.CARD_SKIMMER)),
        )
    }

    // ---- what it says -----------------------------------------------------

    @Test
    fun `the detail gives signal strength and when it was last heard`() {
        assertEquals("Strong signal · heard just now", radioAlertDetail(-50, 0L))
        assertEquals("Strong signal · heard 12s ago", radioAlertDetail(-50, 12_000L))
        assertEquals("Weak signal · heard 2 min ago", radioAlertDetail(-95, 125_000L))
    }

    @Test
    fun `a negative age cannot produce a nonsense string`() {
        // Clock skew between the sighting stamp and the tick must not print
        // "heard -3s ago".
        assertTrue(radioAlertDetail(-50, -4_000L).contains("just now"))
    }

    // ---- the hold follows the device, not the first alert ----------------

    @Test
    fun `a device still being heard keeps the banner up indefinitely`() {
        // THE item-2 bug. The alert fired long ago, but the device is still
        // advertising, so lastSeenElapsed keeps advancing and the warning
        // must stay up. Five minutes of a long light:
        for (minute in 1..5) {
            val heardAt = minute * 60_000L
            val banner = buildRadioAlertBanner(
                device = device(match = match(SignatureCategory.BODY_CAMERA), lastSeenElapsed = heardAt),
                nowElapsed = heardAt + 500L,
            )
            assertNotNull("still in range at minute $minute", banner)
        }
    }

    @Test
    fun `the rest phase of the duty cycle cannot make it flicker`() {
        // No advertisements arrive during the 7 s rest, so the age grows to
        // 7 s and then resets. The hold has to comfortably exceed that gap or
        // the banner would blink in time with the scan window.
        assertTrue(RADIO_ALERT_HOLD_MS > 7_000L)
        val banner = buildRadioAlertBanner(
            device = device(match = match(SignatureCategory.BODY_CAMERA), lastSeenElapsed = 10_000L),
            nowElapsed = 17_000L,
        )
        assertNotNull("a 7 s gap must not clear the banner", banner)
    }

    @Test
    fun `the banner clears thirty seconds after the device goes quiet`() {
        val quietAt = 10_000L
        assertNotNull(
            buildRadioAlertBanner(
                device = device(match = match(SignatureCategory.BODY_CAMERA), lastSeenElapsed = quietAt),
                nowElapsed = quietAt + RADIO_ALERT_HOLD_MS - 1L,
            ),
        )
        assertNull(
            buildRadioAlertBanner(
                device = device(match = match(SignatureCategory.BODY_CAMERA), lastSeenElapsed = quietAt),
                nowElapsed = quietAt + RADIO_ALERT_HOLD_MS + 1L,
            ),
        )
    }

    @Test
    fun `the hold is at least thirty seconds`() {
        assertEquals(30_000L, RADIO_ALERT_HOLD_MS)
        assertTrue(radioAlertVisible(lastHeardElapsed = 1_000L, nowElapsed = 1_000L))
        assertTrue(radioAlertVisible(lastHeardElapsed = 1_000L, nowElapsed = 30_000L))
        assertFalse(radioAlertVisible(lastHeardElapsed = 1_000L, nowElapsed = 31_001L))
    }

    @Test
    fun `nothing heard means no banner`() {
        assertFalse(radioAlertVisible(lastHeardElapsed = null, nowElapsed = 50_000L))
    }

    // ---- what reaches the Map ---------------------------------------------

    @Test
    fun `an alerting match becomes a banner carrying its device key`() {
        val banner = buildRadioAlertBanner(
            device = device(match = match(SignatureCategory.BODY_CAMERA), lastSeenElapsed = 1_000L),
            nowElapsed = 4_000L,
        )
        assertNotNull(banner)
        assertEquals("Possible body camera nearby", banner!!.headline)
        // The key is what lets the tap open the right row on Scan.
        assertEquals("bt:axon", banner.deviceKey)
        assertTrue(banner.detail, banner.detail.contains("signal"))
    }

    @Test
    fun `an informational family never reaches the Map`() {
        // A shop's label printer or a neighbour's doorbell is listed and named
        // on Scan, but must never raise a warning over the map. That decision
        // lives in SignatureCategory.alerts and is not re-litigated here.
        assertNull(
            buildRadioAlertBanner(
                device = device(match = match(SignatureCategory.MOBILE_PRINTER), lastSeenElapsed = 1_000L),
                nowElapsed = 2_000L,
            ),
        )
    }

    @Test
    fun `an unmatched device never reaches the Map`() {
        assertNull(
            buildRadioAlertBanner(
                device = device(match = null, lastSeenElapsed = 1_000L),
                nowElapsed = 2_000L,
            ),
        )
    }

    @Test
    fun `no device at all produces no banner`() {
        assertNull(buildRadioAlertBanner(null, 2_000L))
    }

    @Test
    fun `the signal reported is the live one, not the one at first alert`() {
        // Same device, re-heard weaker. The banner must say what it sounds
        // like NOW - a frozen "Strong" from thirty seconds ago is worse than
        // nothing.
        val weakNow = buildRadioAlertBanner(
            device = device(match = match(SignatureCategory.BODY_CAMERA), rssi = -95, lastSeenElapsed = 1_000L),
            nowElapsed = 1_500L,
        )
        assertTrue(weakNow!!.detail, weakNow.detail.startsWith("Weak signal"))
    }
}
