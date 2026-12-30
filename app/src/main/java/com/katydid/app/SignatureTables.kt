package com.katydid.app

/**
 * Vendor identifier tables for the signature library.
 *
 * GENERATED DATA, not hand-recalled. Regenerate with
 * `tools/build-signature-tables/build_signature_tables.py`; do not edit by hand.
 *
 * Sources, both public primary registries:
 *
 * - Bluetooth SIG company identifiers (assigned_numbers), cross-checked against
 *   the Nordic Semiconductor mirror of the same list.
 * - IEEE MA-L registry (standards-oui.ieee.org/oui/oui.csv).
 *
 * Nothing here is derived from any GPL-licensed project; Katydid is Apache-2.0.
 *
 * A company ID names who REGISTERED the identifier and an OUI names who MADE
 * THE RADIO. Neither names the product and neither says what a unit is doing,
 * which is why every consumer of these tables attaches a confidence tier.
 */
internal object SignatureTables {

    /** Bluetooth SIG company IDs: axon. */
    val SIG_AXON: Map<Int, String> = mapOf(
        0x034D to "TASER International, Inc.",
    )

    /** Bluetooth SIG company IDs: brother. */
    val SIG_BROTHER: Map<Int, String> = mapOf(
        0x0755 to "Brother Industries, Ltd",
    )

    /** Bluetooth SIG company IDs: home_camera. */
    val SIG_HOME_CAMERA: Map<Int, String> = mapOf(
        0x07D0 to "Hangzhou Tuya Information  Technology Co., Ltd",
        0x0870 to "Wyze Labs, Inc",
    )

    /** Bluetooth SIG company IDs: meta. */
    val SIG_META: Map<Int, String> = mapOf(
        0x01AB to "Meta Platforms, Inc.",
        0x058E to "Meta Platforms Technologies, LLC",
    )

    /** Bluetooth SIG company IDs: motorola_solutions. */
    val SIG_MOTOROLA_SOLUTIONS: Map<Int, String> = mapOf(
        0x04EC to "Motorola Solutions",
    )

    /** Bluetooth SIG company IDs: snap. */
    val SIG_SNAP: Map<Int, String> = mapOf(
        0x03C2 to "Snapchat Inc",
    )

    /** Bluetooth SIG company IDs: tait. */
    val SIG_TAIT: Map<Int, String> = mapOf(
        0x088F to "Tait International Limited",
    )

    /** Bluetooth SIG company IDs: vuzix. */
    val SIG_VUZIX: Map<Int, String> = mapOf(
        0x060C to "Vuzix Corporation",
    )

    /** Bluetooth SIG company IDs: yardarm. */
    val SIG_YARDARM: Map<Int, String> = mapOf(
        0x025F to "Yardarm Technologies",
    )

    /** Bluetooth SIG company IDs: zebra. */
    val SIG_ZEBRA: Map<Int, String> = mapOf(
        0x01F1 to "Zebra Technologies Corporation",
    )

    /** IEEE OUI prefixes: applied_concepts (Applied Concepts, Inc.). */
    val OUI_APPLIED_CONCEPTS: Set<String> = setOf(
        "1C8259D",
    )

    /** IEEE OUI prefixes: axon (Axon Enterprise, Inc.). */
    val OUI_AXON: Set<String> = setOf(
        "0025DF",
    )

    /** IEEE OUI prefixes: bk_technologies (BK Technologies.com). */
    val OUI_BK_TECHNOLOGIES: Set<String> = setOf(
        "00E1F8",
    )

    /** IEEE OUI prefixes: bodycam_other (Digital Ally, Inc., WatchGuard Video). */
    val OUI_BODYCAM_OTHER: Set<String> = setOf(
        "001D96", "0023BD",
    )

    /** IEEE OUI prefixes: brother (Brother Industries, LTD., Brother industries, LTD.). */
    val OUI_BROTHER: Set<String> = setOf(
        "001BA9", "008077", "30055C", "3C2AF4", "94DDF8", "B07C8E",
        "B42200",
    )

    /** IEEE OUI prefixes: cradlepoint (CradlePoint, Inc). */
    val OUI_CRADLEPOINT: Set<String> = setOf(
        "003044", "00E01C",
    )

    /** IEEE OUI prefixes: crossmatch (Cross Match Technologies Inc, Crossmatch Technologies/HID Global). */
    val OUI_CROSSMATCH: Set<String> = setOf(
        "000633", "0017C6", "00308E",
    )

    /** IEEE OUI prefixes: decatur (Decatur Electronics). */
    val OUI_DECATUR: Set<String> = setOf(
        "6C1811",
    )

    /** IEEE OUI prefixes: ef_johnson (E.F. Johnson). */
    val OUI_EF_JOHNSON: Set<String> = setOf(
        "0008B8",
    )

