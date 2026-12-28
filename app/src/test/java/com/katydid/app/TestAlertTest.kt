package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The Test alert button.
 *
 * It exists because the only way to know the alert path works is to send
 * something down it. A button that faked the banner directly would prove only
 * that the banner can be drawn - so this one builds a device from Axon's real
 * 00:25:DF prefix, runs it through the real [Signatures.matchBluetooth], and
 * hands it to the real [RadioDeviceStore.record].
 *
 * Which creates three obligations, all tested here: it must fire EVERY time
 * despite the one-buzz-per-device rule, it must not spend a real device's
 * alert, and it must never reach the Following log.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TestAlertTest {

    /** Exactly what rememberRadioScan's fireTestAlert builds. */
    private fun testProbe(nanos: Long) = DetectedDevice(
        key = "bt:test:$nanos",
        kind = RadioKind.BLUETOOTH,
        shortId = "TEST",
        name = null,
        rssi = -55,
        channel = null,
        match = Signatures.matchBluetooth(
            record = null,
            advertisedName = null,
            address = "00:25:DF:00:00:01",
            addressKind = Signatures.BluetoothAddressKind.PUBLIC,
        ),
        lastSeenElapsed = 0L,
        isTest = true,
    )

    private fun realBodyCamera(key: String = "bt:00:25:DF:3A:1B:7C") = DetectedDevice(
        key = key,
        kind = RadioKind.BLUETOOTH,
        shortId = "1B7C",
        name = null,
        rssi = -60,
        channel = null,
        match = Signatures.matchBluetooth(
            record = null,
            advertisedName = null,
            address = "00:25:DF:3A:1B:7C",
            addressKind = Signatures.BluetoothAddressKind.PUBLIC,
        ),
        lastSeenElapsed = 0L,
    )

    // ---- it goes through the REAL matcher -------------------------------

    @Test
    fun `the probe is matched by the real signature library`() {
        val probe = testProbe(1L)
        assertNotNull("00:25:DF must still match as a body camera", probe.match)
        assertEquals(SignatureCategory.BODY_CAMERA, probe.match!!.category)
        assertTrue("and must be alert-worthy, or the test proves nothing", probe.match.mayAlert)
        // If the matcher ever stops recognising Axon, this button goes quiet
        // and so does the real detection - which is the point of testing it
        // through the same path rather than faking a banner.
    }

    // ---- it fires every time --------------------------------------------

    @Test
    fun `tapping repeatedly alerts every single time`() {
        val store = RadioDeviceStore()
        // The one-buzz-per-device rule is keyed on device.key, so each tap
        // carries a fresh key. Ten taps, ten alerts.
        for (tap in 1..10) {
            assertTrue(
                "tap $tap must alert",
                store.record(testProbe(tap.toLong())),
            )
        }
    }

    @Test
    fun `a test does not stop the next test`() {
        val store = RadioDeviceStore()
        assertTrue(store.record(testProbe(1L)))
        assertTrue(store.record(testProbe(2L)))
    }

    // ---- it does not spend a real device's alert ------------------------

    @Test
    fun `a test alert does not silence a real body camera`() {
        val store = RadioDeviceStore()
        assertTrue(store.record(testProbe(1L)))
        // The real thing arrives immediately afterwards. It must still buzz.
        assertTrue(
            "a test must never consume the real detection's alert",
            store.record(realBodyCamera()),
        )
    }

    @Test
    fun `a test alert does not silence a tracker either`() {
        val store = RadioDeviceStore()
        assertTrue(store.record(testProbe(1L)))
        val tracker = DetectedDevice(
            key = "bt:tile",
            kind = RadioKind.BLUETOOTH,
            shortId = "TILE",
            name = null,
            rssi = -50,
            channel = null,
            match = SignatureMatch(
                label = "Tracker (Tile)",
                evidence = "Tile company ID",
                surveillance = true,
                category = SignatureCategory.TRACKER,
                tier = ConfidenceTier.STRONG,
            ),
            lastSeenElapsed = 0L,
        )
        // TRACKER has a real cooldown, so this is the case that would break
        // if the test stamped the category clock.
        assertTrue(store.record(tracker))
    }

    @Test
    fun `the test key can never collide with a real device's key`() {
        // The real device's key is built from its address; the probe's from a
        // monotonic timestamp. They cannot be equal, which is what keeps the
        // alerted-set bookkeeping separate.
        assertFalse(testProbe(1L).key == realBodyCamera().key)
        assertTrue(testProbe(1L).key.startsWith("bt:test:"))
    }

    // ---- it is labelled, and never logged -------------------------------

    @Test
    fun `the banner says it is a test`() {
        val banner = buildRadioAlertBanner(
            device = testProbe(1L),
            raisedAtElapsed = 1_000L,
            nowElapsed = 2_000L,
        )
        assertNotNull(banner)
        assertTrue(banner!!.isTest)
        assertEquals("Possible body camera nearby (test)", banner.headline)
    }

    @Test
    fun `a real detection is not labelled as a test`() {
        val banner = buildRadioAlertBanner(
            device = realBodyCamera(),
            raisedAtElapsed = 1_000L,
            nowElapsed = 2_000L,
        )
        assertNotNull(banner)
        assertFalse(banner!!.isTest)
        assertEquals("Possible body camera nearby", banner.headline)
        assertFalse(banner.headline, banner.headline.contains("(test)"))
    }

    @Test
    fun `the probe carries no tracker type, so Following has nothing to log`() {
        // The isTest guard in FollowMeEngine is belt and braces on top of
        // this: a body-camera match has no stable identifier to follow.
        assertEquals(null, testProbe(1L).match?.trackerType)
        assertTrue(testProbe(1L).isTest)
    }
}
