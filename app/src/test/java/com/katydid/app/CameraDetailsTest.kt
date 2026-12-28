package com.katydid.app

import org.junit.Assert.assertEquals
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
 * The newer dataset fields, and the older file that must keep working.
 *
 * ## Why back-compatibility is a hard requirement here
 *
 * The dataset lives on the phone and refreshes over the network. A user who
 * has not refreshed - or cannot, which is the whole premise of this app - is
 * holding a file with no header object and no `m`/`d` fields at all. If the
 * parser needed them, the app would come up empty for exactly the people it
 * is built for.
 *
 * So every new field is optional by construction, and these tests pin that
 * rather than trusting it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CameraDetailsTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun fileOf(json: String): File =
        temp.newFile("cameras-${System.nanoTime()}.json").apply { writeText(json) }

    /** Exactly the shape already on people's phones: no header, no m/d. */
    private val oldFormat = """
        [
          {"lat": 38.2527, "lon": -85.7585, "type": "ALPR"},
          {"lat": 38.2600, "lon": -85.7600, "type": "camera"}
        ]
    """.trimIndent()

    /** The current shape: lookup-table header plus per-row m and d. */
    private val newFormat = """
        [
          {"tables":{"mf":["Flock Safety","Motorola Solutions"]}},
          {"lat": 38.2527, "lon": -85.7585, "type": "ALPR", "m": 0, "d": [90]},
          {"lat": 38.2600, "lon": -85.7600, "type": "camera", "m": 1, "d": [0, 180]},
          {"lat": 38.2700, "lon": -85.7700, "type": "ALPR"}
        ]
    """.trimIndent()

    // ---- item 8: the old file still works ------------------------------

    @Test
    fun `the older dataset format still parses and still alerts`() {
        val index = CameraIndex.parse(fileOf(oldFormat))
        assertEquals(2, index.size)
        // The plate reader must still drive the proximity warning.
        assertTrue(index.nearestMeters(38.2527, -85.7585, 5000.0) != null)
    }

    @Test
    fun `the older format simply has no maker or direction`() {
        val index = CameraIndex.parse(fileOf(oldFormat))
        val details = index.detailsAt(38.2527, -85.7585)
        // Either no row of details at all, or details with both fields empty -
        // what must NOT happen is a crash or an invented value.
        if (details != null) {
            assertNull(details.maker)
            assertNull(details.directions)
        }
        assertEquals("Direction not listed", describeDirections(details?.directions))
    }

    // ---- the new fields -------------------------------------------------

    @Test
    fun `the header table is read and the row count excludes it`() {
        val index = CameraIndex.parse(fileOf(newFormat))
        assertEquals("the header must not count as a camera", 3, index.size)
    }

    @Test
    fun `maker and direction come back for the right camera`() {
        val index = CameraIndex.parse(fileOf(newFormat))
        val alpr = index.detailsAt(38.2527, -85.7585)
        assertEquals("Flock Safety", alpr?.maker)
        assertEquals(1, alpr?.directions?.size)
        assertEquals(90, alpr?.directions?.get(0))

        val cam = index.detailsAt(38.2600, -85.7600)
        assertEquals("Motorola Solutions", cam?.maker)
        assertEquals(2, cam?.directions?.size)
    }

    @Test
    fun `a row with no maker or direction is still a camera`() {
        val index = CameraIndex.parse(fileOf(newFormat))
        val plain = index.detailsAt(38.2700, -38.0)   // wrong longitude
        assertNull("a miss must be null, not a wrong answer", plain)
        val real = index.detailsAt(38.2700, -85.7700)
        assertNull(real?.maker)
        assertNull(real?.directions)
    }

    @Test
    fun `an out-of-range maker index does not crash or invent a name`() {
        val index = CameraIndex.parse(
            fileOf("""[{"tables":{"mf":["Only One"]}},{"lat":38.1,"lon":-85.1,"type":"ALPR","m":7}]"""),
        )
        assertNull(index.detailsAt(38.1, -85.1)?.maker)
    }

    // ---- item 7: how direction reads ------------------------------------

    @Test
    fun `a missing direction says so rather than staying silent`() {
        // Silence would read as "this camera sees everything".
        assertEquals("Direction not listed", describeDirections(null))
        assertEquals("Direction not listed", describeDirections(intArrayOf()))
    }

    @Test
    fun `one bearing reads as a compass point and a number`() {
        assertEquals("Faces E (90°)", describeDirections(intArrayOf(90)))
        assertEquals("Faces N (0°)", describeDirections(intArrayOf(0)))
    }

    @Test
    fun `every direction is shown when a position has more than one`() {
        // A gantry reading both carriageways is two cameras' worth of
        // coverage; reporting only the first would understate it.
        assertEquals("Faces N (0°) and S (180°)", describeDirections(intArrayOf(180, 0)))
        val four = describeDirections(intArrayOf(320, 56, 230, 140))
        assertTrue(four, four.contains("56°") && four.contains("320°"))
        assertTrue(four, four.startsWith("Faces "))
    }

    @Test
    fun `compass points round to the nearest of eight`() {
        assertEquals("N", compassPoint(0))
        assertEquals("N", compassPoint(359))
        assertEquals("NE", compassPoint(45))
        assertEquals("E", compassPoint(90))
        assertEquals("S", compassPoint(180))
        assertEquals("W", compassPoint(270))
        assertEquals("N", compassPoint(360))
    }

    @Test
    fun `no operator name is ever offered by the details type`() {
        // The dataset ships none, and the card must have no way to show one.
        val fields = CameraDetails::class.java.declaredFields.map { it.name }
        assertTrue(
            "CameraDetails must not carry an operator: $fields",
            fields.none { it.contains("operator", ignoreCase = true) },
        )
    }
}