    /** IEEE OUI prefixes: flock_safety (Flock Safety). */
    val OUI_FLOCK_SAFETY: Set<String> = setOf(
        "B41E52",
    )

    /** IEEE OUI prefixes: genetec (Genetec Inc.). */
    val OUI_GENETEC: Set<String> = setOf(
        "00BF15", "0CBF15",
    )

    /** IEEE OUI prefixes: harris (Harris Corporation). */
    val OUI_HARRIS: Set<String> = setOf(
        "0000C3", "0006EC", "0017F3",
    )

    /** IEEE OUI prefixes: home_camera (Amcrest Technologies, Ring LLC, Tuya Smart Inc., Wyze Labs Inc). */
    val OUI_HOME_CAMERA: Set<String> = setOf(
        "00337A", "00651E", "00B463", "105A17", "10D561", "1869D8",
        "187F88", "18DE50", "1C90FF", "20F1B2", "242BD6", "2C1DBB",
        "2CAA8E", "2CB471", "30487D", "343EA4", "3446632", "381F8D",
        "382CE5", "38A5C9", "3C0B59", "4CA919", "508A06", "508BB9",
        "50E467", "54E019", "5C475E", "649A63", "68572D", "708976",
        "7C78B2", "7CF666", "80482C", "80647C", "84E342", "90486C",
        "9C7613", "9C8ECD", "A06032", "A09208", "A4DA222", "A88055",
        "A8AB18", "A8DDBC", "AC9FC3", "ACF878", "B8060D", "BC351E",
        "C0F853", "C482E1", "C4DBAD", "CC3BFB", "CC8CBF", "D032E7",
        "D03F27", "D082E8", "D082EB", "D4A651", "D81F12", "D8C80C",
        "D8D668", "D8FC92", "E4AEE4", "F0C88B", "F8172D", "FC3CD7",
        "FC671F",
    )

    /** IEEE OUI prefixes: icop (ICOP Digital). */
    val OUI_ICOP: Set<String> = setOf(
        "001BBE",
    )

    /** IEEE OUI prefixes: ipro (i-PRO Co., Ltd.). */
    val OUI_IPRO: Set<String> = setOf(
        "D42DC5",
    )

    /** IEEE OUI prefixes: kustom_signals (KUSTOM SIGNALS INC). */
    val OUI_KUSTOM_SIGNALS: Set<String> = setOf(
        "58E876C",
    )

    /** IEEE OUI prefixes: l3_mobilevision (L-3 Communications Mobile-Vision, Inc.). */
    val OUI_L3_MOBILEVISION: Set<String> = setOf(
        "3873EA0",
    )

    /** IEEE OUI prefixes: lvt (LVT). */
    val OUI_LVT: Set<String> = setOf(
        "5C6CBB5",
    )

    /** IEEE OUI prefixes: meta (Meta Platforms, Inc.). */
    val OUI_META: Set<String> = setOf(
        "480560", "509903", "78C4FA", "80F3EF", "8457F7", "882508",
        "94F929", "B417A8", "C0DD8A", "CCA174", "D0B3C2", "D4D659",
        "F44E35",
    )

    /** IEEE OUI prefixes: motorola_solutions (MOTOROLA SOLUTIONS MALAYSIA SDN. BHD., Motorola Solutions Inc.). */
    val OUI_MOTOROLA_SOLUTIONS: Set<String> = setOf(
        "00047D", "001885", "001F92", "10746F", "4CCC34", "9C862B",
        "B8E28C",
    )

    /** IEEE OUI prefixes: neology (Neology). */
    val OUI_NEOLOGY: Set<String> = setOf(
        "00173D",
    )

    /** IEEE OUI prefixes: peplink (Peplink International Ltd.). */
    val OUI_PEPLINK: Set<String> = setOf(
        "00116E", "1056CA", "6CA3D3", "D413F8",
    )

    /** IEEE OUI prefixes: pepwave (PePWave Ltd, Pepwave Limited). */
    val OUI_PEPWAVE: Set<String> = setOf(
        "001ADD", "A8C0EA",
    )

    /** IEEE OUI prefixes: pro_vision (PRO-VISION, Inc.). */
    val OUI_PRO_VISION: Set<String> = setOf(
        "9C83BF",
    )

    /** IEEE OUI prefixes: safety_vision (Safety Vision, LLC). */
    val OUI_SAFETY_VISION: Set<String> = setOf(
        "0022AF", "E41E0AB",
    )

    /** IEEE OUI prefixes: selex_es (Selex ES Inc.). */
    val OUI_SELEX_ES: Set<String> = setOf(
        "70B3D5521", "70B3D5F5E",
    )

    /** IEEE OUI prefixes: shotspotter (ShotSpotter, Inc.). */
    val OUI_SHOTSPOTTER: Set<String> = setOf(
        "D411D6",
    )

