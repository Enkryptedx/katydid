package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Items 7, 9 and 10: a 51-long list, a batch that must fit, and a picked file's real size. */
class StateListRulesTest {

    private fun entry(code: String, name: String, bytes: Long = 100_000_000L) =
        StateMapEntry(code, name, "20261228", bytes, "https://example.invalid/$code", "0".repeat(64))

    private val fifty = listOf(
        entry("AL", "Alabama"), entry("AK", "Alaska"), entry("AZ", "Arizona"), entry("CA", "California"),
        entry("DC", "District of Columbia"), entry("IN", "Indiana"), entry("KS", "Kansas"),
        entry("KY", "Kentucky"), entry("MO", "Missouri"), entry("OH", "Ohio"), entry("WY", "Wyoming"),
    )

    // ---- 7 ----
    @Test
    fun `on this phone first, then where you are, then A to Z`() {
        val s = StateListRules.sections(fifty, installed = setOf("KY", "AK"), suggested = "OH", query = "")
        assertEquals(listOf(StateListRules.ON_THIS_PHONE, StateListRules.WHERE_YOU_ARE, StateListRules.ALL_STATES), s.map { it.title })
        assertEquals(listOf("AK", "KY"), s[0].entries.map { it.code })          // installed, A-Z by name
        assertEquals(listOf("OH"), s[1].entries.map { it.code })
        // The rest A-Z by name, with the installed and the suggested removed.
        assertEquals(
            listOf("Alabama", "Arizona", "California", "District of Columbia", "Indiana", "Kansas", "Missouri", "Wyoming"),
            s[2].entries.map { it.name },
        )
    }

    @Test
    fun `a state already on the phone is never also suggested`() {
        val s = StateListRules.sections(fifty, installed = setOf("OH"), suggested = "OH", query = "")
        assertEquals(listOf(StateListRules.ON_THIS_PHONE, StateListRules.ALL_STATES), s.map { it.title })
        assertEquals(listOf("OH"), s[0].entries.map { it.code })
    }

    @Test
    fun `no location, no suggestion`() {
        val s = StateListRules.sections(fifty, installed = emptySet(), suggested = null, query = "")
        assertEquals(listOf(StateListRules.ALL_STATES), s.map { it.title })
        assertEquals(fifty.size, s[0].entries.size)
    }

    @Test
    fun `search by name or code, any case, any spacing`() {
        fun codes(q: String) = StateListRules.sections(fifty, emptySet(), null, q).flatMap { it.entries }.map { it.code }
        assertEquals(listOf("IN"), codes("indiana"))
        assertEquals(listOf("IN"), codes("  IND "))
        assertEquals(listOf("IN"), codes("in"))              // Indiana - not Wyom-in-g
        assertEquals(listOf("CA"), codes("cal"))
        assertEquals(listOf("DC"), codes("columbia"))        // a later word in the name
        assertEquals(listOf("KS", "KY"), codes("k").filter { it in listOf("KS", "KY") })
        assertEquals(listOf("DC"), codes("district"))
        assertEquals(listOf("DC"), codes("dc"))
        assertTrue(codes("ZZ").isEmpty())
        assertTrue(StateListRules.sections(fifty, emptySet(), null, "ZZ").isEmpty())
        // A search narrows every block, not just the last one.
        val s = StateListRules.sections(fifty, installed = setOf("KY"), suggested = "OH", query = "k")
        assertEquals(listOf("KY"), s.first { it.title == StateListRules.ON_THIS_PHONE }.entries.map { it.code })
        assertTrue(s.none { it.title == StateListRules.WHERE_YOU_ARE })
    }

    @Test
    fun `the real catalog goes through the same rules`() {
        val s = StateListRules.sections(StateMapCatalog.available, emptySet(), "KY", "")
        assertEquals(StateMapCatalog.available.size, s.sumOf { it.entries.size })
        assertTrue(s.first().entries.isNotEmpty())
    }

    // ---- 9 ----
    @Test
    fun `a batch must fit, and says plainly what it needs`() {
        val margin = StateMapPolicy.FREE_SPACE_MARGIN_BYTES
        assertNull(StateListRules.fits(1_000_000_000L, 1_000_000_000L + margin))
        assertNull(StateListRules.fits(0L, 0L))
        val why = StateListRules.fits(10_000_000_000L, 2_000_000_000L)
        assertTrue(why!!, why.startsWith("Not enough space:"))
        assertTrue(why, why.contains("is free"))
        assertTrue(why, why.contains("Free up"))
        assertTrue(why, why.contains("one at a time"))
        assertTrue(StateListRules.batchLine(1_000_000_000L, 9_000_000_000L).contains("of maps"))
        assertTrue(StateListRules.batchLine(1_000_000_000L, 9_000_000_000L).contains("free on this phone"))
        // The screen refuses before anything downloads, and offers no confirm.
        val screen = File("src/main/java/com/katydid/app/StateMapsScreen.kt").readText()
        assertTrue(screen.contains("val blocked = StateListRules.fits(total, free)"))
        assertTrue(screen.contains("blockedReason = blocked"))
        assertTrue(screen.contains("if (blockedReason != null) {"))
    }

    // ---- 10 ----
    @Test
    fun `a picked file is measured by its own size, not the biggest state`() {
        val dir = java.nio.file.Files.createTempDirectory("maps").toFile()
        val store = StateMapStore(dir)
        val limit = StateMapCatalog.largestPublishedBytes

        // Declared bigger than any published map: refused without reading a byte.
        val unreadable = object : java.io.InputStream() {
            override fun read(): Int = throw AssertionError("must not read a file it has already refused")
            override fun read(b: ByteArray, off: Int, len: Int): Int = read()
        }
        val tooBig = store.importCopy(unreadable, declaredBytes = limit + 1) as StateMapStore.ImportResult.Refused
        assertTrue(tooBig.reason, tooBig.reason.contains("larger than any map Katydid has published"))

        // A small declared size: the space gate uses it, so the refusal is
        // about the fingerprint, not about room for a 500 MB state.
        val small = store.importCopy(java.io.ByteArrayInputStream(ByteArray(2048) { 7 }), declaredBytes = 2048L)
        assertTrue((small as StateMapStore.ImportResult.Refused).reason.contains("fingerprint"))

        // A stream that lies about its size stops at the declared size.
        val endless = object : java.io.InputStream() {
            var n = 0L
            override fun read(): Int = 0
            override fun read(b: ByteArray, off: Int, len: Int): Int { n += len; return len }
        }
        val lied = store.importCopy(endless, declaredBytes = 1_000_000L) as StateMapStore.ImportResult.Refused
        assertTrue(lied.reason, lied.reason.contains("bigger than the"))
        assertTrue(endless.n <= 1_000_000L + (1 shl 16))
        assertTrue(dir.listFiles()!!.none { it.name.endsWith(".tmp") })

        // No declared size: the worst case still applies.
        val unknown = store.importCopy(java.io.ByteArrayInputStream(ByteArray(64)), declaredBytes = null)
        assertTrue(unknown is StateMapStore.ImportResult.Refused)
        // The screen asks Android for the size.
        val screen = File("src/main/java/com/katydid/app/StateMapsScreen.kt").readText()
        assertTrue(screen.contains("OpenableColumns.SIZE"))
        assertTrue(screen.contains("importCopy(input, declared)"))
    }
}
