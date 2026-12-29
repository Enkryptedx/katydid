package com.katydid.app

/**
 * How a 51-long list of states is shown, and whether a batch of them fits.
 *
 * Pure, so the ordering, the search and the refusals are tested without a
 * screen or a phone.
 */
object StateListRules {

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
        val q = query.trim().lowercase()
        // Word prefixes, not substrings anywhere: typing "in" must find
        // Indiana, not Wyom-in-g. "york" still finds New York, because every
        // word is tried, and the two-letter code is tried as well.
        val matches = { e: StateMapEntry ->
            q.isEmpty() ||
                e.code.lowercase().startsWith(q) ||
                e.name.lowercase().split(' ', '-').any { it.startsWith(q) }
        }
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
