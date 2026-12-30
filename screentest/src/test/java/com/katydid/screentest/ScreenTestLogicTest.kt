package com.katydid.screentest

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The step order, which is the shape of the whole measurement. */
class TestPlanTest {

    @Test
    fun `six steps, in the order that makes them comparable`() {
        val steps = TestPlan.steps
        assertEquals(6, steps.size)
        assertEquals(listOf(1, 2, 3, 4, 5, 6), steps.map { it.number })
        // Step 1 is the only one with the screen on and no filter, so it is the
        // only one that can see everything and choose the tracker.
        assertEquals(ScreenNeed.ON, steps[0].screen)
        assertEquals(ScanKind.BLE_UNFILTERED, steps[0].kind)
        // 2 to 5 are the screen-off ones.
        assertEquals(listOf(2, 3, 4, 5), TestPlan.screenOffSteps.map { it.number })
        // Least to most specialised, so each is the control for the next.
        assertEquals(ScanKind.BLE_UNFILTERED, steps[1].kind)
        assertEquals(ScanKind.BLE_FILTERED, steps[2].kind)
        assertEquals(ScanKind.BLE_FILTERED_PENDING_INTENT, steps[3].kind)
        assertEquals(ScanKind.WIFI, steps[4].kind)
        // Dimmed last, because it needs the screen back.
        assertEquals(ScreenNeed.DIM, steps[5].screen)
    }

    @Test
    fun `each step runs for the time it was asked to`() {
        val byNumber = TestPlan.steps.associateBy { it.number }
        assertEquals(60_000L, byNumber.getValue(1).durationMs)
        assertEquals(120_000L, byNumber.getValue(2).durationMs)
        assertEquals(120_000L, byNumber.getValue(3).durationMs)
        assertEquals(120_000L, byNumber.getValue(4).durationMs)
        assertEquals(240_000L, byNumber.getValue(5).durationMs)
        assertEquals(120_000L, byNumber.getValue(6).durationMs)
        // 13 minutes of listening.
        assertEquals(13 * 60_000L, TestPlan.totalListeningMs)
    }

    @Test
    fun `only the first step picks the tracker`() {
        assertEquals(1, TestPlan.trackerPickingStep.number)
    }

    @Test
    fun `the fixed filters are the ones asked for`() {
        val set = Filters.forRun(null)
        assertTrue(set.serviceUuids.containsAll(listOf("FEED", "FEEC", "FD5A", "FE33", "FEAA")))
        assertTrue(set.companyIds.containsAll(listOf(0x004C, 0x034D)))
        // With no tracker there is nothing of "yours" to filter for.
        assertFalse(set.trackerIsFilterable)
    }

    @Test
    fun `the tracker's own ids are added to the filters`() {
        val tracker = TrackerFingerprint("abc", listOf("ABCD"), emptyList(), 0x1234, -40, 9)
        val set = Filters.forRun(tracker)
        assertTrue(set.serviceUuids.contains("ABCD"))
        assertTrue(set.companyIds.contains(0x1234))
        assertTrue(set.trackerIsFilterable)
        // The fixed list survives alongside it, with no duplicates.
        assertTrue(set.serviceUuids.contains("FEED"))
        assertEquals(set.serviceUuids.size, set.serviceUuids.distinct().size)
    }

    @Test
    fun `a tracker advertising nothing cannot be filtered for, and says so`() {
        val mute = TrackerFingerprint("abc", emptyList(), emptyList(), null, -40, 9)
        assertFalse(Filters.forRun(mute).trackerIsFilterable)
    }
}

/** Counting, and the gap maths. */
class CountingTest {

    private fun sighting(hash: String, at: Long, rssi: Int = -50) =
        Sighting(hashedAddress = hash, atMs = at, rssi = rssi)

    @Test
    fun `results, tracker results and distinct devices are counted apart`() {
        val counter = StepCounter(startedAtMs = 0, trackerHash = "mine")
        counter.record(sighting("mine", 1_000))
        counter.record(sighting("mine", 2_000))
        counter.record(sighting("other", 3_000))
        counter.record(sighting("third", 4_000))
        assertEquals(4, counter.results)
        assertEquals(2, counter.trackerResults)
        assertEquals(3, counter.distinctDevices)
    }

    @Test
    fun `with no tracker chosen, nothing is credited to one`() {
        val counter = StepCounter(startedAtMs = 0, trackerHash = null)
        counter.record(sighting("a", 500))
        assertEquals(1, counter.results)
        assertEquals(0, counter.trackerResults)
    }

