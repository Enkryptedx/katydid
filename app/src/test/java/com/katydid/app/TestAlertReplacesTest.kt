package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A new Test alert replaces the last one.
 *
 * ## What happened
 *
 * Four taps of "Test alert" gave **"5 things worth a look, 4 of these are the
 * test alert"** - the app shouting about its own demo, with four synthetic body
 * cameras listed as if a crowd of police had walked past.
 *
 * ## Why it piled up, and why the obvious fix is wrong
 *
 * The probe uses a UNIQUE key per tap, and that is deliberate: it is what makes
 * the test fire EVERY time despite the one-buzz-per-device rule, and what stops
 * it consuming a real device's alert slot. Reusing one fixed key would fix the
 * pile-up and break the test button - the second tap would be silent.
 *
 * So the key stays unique and the PREVIOUS probe is evicted instead, just
 * before the new one is recorded. Order matters: evict, then record, so the new
 * sighting still goes through the real detection path and still buzzes and
 * banners on every tap.
 *
 * ## What must not be swept up with it
 *
 * Real devices, obviously. But also the per-category alert cooldown: clearing
 * that here would let a test tap reset the floor that governs REAL body
 * cameras, which is a detection change hiding inside a cosmetic fix.
 */
class TestAlertReplacesTest {

    private fun bodyCamera() = SignatureMatch(
        label = "Body camera (Axon)",
        evidence = "Bluetooth address prefix 0025DF is registered to Axon Enterprise",
        surveillance = true,
        category = SignatureCategory.BODY_CAMERA,
        tier = ConfidenceTier.STRONG,
    )

    private fun probe(key: String) = DetectedDevice(
        key = key,
        kind = RadioKind.BLUETOOTH,
        shortId = "TEST",
        name = null,
        rssi = -55,
        channel = null,
        match = bodyCamera(),
        lastSeenElapsed = 0L,
        isTest = true,
    )

    /** A family that HAS a cooldown. Body cameras deliberately have none. */
    private fun tracker() = SignatureMatch(
        label = "Tracker (Tile)",
        evidence = "Tile company ID 0x0157 in manufacturer data",
        surveillance = true,
        category = SignatureCategory.TRACKER,
        tier = ConfidenceTier.STRONG,
    )

    private fun realTracker(key: String) = DetectedDevice(
        key = key,
        kind = RadioKind.BLUETOOTH,
        shortId = "TILE",
        name = null,
        rssi = -60,
        channel = null,
        match = tracker(),
        lastSeenElapsed = 0L,
        isTest = false,
    )

    private fun real(key: String) = DetectedDevice(
        key = key,
        kind = RadioKind.BLUETOOTH,
        shortId = "AX0N",
        name = null,
        rssi = -60,
        channel = null,
        match = bodyCamera(),
        lastSeenElapsed = 0L,
        isTest = false,
    )

    // ---- the pile-up ------------------------------------------------------

    @Test
    fun `four taps leave exactly one test device`() {
        // The reported case, in full.
        val store = RadioDeviceStore()
        repeat(4) { tap ->
            store.removeTests()
            store.record(probe("bt:test:$tap"), nowElapsed = 1_000L + tap)
        }
        val tests = store.flagged().filter { it.isTest }
        assertEquals("four taps should leave one probe, not four", 1, tests.size)
        assertEquals("and it should be the newest", "bt:test:3", tests.single().key)
    }

    @Test
    fun `every tap still buzzes`() {
        // The thing that must NOT be broken by the fix. record() returning true
        // is what raises the alert, and it has to come back true on every tap -
        // which is exactly why the key stays unique rather than being reused.
        val store = RadioDeviceStore()
        repeat(5) { tap ->
            store.removeTests()
            assertTrue(
                "tap ${tap + 1} did not buzz",
                store.record(probe("bt:test:$tap"), nowElapsed = 1_000L + tap),
            )
        }
    }

    @Test
    fun `reusing one key would have broken the buzz`() {
        // Sensitivity, and the reason the eviction exists at all. A fixed key
        // is the obvious fix for the pile-up and it silences the button.
        val store = RadioDeviceStore()
        assertTrue(
            "the first tap buzzes",
            store.record(probe("bt:test:fixed"), nowElapsed = 1_000L),
        )
        assertFalse(
            "a reused key must not buzz twice - this is why the key is unique",
            store.record(probe("bt:test:fixed"), nowElapsed = 1_100L),
        )
    }

