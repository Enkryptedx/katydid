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

    /** Bluetooth SIG company IDs: vuzix. */
    val SIG_VUZIX: Map<Int, String> = mapOf(
        0x060C to "Vuzix Corporation",
    )

    /** Bluetooth SIG company IDs: zebra. */
    val SIG_ZEBRA: Map<Int, String> = mapOf(
        0x01F1 to "Zebra Technologies Corporation",
    )

    /** IEEE OUI prefixes: axon (Axon Enterprise, Inc.). */
    val OUI_AXON: Set<String> = setOf(
        "0025DF",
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

    /** IEEE OUI prefixes: harris (Harris Corporation). */
    val OUI_HARRIS: Set<String> = setOf(
        "0000C3", "0006EC", "0017F3",
    )

    /** IEEE OUI prefixes: home_camera (Amcrest Technologies, Ring LLC, Tuya Smart Inc., Wyze Labs Inc). */
    val OUI_HOME_CAMERA: Set<String> = setOf(
        "00337A", "00651E", "00B463", "105A17", "10D561", "1869D8",
        "187F88", "18DE50", "1C90FF", "20F1B2", "242BD6", "2C1DBB",
        "2CAA8E", "2CB471", "30487D", "343EA4", "381F8D", "382CE5",
        "38A5C9", "3C0B59", "4CA919", "508A06", "508BB9", "50E467",
        "54E019", "5C475E", "649A63", "68572D", "708976", "7C78B2",
        "7CF666", "80482C", "80647C", "84E342", "90486C", "9C7613",
        "9C8ECD", "A06032", "A09208", "A88055", "A8AB18", "A8DDBC",
        "AC9FC3", "ACF878", "B8060D", "BC351E", "C0F853", "C482E1",
        "C4DBAD", "CC3BFB", "CC8CBF", "D032E7", "D03F27", "D082E8",
        "D082EB", "D4A651", "D81F12", "D8C80C", "D8D668", "D8FC92",
        "E4AEE4", "F0C88B", "F8172D", "FC3CD7", "FC671F",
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

}
