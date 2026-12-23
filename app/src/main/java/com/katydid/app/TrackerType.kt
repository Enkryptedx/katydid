package com.katydid.app

/**
 * The tracker families whose identifier holds still long enough to ask "is this
 * the same one again?".
 *
 * ## Why only these four
 *
 * Follow-detection compares a tracker seen now against a tracker seen earlier,
 * so it is worthless - worse than worthless, it is misleading - unless the
 * thing being compared stays the same between the two sightings. Most BLE
 * devices rotate their advertised address every few minutes precisely to defeat
 * this. Against a rotating identifier, "seen in 3 distinct windows" counts three
 * different addresses as three different devices and flags nothing, while the
 * same rotation makes one device look like a crowd.
 *
 * These four are the families where the identifier is stable enough to be worth
 * comparing:
 *
 * - **Separated Apple Find My.** The counter-intuitive one. A Find My tag
 *   rotates its key every 15 minutes *while it is with its owner*, but once it
 *   has been separated long enough to broadcast the full 25-byte "findable"
 *   payload it holds one key for roughly 24 hours. That is not an oversight on
 *   Apple's part, it is what makes the tag findable at all - and it is the
 *   property every third-party tracker-detector on Android is built on,
 *   AirGuard included. It is also exactly the state this app already flags.
 * - **Tile.** Static hardware address on the models in the field.
 * - **Samsung SmartTag.** Rotates, but slowly, and holds across a walk.
 * - **Chipolo.** Static on its own protocol; its Find My models advertise as
 *   Apple Find My and are caught as that instead.
 *
 * ## What is deliberately absent
 *
 * **Eddystone / Google Find My Device (`0xFEAA`).** It is in the signature
 * library and is still flagged as a tracker on the Nearby screen, but it is not
 * followed here: the identifier is both rotating and shared with every retail
 * beacon and conference badge using the Eddystone standard, so a window count
 * built on it would be noise wearing the costume of evidence.
 *
 * **Everything matched by name or by WiFi OUI.** A name is self-reported and an
 * OUI names the maker of a radio, so neither is an identity.
 *
 * ## The honest caveat, which the UI repeats
 *
 * "Stable" here means stable *for a while*, not permanent. A tracker that
 * rotates mid-walk looks like two trackers and drops below the threshold; the
 * failure mode is a miss, not a false accusation, which is the right way round
 * for this to break.
 */
enum class TrackerType(val label: String) {
    APPLE_FIND_MY("Apple Find My tag"),
    TILE("Tile"),
    SMARTTAG("Samsung SmartTag"),
    CHIPOLO("Chipolo"),
    ;

    companion object {
        /**
         * Decodes a persisted name, or null for anything unrecognised.
         *
         * Nullable rather than defaulted on purpose. An unknown type almost
         * certainly means a record written by a different version of this
         * feature, and guessing - say, calling it a Tile - would put a
         * confident wrong label on a row the user is being asked to judge.
         * The caller drops the record instead.
         */
        fun parse(raw: String?): TrackerType? = entries.firstOrNull { it.name == raw }
    }
}