    @Test
    fun `the gap counts the wait before the first result`() {
        val counter = StepCounter(startedAtMs = 0, trackerHash = null)
        // Silent for 40s, then three in quick succession.
        counter.record(sighting("a", 40_000))
        counter.record(sighting("a", 41_000))
        counter.record(sighting("a", 42_000))
        assertEquals(40, counter.longestSilentGapSeconds(endedAtMs = 45_000))
    }

    @Test
    fun `the gap counts the silence after the last result`() {
        val counter = StepCounter(startedAtMs = 0, trackerHash = null)
        counter.record(sighting("a", 1_000))
        // Then nothing for the remaining 119 seconds.
        assertEquals(119, counter.longestSilentGapSeconds(endedAtMs = 120_000))
    }

    @Test
    fun `the gap finds the worst stretch in the middle`() {
        val counter = StepCounter(startedAtMs = 0, trackerHash = null)
        counter.record(sighting("a", 1_000))
        counter.record(sighting("a", 5_000))
        counter.record(sighting("a", 95_000)) // 90s of silence
        counter.record(sighting("a", 100_000))
        assertEquals(90, counter.longestSilentGapSeconds(endedAtMs = 101_000))
    }

    @Test
    fun `a step that heard nothing has a gap as long as the step`() {
        val counter = StepCounter(startedAtMs = 0, trackerHash = null)
        assertEquals(120, counter.longestSilentGapSeconds(endedAtMs = 120_000))
        assertEquals(0, counter.results)
    }

    @Test
    fun `results arriving out of order do not produce a negative gap`() {
        val counter = StepCounter(startedAtMs = 0, trackerHash = null)
        counter.record(sighting("a", 9_000))
        counter.record(sighting("a", 3_000))
        // Sorted before measuring: worst stretch is 0->3s, then 3->9s = 6s.
        assertEquals(6, counter.longestSilentGapSeconds(endedAtMs = 9_000))
        assertTrue(counter.longestSilentGapSeconds(endedAtMs = 9_000) >= 0)
    }

    @Test
    fun `an end before the start cannot make the gap negative`() {
        val counter = StepCounter(startedAtMs = 10_000, trackerHash = null)
        assertEquals(0, counter.longestSilentGapSeconds(endedAtMs = 0))
    }

    @Test
    fun `the same address always hashes the same way, and a different salt does not`() {
        val a = Hasher("salt-one".toByteArray())
        val b = Hasher("salt-two".toByteArray())
        assertEquals(a.hash("AA:BB:CC:DD:EE:FF"), a.hash("AA:BB:CC:DD:EE:FF"))
        // Case does not make it a different device.
        assertEquals(a.hash("AA:BB:CC:DD:EE:FF"), a.hash("aa:bb:cc:dd:ee:ff"))
        assertTrue(a.hash("AA:BB:CC:DD:EE:FF") != b.hash("AA:BB:CC:DD:EE:FF"))
        // Short, and not the address.
        assertEquals(12, a.hash("AA:BB:CC:DD:EE:FF").length)
        assertFalse(a.hash("AA:BB:CC:DD:EE:FF").contains("AA"))
    }
}

/** Choosing "your tracker". */
class TrackerPickTest {

    private fun seen(hash: String, rssi: Int, at: Long, uuids: List<String> = emptyList(), company: Int? = null) =
        Sighting(hash, at, rssi, serviceUuids = uuids, companyId = company)

    @Test
    fun `the strongest steady device wins`() {
        val sightings = listOf(
            seen("weak", -80, 1), seen("weak", -82, 2), seen("weak", -81, 3),
            seen("strong", -35, 4), seen("strong", -37, 5), seen("strong", -36, 6),
        )
        assertEquals("strong", TrackerPick.choose(sightings)?.hashedAddress)
    }

    @Test
    fun `one loud passing device does not win`() {
        val sightings = listOf(
            seen("passer", -20, 1),
            seen("steady", -60, 2), seen("steady", -61, 3), seen("steady", -59, 4),
        )
        // The passer was louder but was heard once; the rest of the run would
        // have been scored against something that left.
        assertEquals("steady", TrackerPick.choose(sightings)?.hashedAddress)
    }