    @Test
    fun `the retired keys are reported so the Map can drop them`() {
        // The host keeps its own live-alert map. Without the returned keys the
        // old probes would sit there until each one's 30 s hold expired, which
        // is the pile-up again, just on the other screen.
        val store = RadioDeviceStore()
        store.record(probe("bt:test:one"), nowElapsed = 1_000L)
        store.record(probe("bt:test:two"), nowElapsed = 1_100L)
        val retired = store.removeTests()
        assertEquals(setOf("bt:test:one", "bt:test:two"), retired.toSet())
        assertTrue(store.flagged().none { it.isTest })
    }

    @Test
    fun `nothing is reported when there was no probe to retire`() {
        val store = RadioDeviceStore()
        store.record(real("bt:real"), nowElapsed = 1_000L)
        assertTrue("a real device must not be reported as retired", store.removeTests().isEmpty())
    }

    // ---- what must survive ------------------------------------------------

    @Test
    fun `real devices are never removed`() {
        val store = RadioDeviceStore()
        store.record(real("bt:real-one"), nowElapsed = 1_000L)
        store.record(probe("bt:test:one"), nowElapsed = 1_100L)
        store.record(real("bt:real-two"), nowElapsed = 1_200L)
        store.removeTests()
        val left = store.flagged().map { it.key }.toSet()
        assertEquals(setOf("bt:real-one", "bt:real-two"), left)
    }

    @Test
    fun `a test tap does not reset the cooldown governing real cameras`() {
        // The per-category floor is deliberately NOT cleared by removeTests. If
        // it were, tapping Test alert would re-arm the buzz for real devices -
        // a detection change hiding inside a cosmetic fix.
        //
        // Measured on TRACKER, not BODY_CAMERA: cooldownFor(BODY_CAMERA) is 0
        // by design - a body camera being heard is always enough - so the one
        // family the probe imitates is the one family that cannot demonstrate a
        // cooldown at all. Using it would have made this test pass for the
        // wrong reason.
        val store = RadioDeviceStore()
        assertTrue(
            "the real tracker buzzes first",
            store.record(realTracker("bt:tile-1"), nowElapsed = 1_000L),
        )
        // A second real tracker in the same category is inside the floor.
        assertFalse(
            "a second real tracker should be inside the cooldown",
            store.record(realTracker("bt:tile-2"), nowElapsed = 1_100L),
        )
        // Now a test tap, which evicts probes.
        store.removeTests()
        store.record(probe("bt:test:one"), nowElapsed = 1_200L)
        // The real cooldown must still be in force.
        assertFalse(
            "the test tap re-armed the real-device cooldown",
            store.record(realTracker("bt:tile-3"), nowElapsed = 1_300L),
        )
    }

    @Test
    fun `eviction happens before the new probe is recorded`() {
        // Order is the whole fix. Recording first and evicting after would
        // remove the probe that had just been created, so nothing would show.
        val source = source("RadioScanning.kt")
        val block = source.substringAfter("state.fireTestAlert = {")
            .substringBefore("// Fed by every advertisement")
        val evict = block.indexOf("store.removeTests()")
        val record = block.indexOf("store.record(probe)")
        assertTrue("removeTests must be called", evict >= 0)
        assertTrue("record must be called", record >= 0)
        assertTrue("the eviction must come first", evict < record)
        // And the host is told before the new alert, so the retired keys leave
        // the Map in the same frame the new one arrives.
        val retire = block.indexOf("currentRetireAlerts(retired)")
        assertTrue("the host must be told", retire in 0 until record)
    }

    @Test
    fun `the probe key is still unique per tap`() {
        // If this ever becomes a constant the pile-up is gone and so is the
        // second buzz. The two properties are linked and both are required.
        val source = source("RadioScanning.kt")
        assertTrue(
            "the test key must stay unique per tap",
            source.contains("bt:test:\${SystemClock.elapsedRealtimeNanos()}"),
        )
    }

    private fun source(name: String): String {
        val relative = "src/main/java/com/katydid/app/$name"
        var dir: java.io.File? = java.io.File(".").absoluteFile
        while (dir != null) {
            for (candidate in listOf(
                java.io.File(dir, relative),
                java.io.File(dir, "app/$relative"),
            )) {
                if (candidate.isFile) return candidate.readText()
            }
            dir = dir.parentFile
        }
        throw AssertionError("could not find $name")
    }
}