    /** IEEE OUI prefixes: sierra_wireless (Sierra Wireless, ULC). */
    val OUI_SIERRA_WIRELESS: Set<String> = setOf(
        "00A0D5", "28A331", "50139D", "64CE6E", "84DB2F", "CC934A",
    )

    /** IEEE OUI prefixes: skydio (Skydio Inc.). */
    val OUI_SKYDIO: Set<String> = setOf(
        "381D14",
    )

    /** IEEE OUI prefixes: tait (TAIT Global LLC, Tait Electronics). */
    val OUI_TAIT: Set<String> = setOf(
        "000DCA", "8C1F64A78",
    )

    /** IEEE OUI prefixes: utility_bodycam (Utility, Inc). */
    val OUI_UTILITY_BODYCAM: Set<String> = setOf(
        "0009BC", "0016ED",
    )

    /** IEEE OUI prefixes: vievu (VIEVU). */
    val OUI_VIEVU: Set<String> = setOf(
        "FC019E",
    )

    /** IEEE OUI prefixes: vuzix (Vuzix / Lenovo, Vuzix Corporation). */
    val OUI_VUZIX: Set<String> = setOf(
        "6099D1", "98DA92",
    )

    /** IEEE OUI prefixes: zebra (Zebra Technologies Corp., Zebra Technologies Inc, Zebra Technologies Inc.). */
    val OUI_ZEBRA: Set<String> = setOf(
        "000512", "00074D", "001570", "002368", "00A0F8", "4083DE",
        "488EB7", "609532", "7493A4", "78B8D6", "84248D", "88BCAC",
        "9075DE", "94FB29", "C47DCC", "C81CFE", "FC597A",
    )