    @Test
    fun `nothing steady means no tracker, rather than a guess`() {
        val sightings = listOf(seen("a", -30, 1), seen("b", -31, 2))
        assertNull(TrackerPick.choose(sightings))
        assertNull(TrackerPick.choose(emptyList()))
    }

    @Test
    fun `it keeps everything the tracker was heard advertising`() {
        val sightings = listOf(
            seen("t", -40, 1, listOf("FEED")),
            seen("t", -41, 2, emptyList(), 0x004C),
            seen("t", -39, 3, listOf("FEED", "FD5A")),
        )
        val picked = TrackerPick.choose(sightings)
        assertNotNull(picked)
        assertTrue(picked!!.serviceUuids.containsAll(listOf("FEED", "FD5A")))
        assertEquals(0x004C, picked.companyId)
        assertEquals(3, picked.sightings)
    }

    @Test
    fun `the median is used, so one reflected reading cannot decide it`() {
        assertEquals(-50, TrackerPick.medianOf(listOf(-50)))
        assertEquals(-50, TrackerPick.medianOf(listOf(-90, -50, -10)))
        // Even count rounds down, so it never claims a stronger signal than heard.
        assertEquals(-51, TrackerPick.medianOf(listOf(-50, -52)))
    }
}

/** What the results page says. */
@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
class ResultsTest {

    private fun run(chosen: Boolean, filterable: Boolean) = RunResults(
        finishedAtMs = 1L, androidRelease = "15", sdkInt = 35, phoneModel = "Pixel",
        batterySaverOn = false, batteryUsedPercent = 3,
        trackerChosen = chosen, trackerIsFilterable = filterable, trackerSightings = 4,
        trackerTypeLabel = TrackerType.TILE.label, trackerRssi = -44, trackerTooWeak = false,
        steps = emptyList(),
    )

    @Test
    fun `an unfilterable tracker is explained, so steps 3 and 4 are not misread`() {
        val caveat = run(chosen = true, filterable = false).filterCaveat
        assertNotNull(caveat)
        assertTrue(caveat!!.contains("no service ID and no company ID"))
        assertTrue(caveat.contains("test of the filters, not of your tracker"))
    }

    @Test
    fun `no tracker at all is said plainly too`() {
        val caveat = run(chosen = false, filterable = false).filterCaveat
        assertNotNull(caveat)
        assertTrue(caveat!!.contains("No tracker was picked"))
    }

    @Test
    fun `a filterable tracker needs no caveat`() {
        assertNull(run(chosen = true, filterable = true).filterCaveat)
    }

    @Test
    fun `heard nothing is a plain fact, not a zero`() {
        val nothing = StepResult(2, "x", StepOutcome.COMPLETED, 0, 0, 0, 120)
        assertTrue(nothing.heardNothing)
        assertFalse(StepResult(2, "x", StepOutcome.COMPLETED, 1, 0, 1, 10).heardNothing)
    }

    @Test
    fun `a saved run comes back the same after a restart`() {
        val original = RunResults(
            finishedAtMs = 99L, androidRelease = "15", sdkInt = 35, phoneModel = "Pixel 8",
            batterySaverOn = true, batteryUsedPercent = 7,
            trackerChosen = true, trackerIsFilterable = true, trackerSightings = 12,
            trackerTypeLabel = TrackerType.GOOGLE.label, trackerRssi = -41, trackerTooWeak = false,
            steps = listOf(
                StepResult(1, "Screen on, no filter", StepOutcome.COMPLETED, 120, 40, 9, 3),
                StepResult(
                    2, "Screen off, no filter", StepOutcome.INTERRUPTED, 0, 0, 0, 118,
                    note = "The screen came back on.",
                ),
            ),
        )
        val back = ResultsStore.parse(json(original))
        assertEquals(original.phoneModel, back.phoneModel)
        assertEquals(original.batteryUsedPercent, back.batteryUsedPercent)
        assertEquals(original.batterySaverOn, back.batterySaverOn)
        assertEquals(2, back.steps.size)
        assertEquals(StepOutcome.INTERRUPTED, back.steps[1].outcome)
        assertEquals(original.trackerTypeLabel, back.trackerTypeLabel)
        assertEquals(original.trackerRssi, back.trackerRssi)
        assertEquals("The screen came back on.", back.steps[1].note)
        assertEquals(118, back.steps[1].longestSilentGapSeconds)
        assertNull(back.steps[0].note)
    }

