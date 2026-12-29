package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Typing a state's name must find that state. Matching single words only
 * lost every two-word name - 11 of the 51 - so "new york", "west virginia"
 * and "north c" found nothing at all.
 */
class StateSearchNamesTest {

    private fun found(query: String): List<String> =
        StateListRules.sections(StateMapCatalog.available, emptySet(), null, query)
            .flatMap { it.entries }.map { it.code }

    @Test
    fun `all 51 full names, one by one`() {
        val all = StateMapCatalog.available
        assertEquals(51, all.size)
        val misses = all.filter { it.code !in found(it.name) }.map { "${it.code} (${it.name})" }
        assertTrue("full name finds nothing: $misses", misses.isEmpty())
        // And in lower case, upper case, and with trailing space.
        for (e in all) {
            assertTrue(e.name.lowercase(), e.code in found(e.name.lowercase()))
            assertTrue(e.name.uppercase(), e.code in found(e.name.uppercase()))
            assertTrue(e.name, e.code in found("  ${e.name} "))
        }
    }

    @Test
    fun `the two-word names that used to find nothing`() {
        assertEquals(listOf("NY"), found("new york"))
        assertEquals(listOf("WV"), found("west virginia"))
        assertEquals(listOf("NC"), found("north c"))
        assertEquals(listOf("ND"), found("north d"))
        assertEquals(listOf("SC"), found("south carolina"))
        assertEquals(listOf("NH"), found("new hampshire"))
        assertEquals(listOf("NM"), found("new mexico"))
        assertEquals(listOf("NJ"), found("new jersey"))
        assertEquals(listOf("RI"), found("rhode island"))
        // A shared first word still offers both.
        assertEquals(listOf("NC", "ND"), found("north").sorted())
        assertEquals(listOf("NH", "NJ", "NM", "NY"), found("new").sorted())
        assertEquals(listOf("VA", "WV"), found("virginia").sorted())
        assertEquals(listOf("NC", "SC"), found("carolina").sorted())
    }

    @Test
    fun `the District answers to what people call it`() {
        assertEquals(listOf("DC"), found("washington dc"))
        assertEquals(listOf("DC"), found("Washington, D.C."))
        assertEquals(listOf("DC"), found("washington d.c."))
        assertEquals(listOf("DC"), found("dc"))
        assertEquals(listOf("DC"), found("d.c."))
        assertEquals(listOf("DC"), found("district"))
        assertEquals(listOf("DC"), found("district of columbia"))
        assertEquals(listOf("DC"), found("columbia"))
        // "washington" on its own is ambiguous, so it offers both.
        assertEquals(listOf("DC", "WA"), found("washington").sorted())
    }

    @Test
    fun `codes still work and mid-word matches still do not`() {
        assertEquals(listOf("IN"), found("in"))          // Indiana, not Wyom-in-g
        assertEquals(listOf("NY"), found("ny"))
        assertEquals(listOf("WV"), found("wv"))
        assertEquals(listOf("CA"), found("ca").filter { it == "CA" })
        assertTrue(found("zzz").isEmpty())
        assertTrue("mid-word", "WY" !in found("in"))
        assertTrue("mid-word", "KS" !in found("ansas"))
    }

    @Test
    fun `normalising is the same for the query and the name`() {
        assertEquals("washington dc", StateListRules.normalize("  Washington,  D.C.  "))
        assertEquals("new york", StateListRules.normalize("New   York"))
        assertEquals("", StateListRules.normalize("  "))
    }
}