    /**
     * The 24-bit blocks that hold MA-M (28-bit) or MA-S (36-bit) assignments.
     *
     * A company owning one of those smaller blocks does NOT own the 24 bits
     * above it. 70:B3:D5 covers over four thousand unrelated firms and the
     * MA-L registry calls it only IEEE Registration Authority, so naming a
     * maker from six digits here would be a guess dressed as a fact. Matching
     * refuses these prefixes and falls back to the longer assignment or to
     * nothing at all.
     */
    val CONTAINER_PREFIXES: Set<String> = setOf(
        "001BC5", "0055DA", "006967", "006A5E", "008DF4", "041119", "04585D", "04714B",
        "047B43", "04A16F", "04C3E6", "04C98B", "04D16E", "04ECA9", "04EEE8", "082532",
        "0826AE", "083C03", "086332", "08DA33", "08ED02", "08F80D", "0C0EC1", "0C45C6",
        "0C47A9", "0C5CB5", "0C73EB", "0C7FED", "0C8629", "0CBFB4", "0CCC47", "0CEFAF",
        "0CFE5D", "100648", "100723", "1054D2", "1063A3", "10DCB6", "141FBA", "144FD7",
        "14AE85", "1845B3", "186696", "1874E2", "189BA5", "18A59C", "18C3E4", "18C3F4",
        "18D793", "18FDCB", "1C21D1", "1C5974", "1C8259", "1C8774", "1C8776", "1C8779",
        "1C8879", "1CA0D3", "1CA0EF", "1CAE3E", "1CC0E1", "1CCAE3", "1CFD08", "200A0D",
        "202BDA", "208593", "20B37F", "20CE2A", "241510", "244E7B", "245DFC", "248625",
        "24A10D", "24A3F0", "282C02", "283613", "283638", "28B77C", "28F537", "28F8C6",
        "28FD80", "2C16BD", "2C265F", "2C279E", "2C4835", "2C691D", "2C6A6F", "2C7AF4",
        "2CC44F", "2CD141", "3009F9", "300A60", "301F9A", "303D51", "3043D7", "304950",
        "30BB28", "34008A", "34049E", "34298F", "344663", "34B5F3", "34C8D6", "34D0B8",
        "34D7F5", "34E1D1", "380525", "381F26", "383A21", "3873EA", "38A8CD", "38B14E",
        "38B19E", "38B8EB", "38F7CD", "38FDFE", "3C24F0", "3C39E7", "3C427E", "3C6A2C",
        "3CDC03", "3CFAD3", "401175", "402C76", "4048FD", "40A36B", "40ED98", "40F385",
        "440377", "446FD8", "44754C", "44A92C", "44D5F2", "4808EB", "480BB2", "485E0E",
        "4865EE", "48DA35", "48E663", "48E6C6", "4C4BF9", "4C65A8", "4C6E44", "4C74A7",
        "4C81BE", "4C917A", "4C93A6", "4CBC98", "4CE173", "4CEA41", "500B91", "501911",
        "50482C", "506255", "50A030", "50A4D0", "50DE19", "50FACB", "50FF99", "54083B",
        "5491AF", "549A11", "54A493", "58208A", "5823BC", "5847CA", "584849", "587607",
        "5895D8", "58AD08", "58C41E", "58E876", "58FCDB", "5C5A4C", "5C5C75", "5C6AEC",
        "5C6CBB", "5C857E", "5C87D8", "5CAB22", "5CF286", "5CF838", "601592", "60159F",
        "6095CE", "60A434", "60D7E3", "643139", "6433B5", "646266", "64FB81", "687912",
        "6891D0", "68DA73", "6C1524", "6C27C8", "6C2ADF", "6C4780", "6C5C3D", "6C9308",
        "6CDFFB", "700692", "7050E7", "705A6F", "706979", "70886B", "70B3D5", "70F8E7",
        "7419F8", "741AE0", "742584", "743336", "74546A", "745BC5", "74A235", "74E14A",
        "74F8DB", "781305", "78392D", "785EE8", "787264", "787835", "78C2C0", "78CA83",
        "78D4F1", "78D800", "78E996", "7C45F9", "7C477C", "7C70BC", "7C8334", "7CBACC",
        "7CBC84", "7CCBE2", "7CE4A1", "8002F4", "800A80", "801D0D", "807786", "807B85",
        "80A579", "80E4DA", "8411C2", "8439BE", "8489EC", "848BCD", "84B386", "84E0F4",
        "883CC5", "885D90", "885FE8", "88A6EF", "88A9A7", "88C9B3", "8C147D", "8C192D",
        "8C1CDA", "8C1F64", "8C476E", "8C5109", "8C5570", "8C593C", "8C5DB2", "8CA682",
        "8CAE49", "8CC8F4", "901564", "904E91", "9088A9", "90A9F7", "90C682", "90E2FC",
        "90F421", "9405BB", "943EFD", "94C9B7", "94CC04", "94FBA7", "9802D8", "980637",
        "982782", "986D35", "986EE8", "9880BB", "988FE0", "98AAFC", "98F9C7", "98FC84",
        "9C431E", "9C69B4", "9CE450", "9CE549", "9CF6DD", "A0024A", "A019B2", "A0224E",
        "A02490", "A02833", "A03E6B", "A0BB3E", "A0C5F2", "A41163", "A43BFA", "A44F29",
        "A44F3E", "A453EE", "A4580F", "A459D3", "A4DA22", "A4ED43", "A83FA1", "A85B36",
        "AC1DDF", "AC64DD", "AC86D1", "ACEF92", "B01F81", "B0475E", "B0B353", "B0C593",
        "B0C5CA", "B0CCCE", "B0FD0B", "B0FF72", "B437D1", "B44BD6", "B44D43", "B4A2EB",
        "B4ABF3", "B4DF43", "B84C87", "B8D812", "B8F453", "BC3198", "BC3400", "BC6641",
        "BC9740", "BCDFE1", "C022F1", "C0482F", "C0619A", "C08359", "C09BF4", "C0D391",
        "C0EAC3", "C0FBF9", "C47C8D", "C48272", "C48372", "C4954D", "C49894", "C4A10E",
        "C4A559", "C4CC37", "C4FF84", "C4FFBC", "C82C2B", "C85CE2", "C86314", "C86BBC",
        "C88ED1", "C898DB", "C8F10A", "C8F5D6", "C8FFBF", "CC1BE0", "CC2237", "CC3953",
        "CC4F5C", "CC827B", "CCC261", "CCD31E", "CCD39D", "CCE7DE", "CCF722", "D01411",
        "D015BB", "D016F0", "D02212", "D05F64", "D07650", "D09395", "D09686", "D09FD9",
        "D0A011", "D0AA5F", "D0C857", "D0D94F", "D0DA24", "D42000", "D425CC", "D46137",
        "D47C44", "D4A0FB", "D4BABA", "D8860B", "DC3643", "DC3918", "DC4427", "DC4A9E",
        "DC76C3", "DCE533", "E0233B", "E0382D", "E03C1C", "E05A9F", "E0B6F5", "E41E0A",
        "E44CC7", "E4956E", "E81863", "E86CC7", "E87829", "E8B470", "E8F6D7", "E8FF1E",
        "EC5BCD", "EC74CD", "EC9A0C", "EC9F0D", "ECA7B1", "ECBA34", "F01204", "F0221D",
        "F023B9", "F02A2B", "F040AF", "F041C8", "F0ACD7", "F0D7AF", "F40E11", "F41A79",
        "F42055", "F43AFA", "F469D5", "F4700C", "F490CB", "F4979D", "F4A454", "F80278",
        "F81D78", "F82BE6", "F87528", "F87A39", "F88A3C", "F8B568", "F8C9D6", "FC6179",
        "FCA2DF", "FCA47A", "FCCD2F", "FCD2B6", "FCE498",
    )
}
