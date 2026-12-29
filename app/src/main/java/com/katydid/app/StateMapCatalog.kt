package com.katydid.app

/**
 * One downloadable offline state map.
 *
 * The fingerprint ships INSIDE the APK: [sha256] is checked against the
 * downloaded bytes before the file is ever opened, so a file swapped on GitHub
 * - or corrupted on the way down - is rejected and deleted, and whatever map
 * was already installed stays. [sizeBytes] is shown before a download and used
 * for the free-space check, and must match the published file exactly: a
 * resumed download that lands on a different length is also rejected.
 */
data class StateMapEntry(
    /** USPS code, e.g. "KY". Also the installed file's stem. */
    val code: String,
    val name: String,
    /** Protomaps build date the archive was cut from, YYYYMMDD. */
    val versionDate: String,
    val sizeBytes: Long,
    val url: String,
    /** Lower-case hex, 64 chars. */
    val sha256: String,
    /** Max zoom in the archive; MapLibre overzooms past it. */
    val maxZoom: Int = StateMapCatalog.MAX_ZOOM,
) {
    /**
     * The file name as installed on the phone. Carries the version date, so
     * a newer version of a state lands BESIDE the old one and never over it.
     */
    val fileName: String get() = "$code-$versionDate.pmtiles"

    /** The partial-download companion, kept beside the final file. */
    val partFileName: String get() = "$code-$versionDate.pmtiles.part"

    /** The name offered when the user saves a copy. */
    val exportFileName: String get() = "katydid-$code-$versionDate.pmtiles"
}

/**
 * The states this build knows about.
 *
 * All 50 states plus DC are listed from the start, so the UI can show every
 * one; [available] carries the ones that have actually been built and
 * published. A state that is listed but not yet published shows as "not yet
 * available" rather than being absent, so the gap is visible instead of
 * looking like a design decision.
 *
 * Adding a state = run `tools/build-state-maps/build_state_map.py <CODE>`,
 * publish the archive as a release asset, and copy the record's bytes and
 * sha256 here. Nothing else changes.
 */
object StateMapCatalog {

    const val MAX_ZOOM = 14

    /** The release every published archive in this build lives under. */
    const val RELEASE_TAG = "state-maps-20261228"

    /** Protomaps build the published archives were cut from. */
    const val BUILD_DATE = "20261228"

    private const val BASE = "https://github.com/Enkryptedx/katydid/releases/download/$RELEASE_TAG"

    private fun url(code: String) = "$BASE/katydid-$code-z$MAX_ZOOM-$BUILD_DATE.pmtiles"

    /** USPS code -> name, same order as the build tool's list. */
    val allStates: List<Pair<String, String>> = listOf(
        "AL" to "Alabama", "AK" to "Alaska", "AZ" to "Arizona", "AR" to "Arkansas",
        "CA" to "California", "CO" to "Colorado", "CT" to "Connecticut", "DE" to "Delaware",
        "DC" to "District of Columbia", "FL" to "Florida", "GA" to "Georgia", "HI" to "Hawaii",
        "ID" to "Idaho", "IL" to "Illinois", "IN" to "Indiana", "IA" to "Iowa",
        "KS" to "Kansas", "KY" to "Kentucky", "LA" to "Louisiana", "ME" to "Maine",
        "MD" to "Maryland", "MA" to "Massachusetts", "MI" to "Michigan", "MN" to "Minnesota",
        "MS" to "Mississippi", "MO" to "Missouri", "MT" to "Montana", "NE" to "Nebraska",
        "NV" to "Nevada", "NH" to "New Hampshire", "NJ" to "New Jersey", "NM" to "New Mexico",
        "NY" to "New York", "NC" to "North Carolina", "ND" to "North Dakota", "OH" to "Ohio",
        "OK" to "Oklahoma", "OR" to "Oregon", "PA" to "Pennsylvania", "RI" to "Rhode Island",
        "SC" to "South Carolina", "SD" to "South Dakota", "TN" to "Tennessee", "TX" to "Texas",
        "UT" to "Utah", "VT" to "Vermont", "VA" to "Virginia", "WA" to "Washington",
        "WV" to "West Virginia", "WI" to "Wisconsin", "WY" to "Wyoming",
    )