    /** The same shape [ResultsStore.save] writes, without needing a device. */
    private fun json(run: RunResults): String {
        val steps = org.json.JSONArray()
        run.steps.forEach { step ->
            steps.put(
                org.json.JSONObject()
                    .put("number", step.number).put("title", step.title)
                    .put("outcome", step.outcome.name).put("results", step.results)
                    .put("trackerResults", step.trackerResults)
                    .put("distinctDevices", step.distinctDevices)
                    .put("gap", step.longestSilentGapSeconds)
                    .put("sameType", step.sameTypeResults)
                    .put("note", step.note ?: org.json.JSONObject.NULL),
            )
        }
        return org.json.JSONObject()
            .put("finishedAtMs", run.finishedAtMs).put("androidRelease", run.androidRelease)
            .put("sdkInt", run.sdkInt).put("phoneModel", run.phoneModel)
            .put("batterySaverOn", run.batterySaverOn)
            .put("batteryUsedPercent", run.batteryUsedPercent)
            .put("trackerChosen", run.trackerChosen)
            .put("trackerIsFilterable", run.trackerIsFilterable)
            .put("trackerSightings", run.trackerSightings)
            .put("trackerTypeLabel", run.trackerTypeLabel)
            .put("trackerRssi", run.trackerRssi)
            .put("trackerTooWeak", run.trackerTooWeak)
            .put("steps", steps).toString()
    }
}

/** The promises this app makes about what it does not do. */
class PrivacyAndPermissionsTest {

    private val manifest = java.io.File("src/main/AndroidManifest.xml").readText()

    /**
     * The manifest with its comments removed.
     *
     * The comments name the permissions this app deliberately does NOT ask for,
     * which is exactly what these tests check for the absence of - so searching
     * the raw text would fail on the explanation rather than on a declaration.
     */
    private val declarations = Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL)
        .replace(manifest, "")

    @Test
    fun `there is no INTERNET permission`() {
        assertFalse(declarations.contains("android.permission.INTERNET"))
        // And the comment explaining its absence is still there to be read.
        assertTrue(manifest.contains("NO android.permission.INTERNET"))
    }

    @Test
    fun `it asks for no all-the-time location and no battery exemption`() {
        assertFalse(declarations.contains("ACCESS_BACKGROUND_LOCATION"))
        assertFalse(declarations.contains("REQUEST_IGNORE_BATTERY_OPTIMIZATIONS"))
    }

    @Test
    fun `exactly the permissions that were asked for, and no others`() {
        val declared = Regex("""uses-permission android:name="android\.permission\.([A-Z_]+)"""")
            .findAll(declarations).map { it.groupValues[1] }.toSet()
        assertEquals(
            setOf(
                "BLUETOOTH_SCAN",
                "ACCESS_FINE_LOCATION",
                "ACCESS_COARSE_LOCATION",
                "ACCESS_WIFI_STATE",
                "CHANGE_WIFI_STATE",
                "VIBRATE",
                "WAKE_LOCK",
                "POST_NOTIFICATIONS",
                "FOREGROUND_SERVICE",
                "FOREGROUND_SERVICE_LOCATION",
                "FOREGROUND_SERVICE_CONNECTED_DEVICE",
            ),
            declared,
        )
    }

    @Test
    fun `the service declares both foreground types`() {
        assertTrue(manifest.contains("""android:foregroundServiceType="location|connectedDevice""""))
    }

    @Test
    fun `nothing identifying is ever stored`() {
        val results = java.io.File("src/main/java/com/katydid/screentest/Results.kt").readText()
        // Comments stripped for the same reason as the manifest: Results.kt
        // promises "no addresses" in prose, and that promise is not a breach
        // of itself. What matters is that no FIELD carries one.
        val code = Regex("//.*?$", RegexOption.MULTILINE).replace(
            Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL).replace(results, ""), "",
        )
        assertFalse(code.contains("address", ignoreCase = true))
        assertFalse(code.contains("ssid", ignoreCase = true))
        assertFalse(code.contains("latitude", ignoreCase = true))
        assertFalse(code.contains("bssid", ignoreCase = true))
        val service = java.io.File("src/main/java/com/katydid/screentest/ScreenTestService.kt").readText()
        // An address is only ever handed straight to the hasher.
        assertTrue(service.contains("localHasher.hash(result.device.address)"))
        assertTrue(service.contains("localHasher.hash(result.BSSID"))
        // The salt is dropped when the run ends.
        assertTrue(service.contains("hasher = null"))
    }
}
