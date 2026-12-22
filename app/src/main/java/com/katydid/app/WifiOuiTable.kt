package com.katydid.app

/**
 * WiFi OUI table: MAC address prefixes assigned to camera and smart-home
 * vendors.
 *
 * GENERATED DATA, not hand-recalled. Every prefix below was extracted from the
 * public IEEE MA-L registry (https://standards-oui.ieee.org/oui/oui.csv) by
 * matching the registered organisation name, on 2026-12-21.
 * Regenerate by re-running that match; do not edit prefixes by hand.
 *
 * An OUI identifies who *made the radio*, which is strong evidence but not
 * proof: vendors reuse prefixes across unrelated product lines, cheap cameras
 * ship with white-label modules (Tuya especially), and a prefix says nothing
 * about whether a given unit is recording. Every match surfaces in the UI as
 * "possible", never as a confirmed camera.
 *
 * Randomised/locally-administered BSSIDs will not match anything here. That is
 * a known blind spot, not a bug.
 *
 * Total prefixes: 220
 */
internal object WifiOuiTable {

    /** Vendor label -> comma-separated 24-bit OUI prefixes, uppercase hex. */
    private val RAW: Map<String, String> = mapOf(
        "Hikvision" to
            "00BC99,040312,04EECD,083BC1,085411,08A189,08CC81,0C75D2,1012FB,1868CB,188025,240F9B,2428FD,2432AE,244845,24B105,2857BE,2CA59C,340962,3C1BF8,40ACBF,40B570,4419B6,4447CC,44A642,48785B,4C1F86,4C62DF,4CBD8F,4CF5DC,50E538,548C81,54C415,5803FB,5850ED,5C345B,64DB8B,686DBC,743FC2,80489F,807C62,80BEAF,80F5AE,849459,849A40,88DE39,8C22D2,8CE748,94E1AC,988B0A,989DE5,98DF82,98F112,A0FF0C,A41437,A42902,A44BD9,A4A459,A4D5C2,ACB92F,ACCB51,B0FF0D,B4717E,B4A382,BC2978,BC5E33,BC9B5E,BCAD28,BCBAC2,C0517E,C056E3,C06DED,C42F90,C8A702,CC13F3,D4E853,DC07F8,DCD26A,E0BAAD,E0CA3C,E0DF13,E4D58B,E8A0ED,ECA971,ECC89C,F84DFC,FC9FFD",
        "EZVIZ" to
            "0853B1,0CA64C,20BBBC,34C6DD,38F25D,54D60D,588FCF,64244D,64F2FB,78A6A0,78C1AE,94EC13,AC1C26,EC97E0,F47018,FC2422",
        "Dahua" to
            "08EDED,14A78B,202C05,24526A,30DDAA,38AF29,3CE36B,3CEF8C,401233,407AA4,4C11BF,4C99E8,5CF51A,64FD29,6C1C71,74C929,8CE9B4,9002A9,98F9CC,9C1463,A0BD1D,A8CA87,B44C3B,BC325F,C0395A,C4AAC4,D4430E,E02EFE,E0508B,E4246C,F4B1C2,F8CE07,FC5F49,FCB69D",
        "Uniview" to
            "14BA88,48EA63,6CF17E,88263F,C47905",
        "Reolink" to
            "EC71DB",
        "Amcrest" to
            "00651E,9C8ECD,A06032",
        "Wyze" to
            "2CAA8E,7C78B2,80482C,D03F27,F0C88B",
        "Tuya" to
            "00337A,105A17,10D561,1869D8,18DE50,1C90FF,20F1B2,2C1DBB,2CB471,30487D,381F8D,382CE5,38A5C9,3C0B59,4CA919,508A06,508BB9,68572D,708976,7CF666,80647C,84E342,A09208,A88055,A8AB18,A8DDBC,ACF878,B8060D,BC351E,C0F853,C482E1,CC8CBF,D032E7,D082E8,D082EB,D4A651,D81F12,D8C80C,D8D668,D8FC92,E4AEE4,F8172D,FC3CD7,FC671F",
        "Ring" to
            "00B463,187F88,242BD6,343EA4,50E467,54E019,5C475E,649A63,90486C,9C7613,AC9FC3,C4DBAD,CC3BFB",
        "Arlo" to
            "486264,A41162,FC9C98",
        "Axis" to
            "00408C,ACCC8E,B8A44F,E82725",
        "Vivotek" to
            "0002D1",
        "Lorex" to
            "001F54",
        "Swann" to
            "BC51FE",
        "Google Nest" to
            "18B430,641666",
    )

    /**
     * Flattened once at class init: prefix -> vendor. Lookup during a scan is
     * then a single hash probe per result rather than a scan of the table.
     */
    val BY_PREFIX: Map<String, String> = buildMap {
        for ((vendor, csv) in RAW) {
            for (prefix in csv.split(",")) {
                if (prefix.isNotEmpty()) put(prefix, vendor)
            }
        }
    }
}
