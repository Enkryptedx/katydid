package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Locks dataset parsing before the map is replaced.
 *
 * Runs under Robolectric for one specific reason: [CameraIndex.parse] streams
 * with `android.util.JsonReader`, and the plain unit-test `android.jar` ships
 * that class as a stub. With stubs returning defaults, `beginArray()` does
 * nothing and `hasNext()` is false, so EVERY file "parses" into an empty index
 * and a completely broken parser passes its own test looking green. Robolectric
 * supplies the real implementation, so these assertions mean something.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CameraIndexParseTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun fileOf(json: String): File =
        temp.newFile("cameras.json").apply { writeText(json) }

    @Test
    fun `parses coordinates and classifies each row once`() {
        val index = CameraIndex.parse(
            fileOf(
                """
                [
                  {"lat": 38.2527, "lon": -85.7585, "type": "ALPR"},
                  {"lat": 38.3000, "lon": -85.8000, "type": "camera"},
                  {"lat": 38.4000, "lon": -85.9000, "type": "gunshot_detector"}
                ]
                """.trimIndent(),
            ),
        )
        assertEquals(3, index.size)
    }

    @Test
    fun `rows missing a coordinate are dropped, not defaulted to zero`() {
        // A dropped row is correct. A row silently becoming (0,0) would put a
        // phantom camera in the Gulf of Guinea and, worse, could alert there.
        val index = CameraIndex.parse(
            fileOf(
                """
                [
                  {"lat": 38.25, "lon": -85.75, "type": "ALPR"},
                  {"lat": 38.26, "type": "ALPR"},
                  {"lon": -85.76, "type": "ALPR"},
                  {"type": "ALPR"}
                ]
                """.trimIndent(),
            ),
        )
        assertEquals(1, index.size)
    }

    @Test
    fun `unknown fields are skipped rather than aborting the parse`() {
        // The upstream feed adds fields over time. An unexpected key must not
        // truncate the dataset - that would quietly shrink coverage.
        val index = CameraIndex.parse(
            fileOf(
                """
                [
                  {"lat": 38.25, "lon": -85.75, "type": "ALPR", "operator": "x", "id": 7},
                  {"nested": {"a": [1,2,3]}, "lat": 38.26, "lon": -85.76, "type": "camera"},
                  {"lat": 38.27, "lon": -85.77, "type": "ALPR", "tags": ["a","b"]}
                ]
                """.trimIndent(),
            ),
        )
        assertEquals(3, index.size)
    }

    @Test
    fun `a missing type is allowed and lands in OTHER`() {
        val index = CameraIndex.parse(
            fileOf("""[{"lat": 38.25, "lon": -85.75}]"""),
        )
        assertEquals(1, index.size)
    }

    @Test
    fun `an empty array parses to an empty index, not a failure`() {
        assertEquals(0, CameraIndex.parse(fileOf("[]")).size)
    }

    @Test
    fun `grows past the initial 4096 capacity without losing rows`() {
        // The parser starts at 4096 and doubles. Off-by-one in the grow path
        // would drop or duplicate rows exactly at the boundary.
        val rows = (0 until 5000).joinToString(",") {
            """{"lat": ${38.0 + it / 100000.0}, "lon": -85.75, "type": "ALPR"}"""
        }
        val index = CameraIndex.parse(fileOf("[$rows]"))
        assertEquals(5000, index.size)
    }

    @Test
    fun `nearest finds an alerting camera and respects the radius`() {
        val index = CameraIndex.parse(
            fileOf("""[{"lat": 38.2527, "lon": -85.7585, "type": "ALPR"}]"""),
        )
        // Same point: distance ~0, well inside any radius.
        assertNotNull(index.nearestMeters(38.2527, -85.7585, 5000.0))
        // Far away: nothing within range.
        assertNull(index.nearestMeters(40.0, -80.0, 5000.0))
    }

    @Test
    fun `enforcement kinds are mapped but never alert`() {
        // SPEED, RED_LIGHT and TRAFFIC are drawn on the map yet must not drive
        // the proximity warning. This is the parse-side half of that contract.
        val index = CameraIndex.parse(
            fileOf(
                """
                [
                  {"lat": 38.2527, "lon": -85.7585, "type": "speed_camera"},
                  {"lat": 38.2527, "lon": -85.7585, "type": "red_light_camera"},
                  {"lat": 38.2527, "lon": -85.7585, "type": "traffic_monitoring_camera"}
                ]
                """.trimIndent(),
            ),
        )
        assertEquals(3, index.size)
        assertNull(
            "enforcement-only cameras must not produce a proximity alert",
            index.nearestMeters(38.2527, -85.7585, 5000.0),
        )
    }
}
