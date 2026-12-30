package com.katydid.screentest

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

private fun source(name: String) = File("src/main/java/com/katydid/screentest/$name").readText()

/**
 * 1. The first tap used to crash.
 *
 * Start called onAsk() and then startForegroundService() in the same breath. On
 * Android 14+ a foreground service with the location or connectedDevice type
 * throws SecurityException while its permissions are ungranted, so a fresh
 * install died on its very first tap.
 */
class StartGateTest {

    private val main = source("MainActivity.kt")

    @Test
    fun `the service is started only from the permission result`() {
        // There is exactly one place that starts it, and it is a function the
        // result handler calls - not the button.
        assertEquals(1, Regex("""startForegroundService\(""").findAll(main).count())
        val result = main.substringAfter("RequestMultiplePermissions()) { granted ->")
            .substringBefore("private fun hasPermission")
        assertTrue("the result must start the run", result.contains("if (refusal == null) startRun()"))
    }

    @Test
    fun `the button never starts the service itself`() {
        val tapped = main.substringAfter("private fun onStartTapped()").substringBefore("private fun needed()")
        // It may start directly ONLY when both permissions are already held.
        assertTrue(tapped.contains("hasPermission(Manifest.permission.BLUETOOTH_SCAN)"))
        assertTrue(tapped.contains("hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)"))
        assertTrue(tapped.contains("askPermissions.launch(needed())"))
        // And the raw service call is not inside the tap handler.
        assertFalse(tapped.contains("startForegroundService("))
    }

    @Test
    fun `a refusal says which permission is missing, and does not start`() {
        val result = main.substringAfter("RequestMultiplePermissions()) { granted ->")
            .substringBefore("private fun hasPermission")
        assertTrue(result.contains("Nearby devices permission is missing"))
        assertTrue(result.contains("Precise location is missing"))
        assertTrue(result.contains("Nearby devices and precise location are both needed"))
    }

    @Test
    fun `approximate location is refused with a reason`() {
        assertTrue(main.contains("Only approximate location was allowed"))
        assertTrue(main.contains("precise location"))
    }

    @Test
    fun `bluetooth or location switched off is said before anything is asked`() {
        val problem = main.substringAfter("private fun radioProblem()").substringBefore("private fun onStartTapped")
        assertTrue(problem.contains("Bluetooth is switched off"))
        assertTrue(problem.contains("Location is switched off"))
        assertTrue(problem.contains("Bluetooth and Location are both switched off"))
        // Checked first in the tap handler, before the permission request.
        val tapped = main.substringAfter("private fun onStartTapped()").substringBefore("private fun needed()")
        assertTrue(tapped.indexOf("radioProblem()") < tapped.indexOf("askPermissions.launch"))
    }
}

/** 2. The WiFi step. */
class WifiStepTest {

    private val service = source("ScreenTestService.kt")
    private val manifest = File("src/main/AndroidManifest.xml").readText()

    @Test
    fun `it may now ask for scans`() {
        val declarations = Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL).replace(manifest, "")
        assertTrue(declarations.contains("android.permission.CHANGE_WIFI_STATE"))
    }

    @Test
    fun `it asks repeatedly for the whole step, not once`() {
        assertTrue(service.contains("WIFI_ASK_EVERY_MS = 30_000L"))
        val wifi = service.substringAfter("private fun startWifi(").substringBefore("// ---")
        assertTrue("must loop", wifi.contains("while (running)"))
        assertTrue(wifi.contains("delay(WIFI_ASK_EVERY_MS)"))
    }

    @Test
    fun `accepted and refused requests are both counted`() {
        val wifi = service.substringAfter("private fun startWifi(").substringBefore("// ---")
        assertTrue(wifi.contains("if (ok) accepted++ else refused++"))
        assertTrue(service.contains("Asked for \$accepted scan"))
        assertTrue(service.contains("\$refused refused"))
    }

    @Test
    fun `only fresh results are counted`() {
        val wifi = service.substringAfter("private fun startWifi(").substringBefore("// ---")
        assertTrue(wifi.contains("EXTRA_RESULTS_UPDATED"))
        assertTrue("a stale list must be ignored, not counted", wifi.contains("if (!fresh)"))
        assertTrue(wifi.contains("stale++"))
    }

    @Test
    fun `one refusal does not fail the step`() {
        // The tally becomes a note; it never sets the failed flag.
        val note = service.substringAfter("private fun wifiNote(").substringBefore("private fun notRun")
        assertTrue(note.contains("return null"))
        assertFalse(note.contains("failed = true"))
    }
}

