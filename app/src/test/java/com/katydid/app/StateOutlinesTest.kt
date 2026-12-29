package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The offer must name the state you are actually looking at. Boxes could
 * not: Cincinnati is inside Kentucky's box, Kansas City inside both
 * Kansas's and Missouri's, Louisville inside Indiana's.
 */
class StateOutlinesTest {

    private val outlines: StateOutlines by lazy {
        StateOutlines.parse(File("src/main/assets/state-outlines.bin").readBytes())
    }

    private fun store(vararg installed: String): StateMapStore {
        val dir = java.nio.file.Files.createTempDirectory("maps").toFile()
        for (code in installed) File(dir, "$code-20261228.pmtiles").writeBytes(ByteArray(64) { 1 })
        return StateMapStore(dir) { outlines }
    }

    @Test
    fun `the asset carries all 51 shapes`() {
        assertEquals(51, outlines.codes.size)
        assertTrue(outlines.codes.containsAll(listOf("AK", "HI", "DC", "KY", "IN", "OH", "KS", "MO")))
    }

    @Test
    fun `the state-line pairs that rectangles got wrong`() {
        // Ohio River: Cincinnati OH / Covington KY, Louisville KY / Jeffersonville IN,
        // Evansville IN / Henderson KY.
        assertEquals("OH", outlines.stateAt(39.1031, -84.5120))
        assertEquals("KY", outlines.stateAt(39.0837, -84.5086))
        assertEquals("KY", outlines.stateAt(38.2527, -85.7585))
        assertEquals("IN", outlines.stateAt(38.2776, -85.7372))
        assertEquals("IN", outlines.stateAt(37.9716, -87.5711))
        assertEquals("KY", outlines.stateAt(37.8362, -87.5903))
        // Kansas City, both sides of the state line.
        assertEquals("KS", outlines.stateAt(39.1142, -94.6275))
        assertEquals("MO", outlines.stateAt(39.0997, -94.5786))
        // DC, and its neighbours a couple of miles away.
        assertEquals("DC", outlines.stateAt(38.9072, -77.0369))
        assertEquals("VA", outlines.stateAt(38.8816, -77.0910))
        assertEquals("MD", outlines.stateAt(38.9907, -77.0261))
    }

    @Test
    fun `islands and the antimeridian`() {
        assertEquals("AK", outlines.stateAt(61.2181, -149.9003))
        assertEquals("AK", outlines.stateAt(51.8800, -176.6581))   // Adak, past -180 in the source
        assertEquals("AK", outlines.stateAt(52.9100, 172.9000))    // Attu, east of the date line
        assertEquals("HI", outlines.stateAt(21.3099, -157.8581))
        assertEquals("HI", outlines.stateAt(19.7297, -155.0900))
        assertEquals("FL", outlines.stateAt(24.5551, -81.7800))    // Key West
        assertEquals("MI", outlines.stateAt(46.5436, -87.3954))    // Upper Peninsula
        assertEquals("LA", outlines.stateAt(29.9511, -90.0715))
        assertEquals("MD", outlines.stateAt(38.3365, -75.0849))    // Ocean City, across the bay
    }

    @Test
    fun `nowhere is not a state`() {
        assertNull(outlines.stateAt(36.0, -70.0))       // Atlantic
        assertNull(outlines.stateAt(26.0, -90.0))       // Gulf of Mexico
        assertNull(outlines.stateAt(43.5, -87.0))       // Lake Michigan
        assertNull(outlines.stateAt(43.6532, -79.3832)) // Toronto
        assertNull(outlines.stateAt(19.4326, -99.1332)) // Mexico City
    }

    @Test
    fun `the offer names the state you are looking at, and never one already installed`() {
        val none = store()
        assertEquals("KY", none.offerFor(38.2527, -85.7585)?.code)     // Louisville
        assertEquals("IN", none.offerFor(39.8434, -86.3950)?.code)     // Brownsburg
        assertEquals("IN", none.offerFor(38.2776, -85.7372)?.code)     // Jeffersonville, across the river
        // Cincinnati is Ohio, though it sits inside Kentucky's old box. All
        // 51 are published now, so the offer names Ohio.
        assertEquals("OH", none.offerFor(39.1031, -84.5120)?.code)
        assertEquals("KY", none.offerFor(39.0837, -84.5086)?.code)     // Covington, across the river
        assertEquals("KS", none.offerFor(39.1142, -94.6275)?.code)     // Kansas City, both sides
        assertEquals("MO", none.offerFor(39.0997, -94.5786)?.code)
        assertEquals("DC", none.offerFor(38.9072, -77.0369)?.code)
        assertNull(none.offerFor(36.0, -70.0))                          // the sea
        // Installed states are never offered.
        assertNull(store("KY").offerFor(38.2527, -85.7585))
        assertEquals("IN", store("KY").offerFor(39.8434, -86.3950)?.code)
    }

    @Test
    fun `the generator and the app agree on the asset`() {
        val tool = File("../tools/build-state-outlines/build_state_outlines.py")
        assertTrue(tool.isFile)
        val src = tool.readText()
        assertTrue(src.contains("cb_2023"))
        // The app's fold must match the generator's unwrap().
        assertEquals(-187.1, StateOutlines.normalizeLongitude(172.9), 1e-9)
        assertEquals(-85.7585, StateOutlines.normalizeLongitude(-85.7585), 1e-9)
    }
}