    /**
     * The archives that exist. Bytes and SHA-256 are copied verbatim from
     * `tools/build-state-maps/records/<CODE>.json`.
     */
    val available: List<StateMapEntry> = listOf(
        StateMapEntry(
            code = "KY",
            name = "Kentucky",
            versionDate = BUILD_DATE,
            sizeBytes = 105_729_755L,
            url = url("KY"),
            sha256 = "4809fee4ab892f2ba77251f7126fb995f0cce63aa0f5bdfe115b03e52cb4fcff",
        ),
        StateMapEntry(
            code = "IN",
            name = "Indiana",
            versionDate = BUILD_DATE,
            sizeBytes = 137_703_050L,
            url = url("IN"),
            sha256 = "d418f07f1d8d79a7553c581f08a62d0d1d5d3e18f5979bdf8cbb346041513119",
        ),
    )

    /**
     * EVERY fingerprint Katydid has ever published, including versions that
     * [available] no longer offers for download. A copy saved from an older
     * build still loads, because its SHA-256 is still here. Append-only: a
     * fingerprint is never removed from this list once shipped.
     */
    val published: List<StateMapEntry> = available + listOf<StateMapEntry>(
        // (none superseded yet)
    )

    private val byCode: Map<String, StateMapEntry> = available.associateBy { it.code }
    private val bySha: Map<String, StateMapEntry> = published.associateBy { it.sha256 }

    /** The current download for a state. */
    fun entry(code: String): StateMapEntry? = byCode[code]

    /**
     * Rough published extent per state [minLon, minLat, maxLon, maxLat], for
     * offering the right state where no installed one has streets. Same
     * boxes the build tool clips to; a point inside is a point that state's
     * archive covers at street zoom.
     */
    fun boundsOf(code: String): DoubleArray? = when (code) {
        "IN" -> doubleArrayOf(-88.10, 37.77, -84.78, 41.76)
        "KY" -> doubleArrayOf(-89.57, 36.50, -81.96, 39.15)
        else -> null
    }

    fun isAvailable(code: String): Boolean = code in byCode

    /** The published entry with this exact fingerprint, from any version. */
    fun byFingerprint(sha256: String): StateMapEntry? = bySha[sha256.lowercase()]

    /** Every version ever published for a state, newest first. */
    fun versionsOf(code: String): List<StateMapEntry> =
        published.filter { it.code == code }.sortedByDescending { it.versionDate }

    /** The biggest file that could be a published map; Load a copy stops reading past it. */
    val largestPublishedBytes: Long get() = published.maxOf { it.sizeBytes }

    /** Total bytes of every current download, for "Download all". */
    val totalAvailableBytes: Long get() = available.sumOf { it.sizeBytes }

    /** "105.7 MB" - the figure shown before a download. */
    fun sizeLabel(bytes: Long): String = when {
        bytes >= 1_000_000_000L -> String.format(java.util.Locale.US, "%.2f GB", bytes / 1e9)
        bytes >= 1_000_000L -> String.format(java.util.Locale.US, "%.1f MB", bytes / 1e6)
        bytes >= 1_000L -> String.format(java.util.Locale.US, "%.0f KB", bytes / 1e3)
        else -> "$bytes B"
    }

    /** "2026-12-28" from "20261228". */
    fun versionLabel(versionDate: String): String =
        if (versionDate.length == 8) {
            "${versionDate.substring(0, 4)}-${versionDate.substring(4, 6)}-${versionDate.substring(6, 8)}"
        } else {
            versionDate
        }
}