/** 3. The screen steps. */
class ScreenStepsTest {

    private val service = source("ScreenTestService.kt")

    @Test
    fun `steps 1 and 6 are interrupted if the screen goes off`() {
        assertTrue(service.contains("ScreenNeed.ON, ScreenNeed.DIM -> !screenIsOn()"))
        assertTrue(service.contains("The screen went off, so this step could not finish."))
    }

    @Test
    fun `a screen-off step is retried up to twice before being written off`() {
        assertTrue(service.contains("MAX_RETRIES = 2"))
        assertTrue(service.contains("attempt < MAX_RETRIES"))
        assertTrue(service.contains("outcome.result.outcome == StepOutcome.INTERRUPTED"))
        assertTrue(service.contains("The screen kept coming on; tried"))
    }

    @Test
    fun `it buzzes only when there is something to do`() {
        // Once to ask for the screen off - guarded so steps 3, 4 and 5 are silent.
        assertTrue(service.contains("if (!askedForScreenOff)"))
        assertTrue(service.contains("askedForScreenOff = true"))
        // Three buzz sites only: screen off, screen back on, finished.
        assertEquals(3, Regex("""buzz\(short = """).findAll(service).count())
    }

    @Test
    fun `step 6 really dims, and needs the app in front to do it`() {
        assertTrue(service.contains("var wantsDim: Boolean = false"))
        assertTrue(service.contains("wantsDim = true"))
        assertTrue(service.contains("awaitForeground()"))
        assertTrue(service.contains("The app was not open, so the screen could not be dimmed."))
        val main = source("MainActivity.kt")
        // The Activity owns the window, so it does the dimming and undoes it.
        assertTrue(main.contains("screenBrightness = if (dim) 0.01f"))
        assertTrue(main.contains("BRIGHTNESS_OVERRIDE_NONE"))
        assertTrue(main.contains("onDim(ScreenTestService.wantsDim)"))
        // Put back when the app leaves the front, not only at the end.
        assertTrue(main.substringAfter("override fun onPause()").take(200).contains("restoreBrightness()"))
    }
}

/** 4. The tracker. */
class TrackerDetailTest {

    private fun sighting(
        hash: String, rssi: Int, at: Long,
        uuids: List<String> = emptyList(), data: List<String> = emptyList(), company: Int? = null,
    ) = Sighting(hash, at, rssi, uuids, data, company)

    @Test
    fun `an ID in service data is read, not only the service ID list`() {
        val picked = TrackerPick.choose(
            listOf(
                sighting("g", -40, 1, data = listOf("FEAA")),
                sighting("g", -41, 2, data = listOf("FEAA")),
                sighting("g", -39, 3, data = listOf("FEAA")),
            ),
        )
        assertNotNull(picked)
        assertEquals(listOf("FEAA"), picked!!.serviceDataUuids)
        assertEquals(TrackerType.GOOGLE, picked.type)
        // And it can be filtered for, which is the point.
        assertTrue(Filters.forRun(picked).trackerIsFilterable)
        assertTrue(Filters.forRun(picked).serviceUuids.contains("FEAA"))
    }

    @Test
    fun `the filtered scan matches service data as well as the service ID`() {
        val service = source("ScreenTestService.kt")
        assertTrue(service.contains("setServiceUuid(parcel)"))
        assertTrue("service-data trackers need their own filter", service.contains("setServiceData(parcel, ByteArray(0))"))
    }

    @Test
    fun `types are named by type alone`() {
        assertEquals(TrackerType.TILE, TrackerType.of(listOf("FEED"), emptyList(), null))
        assertEquals(TrackerType.TILE, TrackerType.of(listOf("FEEC"), emptyList(), null))
        assertEquals(TrackerType.SAMSUNG, TrackerType.of(listOf("FD5A"), emptyList(), null))
        assertEquals(TrackerType.CHIPOLO, TrackerType.of(listOf("FE33"), emptyList(), null))
        assertEquals(TrackerType.GOOGLE, TrackerType.of(emptyList(), listOf("FEAA"), null))
        assertEquals(TrackerType.APPLE, TrackerType.of(emptyList(), emptyList(), 0x004C))
        assertEquals(TrackerType.UNKNOWN, TrackerType.of(emptyList(), emptyList(), 0x9999))
        // A Chipolo advertising as Apple is still called Chipolo.
        assertEquals(TrackerType.CHIPOLO, TrackerType.of(listOf("FE33"), emptyList(), 0x004C))
        // No label is an address or a name.
        TrackerType.entries.forEach { assertTrue(it.label.endsWith("type")) }
    }

