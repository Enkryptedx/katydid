package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every rule in PlacesWording that can be stated without a screen. */
class PlacesWordingTest {

    // ------------------------------------------------------- the seven kinds
    @Test
    fun `there are exactly seven kinds in the offered order`() {
        assertEquals(
            listOf("hospital", "pharmacy", "fuel", "supermarket",
                "drinking_water", "fire_station", "police"),
            PlacesWording.KINDS.map { it.group },
        )
    }

    @Test
    fun `each kind has the label Charlie asked for`() {
        assertEquals(
            listOf("Hospitals", "Pharmacies", "Gas stations", "Supermarkets",
                "Drinking water", "Fire stations", "Police"),
            PlacesWording.KINDS.map { it.label },
        )
    }

    @Test
    fun `every kind maps to a group PlacesIndex actually carries`() {
        // Guards a typo in a group key, which would show an empty list rather
        // than fail: the panel would look working and be silently broken.
        val assetGroups = listOf("drinking_water", "fire_station", "fuel",
            "hospital", "pharmacy", "police", "supermarket")
        for (kind in PlacesWording.KINDS) {
            assertTrue("${kind.group} is not a real group",
                kind.group in assetGroups)
        }
    }

    @Test
    fun `an unknown group has no kind`() {
        assertEquals(null, PlacesWording.kindFor("laundromat"))
    }

    // ------------------------------------------------------------ the name
    @Test
    fun `a place with no name shows its kind`() {
        assertEquals("Gas station", PlacesWording.displayName("fuel", null))
        assertEquals("Hospital", PlacesWording.displayName("hospital", ""))
        assertEquals("Police station", PlacesWording.displayName("police", "   "))
    }

    @Test
    fun `a place with a name shows it, trimmed`() {
        assertEquals("Kroger", PlacesWording.displayName("supermarket", "  Kroger "))
    }

    @Test
    fun `an unknown group with no name still says something`() {
        assertEquals("Place", PlacesWording.displayName("laundromat", null))
    }

    // ------------------------------------------------------- direction words
    @Test
    fun `direction is a word, not initials`() {
        assertEquals("north", PlacesWording.directionWord(0.0))
        assertEquals("northeast", PlacesWording.directionWord(45.0))
        assertEquals("east", PlacesWording.directionWord(90.0))
        assertEquals("southeast", PlacesWording.directionWord(135.0))
        assertEquals("south", PlacesWording.directionWord(180.0))
        assertEquals("southwest", PlacesWording.directionWord(225.0))
        assertEquals("west", PlacesWording.directionWord(270.0))
        assertEquals("northwest", PlacesWording.directionWord(315.0))
    }

    @Test
    fun `direction wraps past a full circle`() {
        assertEquals("north", PlacesWording.directionWord(360.0))
        assertEquals("north", PlacesWording.directionWord(359.0))
    }

    // --------------------------------------------- distance and direction
    @Test
    fun `under a fifth of a mile shows feet`() {
        // 1000 ft is about 0.19 mi, which is the shared helper's switch point.
        val line = PlacesWording.distanceAndDirection(250.0, 45.0, metric = false)
        assertTrue(line, line.contains(" ft,"))
        assertTrue(line.endsWith("northeast"))
    }

    @Test
    fun `further than that shows miles`() {
        val line = PlacesWording.distanceAndDirection(3700.0, 45.0, metric = false)
        assertTrue(line, line.contains(" mi,"))
    }

    @Test
    fun `the line reads like the example`() {
        assertEquals("2.3 mi, northeast",
            PlacesWording.distanceAndDirection(3701.5, 45.0, metric = false))
    }

    @Test
    fun `metric still works for anyone using it`() {
        val line = PlacesWording.distanceAndDirection(250.0, 90.0, metric = true)
        assertTrue(line, line.contains(" m,"))
    }

    // ------------------------------------------------------------- notes
    @Test
    fun `a hospital with the mark says emergency room`() {
        assertEquals(listOf("Emergency room"),
            PlacesWording.cardNotes("hospital", true, false, false))
    }

    @Test
    fun `a hospital without the mark says it is not listed`() {
        // No mark is a fact about the RECORD, not about the hospital: silence
        // would read as "no emergency room", which the data does not say.
        assertEquals(listOf("Emergency room not listed"),
            PlacesWording.cardNotes("hospital", false, false, false))
    }

    @Test
    fun `a specialty hospital warns it may not take emergencies`() {
        assertEquals(
            listOf("Emergency room not listed",
                "Specialty hospital. May not take emergencies."),
            PlacesWording.cardNotes("hospital", false, true, false),
        )
    }

    @Test
    fun `may be closed is shown for any kind`() {
        assertEquals(listOf("May be closed"),
            PlacesWording.cardNotes("pharmacy", false, false, true))
    }

