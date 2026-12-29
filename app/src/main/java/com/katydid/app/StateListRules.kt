package com.katydid.app

/**
 * How a 51-long list of states is shown, and whether a batch of them fits.
 *
 * Pure, so the ordering, the search and the refusals are tested without a
 * screen or a phone.
 */
object StateListRules {

    /**
     * Does this state answer to what has been typed?
     *
     * Three ways, because people type all three:
     *
     *  * the **whole name** from the start - "new york", "west virginia",
     *    "north c". Matching only single words lost every two-word state,
     *    which is 11 of the 51.
     *  * any **word** of the name from the start - "york", "virginia",
     *    "carolina".
     *  * the **two-letter code** - "ny", "wv", "dc".
     *
     * Plus the names people actually use for the District: "washington dc",
     * "washington, D.C.". Full stops and commas are dropped and runs of
     * space collapsed first, so "d.c." and "dc" are the same thing.
     */
    fun matches(entry: StateMapEntry, query: String): Boolean {
        val q = normalize(query)
        if (q.isEmpty()) return true
        val name = normalize(entry.name)
        if (name.startsWith(q)) return true
        if (name.split(' ', '-').any { it.startsWith(q) }) return true
        if (entry.code.lowercase().startsWith(q)) return true
        return ALIASES[entry.code]?.any { it.startsWith(q) } == true
    }

    /** Lower case, no full stops or commas, single spaces. */
    fun normalize(text: String): String =
        text.lowercase().replace(PUNCTUATION, "").replace(RUNS_OF_SPACE, " ").trim()

    private val PUNCTUATION = Regex("[.,'`’]")
    private val RUNS_OF_SPACE = Regex("\\s+")

    /** What people call a place when its official name is not what they say. */
    private val ALIASES: Map<String, List<String>> = mapOf(
        "DC" to listOf("washington dc", "washington district of columbia"),
    )

    /** One headed block of the list. */
    data class Section(val title: String, val entries: List<StateMapEntry>)

    const val ON_THIS_PHONE = "On this phone"
    const val WHERE_YOU_ARE = "Where you are"
    const val ALL_STATES = "All states"
    const val NO_MATCHES = "No state matches that."
    const val SEARCH_HINT = "Search states"

    /**
     * Maps already on the phone first, then the state you are in, then the
     * rest A to Z. A search narrows every section; matching is on the name
     * and the two-letter code, case- and space-insensitive, so "ind",
     * "IN " and "indiana" all find Indiana.
     *
     * @param suggested the state the phone worked out you are in, from the
     *   outlines in [StateOutlines] - never from the network.
     */
    fun sections(
        all: List<StateMapEntry>,
        installed: Set<String>,
        suggested: String?,
        query: String,
    ): List<Section> {
        val matches = { e: StateMapEntry -> matches(e, query) }
        val byName = compareBy<StateMapEntry> { it.name }
        val here = all.filter { it.code == suggested && it.code !in installed && matches(it) }
        val mine = all.filter { it.code in installed && matches(it) }.sortedWith(byName)
        val rest = all.filter { it.code !in installed && it.code != suggested && matches(it) }.sortedWith(byName)
        return buildList {
            if (mine.isNotEmpty()) add(Section(ON_THIS_PHONE, mine))
            if (here.isNotEmpty()) add(Section(WHERE_YOU_ARE, here))
            if (rest.isNotEmpty()) add(Section(ALL_STATES, rest))
        }
    }

    /**
     * Whether a batch of downloads fits, and the plain reason when it does
     * not. [freeBytes] is what the volume reports now; the margin is the
     * same one a single download keeps, so a batch cannot fill the phone to
     * the last byte.
     */
    fun fits(totalBytes: Long, freeBytes: Long, margin: Long = StateMapPolicy.FREE_SPACE_MARGIN_BYTES): String? {
        if (totalBytes <= 0L) return null
        val needed = totalBytes + margin
        if (freeBytes >= needed) return null
        val short = needed - freeBytes
        return "Not enough space: this needs ${StateMapCatalog.sizeLabel(needed)} and " +
            "${StateMapCatalog.sizeLabel(freeBytes)} is free. Free up ${StateMapCatalog.sizeLabel(short)}, " +
            "or download states one at a time."
    }

    /** "12.4 GB of maps · 300 GB free" - said before the batch starts, not after. */
    fun batchLine(totalBytes: Long, freeBytes: Long): String =
        "${StateMapCatalog.sizeLabel(totalBytes)} of maps \u00b7 ${StateMapCatalog.sizeLabel(freeBytes)} free on this phone"
}