    @Test
    fun `a weak pick asks to move it closer`() {
        val weak = TrackerFingerprint("t", listOf("FEED"), emptyList(), null, -72, 5)
        assertTrue(weak.tooWeak)
        val strong = TrackerFingerprint("t", listOf("FEED"), emptyList(), null, -45, 5)
        assertFalse(strong.tooWeak)
        // Exactly at the line is not too weak.
        assertFalse(TrackerFingerprint("t", emptyList(), emptyList(), null, WEAK_TRACKER_DBM, 5).tooWeak)
        assertEquals("Move the tracker closer and start again.", MOVE_CLOSER)
    }

    @Test
    fun `an address change is counted apart from yours, never mixed in`() {
        val tracker = TrackerFingerprint("old", listOf("FEED"), emptyList(), null, -45, 6)
        val counter = StepCounter(0, "old", tracker)
        counter.record(sighting("old", -45, 1_000, uuids = listOf("FEED")))
        // Same IDs, similar signal, new address.
        counter.record(sighting("new", -47, 2_000, uuids = listOf("FEED")))
        counter.record(sighting("new", -44, 3_000, uuids = listOf("FEED")))
        assertEquals(1, counter.trackerResults)
        assertEquals(2, counter.sameTypeResults)
        assertEquals(3, counter.results)
    }

    @Test
    fun `a far-off device with the same IDs is not counted as same type`() {
        val tracker = TrackerFingerprint("old", listOf("FEED"), emptyList(), null, -45, 6)
        val counter = StepCounter(0, "old", tracker)
        // Another Tile across the room: same IDs, nothing like the signal.
        counter.record(sighting("far", -85, 1_000, uuids = listOf("FEED")))
        assertEquals(0, counter.sameTypeResults)
        assertEquals(0, counter.trackerResults)
        assertEquals(1, counter.results)
    }

    @Test
    fun `with no tracker, nothing is same type`() {
        val counter = StepCounter(0, null, null)
        counter.record(sighting("a", -45, 1_000, uuids = listOf("FEED")))
        assertEquals(0, counter.sameTypeResults)
    }
}

/** 5. The one-line summary. */
class SummaryTest {

    private fun run(steps: List<StepResult>, chosen: Boolean = true) = RunResults(
        finishedAtMs = 1, androidRelease = "15", sdkInt = 35, phoneModel = "Pixel",
        batterySaverOn = false, batteryUsedPercent = 2,
        trackerChosen = chosen, trackerIsFilterable = true, trackerSightings = 10,
        trackerTypeLabel = TrackerType.TILE.label, trackerRssi = -44, trackerTooWeak = false,
        steps = steps,
    )

    private fun step(n: Int, yours: Int) =
        StepResult(n, "s$n", StepOutcome.COMPLETED, yours + 5, yours, 3, 10)

    @Test
    fun `it is built from the numbers, filtered against unfiltered`() {
        val summary = run(listOf(step(2, 0), step(3, 100), step(4, 114))).summary
        assertEquals(
            "With the screen off, this phone heard your tracker 214 times with a filter " +
                "and 0 times without.",
            summary,
        )
    }

    @Test
    fun `one is a time, not times`() {
        val summary = run(listOf(step(2, 1), step(3, 1), step(4, 0))).summary
        assertTrue(summary.contains("1 time with a filter"))
        assertTrue(summary.contains("1 time without"))
    }

    @Test
    fun `with no tracker it says what it did hear, plainly`() {
        val heard = run(listOf(step(2, 0), step(3, 0)), chosen = false).summary
        assertTrue(heard.contains("No tracker was picked"))
        assertTrue(heard.contains("10 results from other devices"))
    }

    @Test
    fun `a silent run says so outright`() {
        val silent = RunResults(
            1, "15", 35, "Pixel", false, 0, false, false, 0,
            TrackerType.UNKNOWN.label, 0, false,
            listOf(StepResult(2, "s", StepOutcome.COMPLETED, 0, 0, 0, 120)),
        ).summary
        assertEquals("With the screen off, this phone heard nothing at all.", silent)
    }
}