    @Test
    fun `a plain place has no notes`() {
        assertTrue(PlacesWording.cardNotes("fuel", false, false, false).isEmpty())
    }

    @Test
    fun `a non-hospital never gets an emergency room note`() {
        val notes = PlacesWording.cardNotes("pharmacy", true, true, false)
        assertFalse(notes.any { it.contains("Emergency") })
        assertFalse(notes.any { it.contains("Specialty") })
    }

    // -------------------------------------------------------- the geo link
    @Test
    fun `the geo link carries the place position`() {
        val uri = PlacesWording.geoUri(39.76838, -86.15806, "Eskenazi Hospital")
        assertTrue(uri, uri.startsWith("geo:39.76838,-86.15806?q=39.76838,-86.15806("))
    }

    @Test
    fun `the geo link never carries the person's position`() {
        // The whole point: a directions intent with a start point would hand
        // the user's location to whichever app answers.
        val uri = PlacesWording.geoUri(39.76838, -86.15806, "Eskenazi")
        // The destination appears exactly twice -- once as the geo: target and
        // once as the q= label -- and nowhere else. A third coordinate pair,
        // or any origin parameter, would mean a start point rode along.
        assertEquals(2, uri.split("39.76838").size - 1)
        assertEquals(2, uri.split("-86.15806").size - 1)
        for (param in listOf("saddr", "origin", "from", "daddr=", "&")) {
            assertFalse("$param in $uri", uri.contains(param))
        }
    }

    @Test
    fun `a name with spaces and punctuation is encoded`() {
        val uri = PlacesWording.geoUri(1.0, 2.0, "Joe's Gas & Wash")
        assertFalse("a raw space would break the intent", uri.contains(" "))
        assertTrue(uri, uri.contains("%26") || uri.contains("%27") ||
            uri.contains("+"))
    }

    @Test
    fun `an accented name survives encoding`() {
        val uri = PlacesWording.geoUri(1.0, 2.0, "Café Pharmacie")
        assertFalse(uri.contains(" "))
        assertTrue(uri.contains("%"))
    }

    @Test
    fun `a nameless place still gets a usable link`() {
        assertEquals("geo:1.00000,2.00000?q=1.00000,2.00000",
            PlacesWording.geoUri(1.0, 2.0, null))
        assertEquals("geo:1.00000,2.00000?q=1.00000,2.00000",
            PlacesWording.geoUri(1.0, 2.0, "  "))
    }

    // ----------------------------------------------------------- the lines
    @Test
    fun `the safety line is exact`() {
        assertEquals(
            "Places can be missing, moved or closed. In an emergency, call 911.",
            PlacesWording.SAFETY_LINE,
        )
    }

    @Test
    fun `the other fixed lines are exact`() {
        assertEquals("From the middle of the map", PlacesWording.FROM_MAP_CENTRE)
        assertEquals("The places list could not be read.", PlacesWording.DAMAGED)
        assertEquals("Loading places", PlacesWording.LOADING)
        assertEquals("Opens your map app, which may use the internet.",
            PlacesWording.OPENS_MAP_APP)
        assertEquals("No map app found", PlacesWording.NO_MAP_APP)
    }

    @Test
    fun `the data date line names the date, or says nothing`() {
        assertEquals("Places data from 2026-12-31",
            PlacesWording.dataDateLine("2026-12-31"))
        assertEquals(null, PlacesWording.dataDateLine(null))
        assertEquals(null, PlacesWording.dataDateLine("   "))
    }


    @Test
    fun `a space becomes percent-20, never a plus`() {
        // URLEncoder form-encodes, so a space arrives as "+" and a map app
        // shows it literally. Charlie's real-data case:
        val uri = PlacesWording.geoUri(
            39.76838, -86.15806, "Times Pharmacy (Good Neighbor Pharmacy)")
        assertFalse("a raw + would display as a plus sign: $uri", uri.contains("+"))
        assertTrue(uri, uri.contains("Times%20Pharmacy%20"))
        assertTrue(uri, uri.contains("Good%20Neighbor%20Pharmacy"))
    }

    @Test
    fun `the brackets around the label survive`() {
        val uri = PlacesWording.geoUri(1.0, 2.0, "Times Pharmacy (Good Neighbor Pharmacy)")
        assertTrue(uri, uri.endsWith(")"))
        assertTrue(uri, uri.contains("?q=1.00000,2.00000("))
    }

    // -------------------------------------------------------- TalkBack row
    @Test
    fun `a row is read as one phrase`() {
        assertEquals(
            "Gas station, 2.3 mi, northeast",
            PlacesWording.rowDescription("fuel", null, 3701.5, 45.0, metric = false),
        )
    }
}
