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
            code = "AL",
            name = "Alabama",
            versionDate = BUILD_DATE,
            sizeBytes = 145_204_437L,
            url = url("AL"),
            sha256 = "913ee30bccc856b61c8039fe9ec867b2db4b62a2c76d7dece5ec46acc34fec0c",
        ),
        StateMapEntry(
            code = "AK",
            name = "Alaska",
            versionDate = BUILD_DATE,
            sizeBytes = 374_684_722L,
            url = url("AK"),
            sha256 = "83acf4f1491a90331ea12c7e382a627944a05cbce56d6ab3ab50908f60bb2061",
        ),
        StateMapEntry(
            code = "AZ",
            name = "Arizona",
            versionDate = BUILD_DATE,
            sizeBytes = 215_236_587L,
            url = url("AZ"),
            sha256 = "fefb10f5909b954aa4f5a84e0fbeaa2573b46afa834aa5a299c89f1276e1fb76",
        ),
        StateMapEntry(
            code = "AR",
            name = "Arkansas",
            versionDate = BUILD_DATE,
            sizeBytes = 91_545_683L,
            url = url("AR"),
            sha256 = "a57453251a85c8ef03a2a7bb43d8acff5a668b78d365eb921d2c6c81c40f0702",
        ),
        StateMapEntry(
            code = "CA",
            name = "California",
            versionDate = BUILD_DATE,
            sizeBytes = 522_787_993L,
            url = url("CA"),
            sha256 = "a3e4c15ff517f24101f0eac33adb525e1290ecc8e7de8c048b4b11cfe01652f9",
        ),
        StateMapEntry(
            code = "CO",
            name = "Colorado",
            versionDate = BUILD_DATE,
            sizeBytes = 252_524_506L,
            url = url("CO"),
            sha256 = "10f8b8a1a8383e30c6a3e2be19898a3dfed42c519dfe755e8a1d0b869a980e55",
        ),
        StateMapEntry(
            code = "CT",
            name = "Connecticut",
            versionDate = BUILD_DATE,
            sizeBytes = 69_940_443L,
            url = url("CT"),
            sha256 = "c0bab90331c5ff1755f7eb2a563a64d8eeb1920a6599b0943b7f3884557c1060",
        ),
        StateMapEntry(
            code = "DE",
            name = "Delaware",
            versionDate = BUILD_DATE,
            sizeBytes = 18_332_269L,
            url = url("DE"),
            sha256 = "59be21a0ebe9948de746feae76f56f3f3c563ee5f0a413960423fccf68108afc",
        ),
        StateMapEntry(
            code = "DC",
            name = "District of Columbia",
            versionDate = BUILD_DATE,
            sizeBytes = 7_289_179L,
            url = url("DC"),
            sha256 = "c4920d3fb824d395c18adb8d50eb9a870891a9408e710c92c4602117dac81e65",
        ),
        StateMapEntry(
            code = "FL",
            name = "Florida",
            versionDate = BUILD_DATE,
            sizeBytes = 599_294_330L,
            url = url("FL"),
            sha256 = "11d79fba516648c9eb7ec603d748840fc7fe345168b235364a426b049eb09a5c",
        ),
        StateMapEntry(
            code = "GA",
            name = "Georgia",
            versionDate = BUILD_DATE,
            sizeBytes = 199_284_983L,
            url = url("GA"),
            sha256 = "c09c985071c0897aff950f3c6d34c476a69c68fff7275cb4021aaff6b308e44c",
        ),
        StateMapEntry(
            code = "HI",
            name = "Hawaii",
            versionDate = BUILD_DATE,
            sizeBytes = 15_088_078L,
            url = url("HI"),
            sha256 = "c97a0faf95ed2e76f4cdddea62f96adb23ce06d6366e4a241c487fb7c3877a84",
        ),
        StateMapEntry(
            code = "ID",
            name = "Idaho",
            versionDate = BUILD_DATE,
            sizeBytes = 125_148_389L,
            url = url("ID"),
            sha256 = "808bbe6654699c7a04f0a4e94abe6cc9422f020ecbcf2111a418eeab761ab51e",
        ),
        StateMapEntry(
            code = "IL",
            name = "Illinois",
            versionDate = BUILD_DATE,
            sizeBytes = 222_093_317L,
            url = url("IL"),
            sha256 = "c9a6890138a34ed73d8390649804b52e7d9cba5d6bfb8da632eddbbc93e2ce3c",
        ),
        StateMapEntry(
            code = "IN",
            name = "Indiana",
            versionDate = BUILD_DATE,
            sizeBytes = 137_703_050L,
            url = url("IN"),
            sha256 = "d418f07f1d8d79a7553c581f08a62d0d1d5d3e18f5979bdf8cbb346041513119",
        ),
        StateMapEntry(
            code = "IA",
            name = "Iowa",
            versionDate = BUILD_DATE,
            sizeBytes = 114_287_999L,
            url = url("IA"),
            sha256 = "b565101b8159d59dbe0295106eab6372c9e8244d7a3b49c77819df089591d780",
        ),
        StateMapEntry(
            code = "KS",
            name = "Kansas",
            versionDate = BUILD_DATE,
            sizeBytes = 124_137_481L,
            url = url("KS"),
            sha256 = "b15994ba570a3d394eb86af9bae4603aaae8710feb2ae74bc5c34f51b87eed07",
        ),
        StateMapEntry(
            code = "KY",
            name = "Kentucky",
            versionDate = BUILD_DATE,
            sizeBytes = 105_729_755L,
            url = url("KY"),
            sha256 = "4809fee4ab892f2ba77251f7126fb995f0cce63aa0f5bdfe115b03e52cb4fcff",
        ),
        StateMapEntry(
            code = "LA",
            name = "Louisiana",
            versionDate = BUILD_DATE,
            sizeBytes = 110_028_515L,
            url = url("LA"),
            sha256 = "bddc69b4c7ad612c5a8078bae3570d72b3fa5eeb74e01baf105a2e2558b38ad2",
        ),
        StateMapEntry(
            code = "ME",
            name = "Maine",
            versionDate = BUILD_DATE,
            sizeBytes = 93_252_107L,
            url = url("ME"),
            sha256 = "a517f8e2898e3954c4eb72806edbdd931b5326f99f61d62fb565d1c9c0d2f7f0",
        ),
        StateMapEntry(
            code = "MD",
            name = "Maryland",
            versionDate = BUILD_DATE,
            sizeBytes = 110_272_862L,
            url = url("MD"),
            sha256 = "034e7a5ff38dfa211ebd3675c559cf7bff80d01396e6f81e32aae6a672a07d3b",
        ),
        StateMapEntry(
            code = "MA",
            name = "Massachusetts",
            versionDate = BUILD_DATE,
            sizeBytes = 118_967_389L,
            url = url("MA"),
            sha256 = "ffd62afacf965e8f9c364f3eb5045f2bd3a846f27b790f198018503561adebd8",
        ),
        StateMapEntry(
            code = "MI",
            name = "Michigan",
            versionDate = BUILD_DATE,
            sizeBytes = 230_289_871L,
            url = url("MI"),
            sha256 = "400f418521f4ca5c34b13dea6185d1245db774bb5e9cdd68208aa4716cdcca90",
        ),
        StateMapEntry(
            code = "MN",
            name = "Minnesota",
            versionDate = BUILD_DATE,
            sizeBytes = 245_471_136L,
            url = url("MN"),
            sha256 = "d12f56a88f26fba308c223fccc6be809186b28f524e9a58ed2db105ecb840e1d",
        ),
        StateMapEntry(
            code = "MS",
            name = "Mississippi",
            versionDate = BUILD_DATE,
            sizeBytes = 70_562_137L,
            url = url("MS"),
            sha256 = "44c745940398e561deaa6715db005178bf50bdd837a61133cf0a881f3feee6a2",
        ),
        StateMapEntry(
            code = "MO",
            name = "Missouri",
            versionDate = BUILD_DATE,
            sizeBytes = 175_175_935L,
            url = url("MO"),
            sha256 = "c9ca61299ba009b9d18819e5c31ac09582e2843d8d6b24c6d9a17cd16e2fc400",
        ),
        StateMapEntry(
            code = "MT",
            name = "Montana",
            versionDate = BUILD_DATE,
            sizeBytes = 142_674_911L,
            url = url("MT"),
            sha256 = "a83932abc5893987095f09a16cb59810144040c69f4034458e30bf634b9b68a6",
        ),
        StateMapEntry(
            code = "NE",
            name = "Nebraska",
            versionDate = BUILD_DATE,
            sizeBytes = 91_898_616L,
            url = url("NE"),
            sha256 = "b747824e0f24add0c792f5434154285eb2b2efb297649978adefe597273d9ef6",
        ),
        StateMapEntry(
            code = "NV",
            name = "Nevada",
            versionDate = BUILD_DATE,
            sizeBytes = 104_058_525L,
            url = url("NV"),
            sha256 = "268f8ad28fa0d0efaf7d820c92317809be3c68c60731d854bb143cb5a231bd25",
        ),
        StateMapEntry(
            code = "NH",
            name = "New Hampshire",
            versionDate = BUILD_DATE,
            sizeBytes = 54_866_028L,
            url = url("NH"),
            sha256 = "a8874be484dadfe2203b80a1a946781c0a8c8cba94a4cf7aa52cd9b9ec71dd0e",
        ),
        StateMapEntry(
            code = "NJ",
            name = "New Jersey",
            versionDate = BUILD_DATE,
            sizeBytes = 106_728_168L,
            url = url("NJ"),
            sha256 = "8f6f9a7fd3af8a70087dc6cae254fe45bd95a75d97c15554dc742cc5ce958917",
        ),
        StateMapEntry(
            code = "NM",
            name = "New Mexico",
            versionDate = BUILD_DATE,
            sizeBytes = 121_191_050L,
            url = url("NM"),
            sha256 = "f9f995f745aeddd9e4ebb80a050a38bfbcea1993cf6b7bab729b3d8e73d1c182",
        ),
        StateMapEntry(
            code = "NY",
            name = "New York",
            versionDate = BUILD_DATE,
            sizeBytes = 219_732_901L,
            url = url("NY"),
            sha256 = "7b5fff2d09ddb722c764832681f6122b41cddb40f60e7dc43d24223337d47281",
        ),
        StateMapEntry(
            code = "NC",
            name = "North Carolina",
            versionDate = BUILD_DATE,
            sizeBytes = 235_665_130L,
            url = url("NC"),
            sha256 = "605c24dd82587feb8c07872c1274a17f565bec9a852dc9246251c598ec640853",
        ),
        StateMapEntry(
            code = "ND",
            name = "North Dakota",
            versionDate = BUILD_DATE,
            sizeBytes = 94_694_082L,
            url = url("ND"),
            sha256 = "9b1b4f97772b473673cd2aaec9d8a29230493ca427c2685f14c8f01418ffa305",
        ),
        StateMapEntry(
            code = "OH",
            name = "Ohio",
            versionDate = BUILD_DATE,
            sizeBytes = 245_845_882L,
            url = url("OH"),
            sha256 = "c7f710ca65d15ac6e1e991a263ab9e537349a2461f6ee87409f693142704f6b6",
        ),
        StateMapEntry(
            code = "OK",
            name = "Oklahoma",
            versionDate = BUILD_DATE,
            sizeBytes = 110_110_571L,
            url = url("OK"),
            sha256 = "986361e98dd68745c97f0c4d396d9d0d35bf37c362e50169bdb59bb05cc8c322",
        ),
        StateMapEntry(
            code = "OR",
            name = "Oregon",
            versionDate = BUILD_DATE,
            sizeBytes = 195_255_484L,
            url = url("OR"),
            sha256 = "071130ec39055f8c30f31756c5271421c1a55ce78ac5eb030197c7d6c50f77f5",
        ),
        StateMapEntry(
            code = "PA",
            name = "Pennsylvania",
            versionDate = BUILD_DATE,
            sizeBytes = 235_508_077L,
            url = url("PA"),
            sha256 = "f417e6c18093fac10465a4b1ca8c57c7fad68830eb3375e05b8ae3b280c99168",
        ),
        StateMapEntry(
            code = "RI",
            name = "Rhode Island",
            versionDate = BUILD_DATE,
            sizeBytes = 34_263_575L,
            url = url("RI"),
            sha256 = "8824ec10d5abf54ca8c84846c3967101001f459f14aae37609f4e6615b955380",
        ),
        StateMapEntry(
            code = "SC",
            name = "South Carolina",
            versionDate = BUILD_DATE,
            sizeBytes = 121_948_368L,
            url = url("SC"),
            sha256 = "0416467e447abc10d932ffb50bc4d089afb4381bbfce6444f236a54b7ed40bcb",
        ),
        StateMapEntry(
            code = "SD",
            name = "South Dakota",
            versionDate = BUILD_DATE,
            sizeBytes = 66_684_063L,
            url = url("SD"),
            sha256 = "3b8cb336516c8da6e56cc9e0a8d545601b47386e909bdfd841aab67f5ff700d0",
        ),
        StateMapEntry(
            code = "TN",
            name = "Tennessee",
            versionDate = BUILD_DATE,
            sizeBytes = 130_120_022L,
            url = url("TN"),
            sha256 = "7c83f7bfaa53e3b7e6d202e38cb84c4f171ed9bf0dae53a44a0708a8b1eb2f2d",
        ),
        StateMapEntry(
            code = "TX",
            name = "Texas",
            versionDate = BUILD_DATE,
            sizeBytes = 437_942_977L,
            url = url("TX"),
            sha256 = "d4373ff2617e60de35001e46a45fa4b6949f99367d496aa481e715e27e3d38e1",
        ),
        StateMapEntry(
            code = "UT",
            name = "Utah",
            versionDate = BUILD_DATE,
            sizeBytes = 134_001_328L,
            url = url("UT"),
            sha256 = "442a16bd65d76aedfe63d6e865b5af40f71efd8c74f2b0477a353a21fe967297",
        ),
        StateMapEntry(
            code = "VT",
            name = "Vermont",
            versionDate = BUILD_DATE,
            sizeBytes = 40_180_454L,
            url = url("VT"),
            sha256 = "049cbbc342780c26a0cf50b5fa84e94aa1a0146822f6cc37e6d175a3eeb35902",
        ),
        StateMapEntry(
            code = "VA",
            name = "Virginia",
            versionDate = BUILD_DATE,
            sizeBytes = 220_776_553L,
            url = url("VA"),
            sha256 = "ed9b44f9f2e85c88cd731a39dc15cba1925fa598a57adf0b0cb29cc273230f52",
        ),
        StateMapEntry(
            code = "WA",
            name = "Washington",
            versionDate = BUILD_DATE,
            sizeBytes = 247_038_203L,
            url = url("WA"),
            sha256 = "a25e715d30ef3a6d244564069ad6cb9539c7b5412a8ce4f5049da100f1cbfc26",
        ),
        StateMapEntry(
            code = "WV",
            name = "West Virginia",
            versionDate = BUILD_DATE,
            sizeBytes = 133_960_885L,
            url = url("WV"),
            sha256 = "28535676a75a0e341b1cc055ac2c29d4a4a51890a2db50961d35b466e750b9a4",
        ),
        StateMapEntry(
            code = "WI",
            name = "Wisconsin",
            versionDate = BUILD_DATE,
            sizeBytes = 224_426_866L,
            url = url("WI"),
            sha256 = "a3f179c4df0081c816ab1107f388808e0147bcb90b0badbbcda8f1762b1ae04a",
        ),
        StateMapEntry(
            code = "WY",
            name = "Wyoming",
            versionDate = BUILD_DATE,
            sizeBytes = 122_536_117L,
            url = url("WY"),
            sha256 = "5672ffa6bc92a34931d2e69482cc7b349db4406d2046f3852fc89679b3326f79",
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
