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
 */
class RadioAlertBannerTest {

    private fun device(
        key: String = "bt:axon",
        match: SignatureMatch?,
        rssi: Int = -55,
    ) = DetectedDevice(
        key = key,
        kind = RadioKind.BLUETOOTH,
        shortId = "AX0N",
        name = null,
        rssi = rssi,
        channel = null,
        match = match,
        lastSeenElapsed = 0L,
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
        // The whole point. The app matched an IEEE registration on a radio
        // advertisement; it did not see a police officer. An Axon camera can
        // sit in a locker, a pawn shop or a film crew's kit bag.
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
    fun `the detail gives signal strength and how long ago`() {
        assertEquals("Strong signal · just now", radioAlertDetail(-50, 0L))
        assertEquals("Strong signal · 12s ago", radioAlertDetail(-50, 12_000L))
        assertEquals("Weak signal · 2 min ago", radioAlertDetail(-95, 125_000L))
    }

    @Test
    fun `a negative age cannot produce a nonsense string`() {
        // Clock skew between the alert stamp and the tick must not print
        // "-3s ago".
        assertTrue(radioAlertDetail(-50, -4_000L).contains("just now"))
    }

    // ---- how long it stays up ---------------------------------------------

    @Test
    fun `the banner is held for at least thirty seconds`() {
        assertEquals(30_000L, RADIO_ALERT_HOLD_MS)
        assertTrue(radioAlertVisible(raisedAtElapsed = 1_000L, nowElapsed = 1_000L))
        assertTrue(radioAlertVisible(raisedAtElapsed = 1_000L, nowElapsed = 30_000L))
    }

    @Test
    fun `the banner clears once the hold has passed`() {
        assertFalse(radioAlertVisible(raisedAtElapsed = 1_000L, nowElapsed = 31_001L))
    }

    @Test
    fun `no alert means no banner`() {
        assertFalse(radioAlertVisible(raisedAtElapsed = null, nowElapsed = 50_000L))
    }

    // ---- what reaches the Map ---------------------------------------------

    @Test
    fun `an alerting match becomes a banner carrying its device key`() {
        val banner = buildRadioAlertBanner(
            device = device(match = match(SignatureCategory.BODY_CAMERA)),
            raisedAtElapsed = 1_000L,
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
        val printer = buildRadioAlertBanner(
            device = device(match = match(SignatureCategory.MOBILE_PRINTER)),
            raisedAtElapsed = 1_000L,
            nowElapsed = 2_000L,
        )
        assertNull(printer)
    }

    @Test
    fun `an unmatched device never reaches the Map`() {
        assertNull(
            buildRadioAlertBanner(
                device = device(match = null),
                raisedAtElapsed = 1_000L,
                nowElapsed = 2_000L,
            ),
        )
    }

    @Test
    fun `an expired alert produces no banner even for a body camera`() {
        assertNull(
            buildRadioAlertBanner(
                device = device(match = match(SignatureCategory.BODY_CAMERA)),
                raisedAtElapsed = 1_000L,
                nowElapsed = 1_000L + RADIO_ALERT_HOLD_MS + 1L,
            ),
        )
    }

    @Test
    fun `no device at all produces no banner`() {
        assertNull(buildRadioAlertBanner(null, 1_000L, 2_000L))
    }
}
