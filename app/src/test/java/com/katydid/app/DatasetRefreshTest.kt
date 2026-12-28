package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * The camera list arriving late, being replaced, or being too old to carry
 * directions.
 *
 * Three bugs lived here, and all three were invisible:
 *
 *  - the map's tap handler captured the dataset ONCE, when the map was
 *    created, so a list that downloaded afterwards was never seen and every
 *    tap did nothing;
 *  - the layer effect returned early once the sources existed, so a refreshed
 *    list never reached the map at all - the user pulled new data and the map
 *    kept drawing the old;
 *  - a phone holding the older file was told "Direction not listed" for every
 *    camera in the country, which reads as a fact about each camera rather
 *    than a fact about the file.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DatasetRefreshTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun fileOf(json: String): File =
        temp.newFile("cams-${System.nanoTime()}.json").apply { writeText(json) }

    /** The file already on people's phones: no header, no m/d. */
    private val oldFile = """
        [
          {"lat": 38.2527, "lon": -85.7585, "type": "ALPR"},
          {"lat": 38.2600, "lon": -85.7600, "type": "camera"}
        ]
    """.trimIndent()

    /** The current file: lookup-table header, per-row maker and bearings. */
    private val newFile = """
        [
          {"tables":{"mf":["Flock Safety"]}},
          {"lat": 38.2527, "lon": -85.7585, "type": "ALPR", "m": 0, "d": [90]},
          {"lat": 38.2600, "lon": -85.7600, "type": "camera", "m": 0}
        ]
    """.trimIndent()

    // ---- old file vs new file: the wording must differ ------------------

    @Test
    fun `the older file is known to lack details entirely`() {
        val old = CameraIndex.parse(fileOf(oldFile))
        assertFalse("no header means no details in this file", old.hasDetails)
        assertEquals(2, old.size)
    }

    @Test
    fun `the newer file reports that it carries details`() {
        val fresh = CameraIndex.parse(fileOf(newFile))
        assertTrue(fresh.hasDetails)
        assertEquals("the header is not a camera", 2, fresh.size)
    }

    @Test
    fun `an old file offers an update instead of judging the camera`() {
        // The distinction that matters. An old file cannot know whether a
        // given camera has a direction, so it must not say it has none.
        assertEquals(
            "Update the camera list to see direction",
            directionLine(detailsKnown = true, datasetHasDetails = false, bearings = null),
        )
    }

    @Test
    fun `a new file with no bearing on that row says the direction is not listed`() {
        assertEquals(
            "Direction not listed",
            directionLine(detailsKnown = true, datasetHasDetails = true, bearings = null),
        )
        assertEquals(
            "Direction not listed",
            directionLine(detailsKnown = true, datasetHasDetails = true, bearings = intArrayOf()),
        )
    }

    @Test
    fun `a failed row lookup outranks both, because nothing is known`() {
        assertEquals(
            "Details unavailable",
            directionLine(detailsKnown = false, datasetHasDetails = true, bearings = intArrayOf(90)),
        )
        assertEquals(
            "Details unavailable",
            directionLine(detailsKnown = false, datasetHasDetails = false, bearings = null),
        )
    }

    @Test
    fun `a real bearing still reads normally on a new file`() {
        val fresh = CameraIndex.parse(fileOf(newFile))
        val row = fresh.rowAt(0)!!
        assertEquals(
            "Faces E (90°)",
            directionLine(true, fresh.hasDetails, row.details.directions),
        )
        assertEquals("Flock Safety", row.details.maker)
    }

    // ---- arriving late, and being replaced ------------------------------

    @Test
    fun `a dataset that arrives after the map still resolves rows`() {
        // The map starts with nothing. Whatever the composable was handed at
        // creation time is irrelevant; what matters is that rows resolve
        // against the index the sources were built from, whenever it lands.
        val nothingYet: CameraIndex? = null
        assertNull(nothingYet?.rowAt(0))

        val arrived = CameraIndex.parse(fileOf(newFile))
        val row = arrived.rowAt(0)
        assertEquals(CameraKind.ALPR, row?.camera?.kind)
        assertEquals(38.2527, row!!.camera.latitude, 1e-9)
    }

    @Test
    fun `row numbers from one dataset are meaningless against another`() {
        // This is WHY the index and the sources must travel together. Row 0
        // of one file is a different camera from row 0 of another, so a tap
        // resolved against a stale index returns the wrong camera with total
        // confidence.
        val first = CameraIndex.parse(
            fileOf("""[{"lat":38.1,"lon":-85.1,"type":"ALPR"},{"lat":38.2,"lon":-85.2,"type":"camera"}]"""),
        )
        val second = CameraIndex.parse(
            fileOf("""[{"lat":40.9,"lon":-73.9,"type":"gunshot_detector"},{"lat":38.1,"lon":-85.1,"type":"ALPR"}]"""),
        )
        val fromFirst = first.rowAt(0)!!
        val fromSecond = second.rowAt(0)!!
        assertNotEquals(fromFirst.camera.kind, fromSecond.camera.kind)
        assertNotEquals(fromFirst.camera.latitude, fromSecond.camera.latitude)
    }

    @Test
    fun `a replaced dataset exposes its own rows, not the previous one's`() {
        val before = CameraIndex.parse(fileOf(oldFile))
        val after = CameraIndex.parse(fileOf(newFile))
        // Same size here on purpose: size alone cannot tell them apart, so
        // nothing may rely on it to detect a refresh.
        assertEquals(before.size, after.size)
        assertFalse(before.hasDetails)
        assertTrue(after.hasDetails)
        assertNull(before.rowAt(0)!!.details.maker)
        assertEquals("Flock Safety", after.rowAt(0)!!.details.maker)
    }

    // ---- a failed update must keep the list that works ------------------

    @Test
    fun `a corrupt download cannot be parsed, which is what protects the old list`() {
        // download() writes to a .part file and parses it BEFORE replacing
        // the good copy. The protection is only as real as the parse being
        // strict, so this pins the parse.
        val truncated = fileOf("""[{"lat":38.1,"lon":-85.1,"type":"ALPR"}""")   // no closing ]
        val failed = runCatching { CameraIndex.parse(truncated) }
        assertTrue("a truncated file must not parse cleanly", failed.isFailure)

        val htmlErrorPage = fileOf("<html><body>502 Bad Gateway</body></html>")
        assertTrue(runCatching { CameraIndex.parse(htmlErrorPage) }.isFailure)
    }

    @Test
    fun `the previously loaded list is unaffected by a failed parse`() {
        val good = CameraIndex.parse(fileOf(newFile))
        runCatching { CameraIndex.parse(fileOf("not json at all")) }
        // The in-memory index is a separate object; a failed parse cannot
        // reach in and damage it.
        assertEquals(2, good.size)
        assertTrue(good.hasDetails)
        assertEquals("Flock Safety", good.rowAt(0)!!.details.maker)
    }
}
