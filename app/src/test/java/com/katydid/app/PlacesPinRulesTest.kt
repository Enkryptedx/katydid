package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The place pins' rules, checked without a map. */
class PlacesPinRulesTest {

    private fun place(
        group: String = "hospital",
        lat: Double = 39.7684,
        lon: Double = -86.1581,
        name: String? = "Somewhere",
    ) = PlacesIndex.Place(group, lat, lon, name, hasEmergencyRoom = false, isSpecialty = false, mayBeClosed = false)

    @Test
    fun `every kind in the panel has its own letter and color`() {
        assertEquals(PlacesWording.KINDS.map { it.group }.toSet(), PlacesPinRules.LOOKS.keys)
        assertEquals(PlacesPinRules.LOOKS.size, PlacesPinRules.LOOKS.values.map { it.letter }.toSet().size)
        assertEquals(PlacesPinRules.LOOKS.size, PlacesPinRules.LOOKS.values.map { it.color }.toSet().size)
    }

    @Test
    fun `the pins on screen never pass the limit, however many kinds are on`() {
        assertEquals(0, PlacesPinRules.limitPerKind(0, 0))
        for (kinds in 1..PlacesWording.KINDS.size) {
            val each = PlacesPinRules.limitPerKind(kinds, PlacesPinRules.MAX_PINS + 1)
            assertTrue(each > 0)
            assertTrue(each * kinds <= PlacesPinRules.MAX_PINS)
            // While they all fit, one busy kind may use the whole allowance.
            assertEquals(PlacesPinRules.MAX_PINS, PlacesPinRules.limitPerKind(kinds, PlacesPinRules.MAX_PINS))
        }
    }

    @Test
    fun `a few hospitals are drawn however far out the map is`() {
        // The bug from the first drive: three hospitals within five miles, and
        // the zoom that could hold them was the zoom that hid them.
        assertFalse(PlacesPinRules.tooMany(3, 6.0))
        assertEquals(null, PlacesPinRules.hintFor(setOf("hospital"), 3, 6.0))
        assertTrue(PlacesPinRules.tooMany(PlacesPinRules.MAX_PINS + 1, 6.0))
        assertFalse(PlacesPinRules.tooMany(PlacesPinRules.MAX_PINS + 1, PlacesPinRules.MIN_ZOOM))
    }

    @Test
    fun `an empty map always says why`() {
        assertEquals(null, PlacesPinRules.hintFor(emptySet(), 0, 12.0))
        assertEquals("No places in view. Zoom out.", PlacesPinRules.hintFor(setOf("hospital"), 0, 14.0))
        assertEquals("Zoom in to see places", PlacesPinRules.hintFor(setOf("fuel"), 5000, 6.0))
    }

    @Test
    fun `the picked place is drawn once, even when its kind is on`() {
        val picked = place()
        val merged = PlacesPinRules.merge(picked, listOf(place(), place(lat = 39.8)))
        assertEquals(2, merged.size)
        assertEquals(picked, merged[PlacesPinRules.keyOf(picked)])
        val json = PlacesPinRules.geoJson(merged, picked)
        assertEquals(1, Regex("\"p\":true").findAll(json).count())
        assertEquals(1, Regex("\"p\":false").findAll(json).count())
    }

    @Test
    fun `longitude comes first, and no name goes in`() {
        val awkward = place(name = "Joe\"s \\ Place")
        val json = PlacesPinRules.geoJson(PlacesPinRules.merge(awkward, emptyList()), null)
        assertTrue(json.contains("[-86.15810,39.76840]"))
        assertFalse(json.contains("Joe"))
        assertTrue(looksLikeFeatureCollection(json))
    }

    @Test
    fun `nothing on makes an empty, valid collection`() {
        val json = PlacesPinRules.geoJson(emptyMap(), null)
        assertEquals("""{"type":"FeatureCollection","features":[]}""", json)
    }

    @Test
    fun `an unknown kind is left out rather than drawn blank`() {
        val json = PlacesPinRules.geoJson(PlacesPinRules.merge(null, listOf(place(group = "castle"), place())), null)
        assertEquals(1, Regex("\"Feature\"").findAll(json).count())
    }

    @Test
    fun `switching a kind twice leaves it off, and clear empties everything`() {
        val state = PlacesOnMap()
        assertTrue(state.shown.isEmpty())
        state.toggle("police")
        assertEquals(setOf("police"), state.shown)
        state.toggle("police")
        assertTrue(state.shown.isEmpty())
        state.toggle("fuel")
        state.picked = place()
        state.clear()
        assertTrue(state.shown.isEmpty())
        assertEquals(null, state.picked)
    }

    @Test
    fun `the labels say what is on the map`() {
        val kind = PlacesWording.KINDS.first()
        assertEquals("Hospitals", PlacesWording.choiceLabel(kind, onMap = false))
        assertEquals("Hospitals (on the map)", PlacesWording.choiceLabel(kind, onMap = true))
        assertEquals("Hide these from the map", PlacesWording.toggleLabel(onMap = true))
        assertEquals("Show these on the map", PlacesWording.toggleLabel(onMap = false))
    }

    @Test
    fun `the list says which hospital has an emergency room, and which may not take one`() {
        val plain = place()
        assertEquals(null, PlacesWording.rowNote(plain))
        assertEquals("Emergency room", PlacesWording.rowNote(plain.copy(hasEmergencyRoom = true)))
        // A specialty hospital is never offered as an emergency room.
        assertEquals("Specialty hospital", PlacesWording.rowNote(plain.copy(hasEmergencyRoom = true, isSpecialty = true)))
        assertEquals("May be closed", PlacesWording.rowNote(place(group = "pharmacy").copy(mayBeClosed = true)))
    }
}
