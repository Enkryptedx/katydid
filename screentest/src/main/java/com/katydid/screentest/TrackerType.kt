package com.katydid.screentest

/**
 * What kind of thing was picked, said as a type and never as a device.
 *
 * The results page may say "Tile type" but must never say which Tile: a type
 * is what the measurement needs, and an address or a name is more than anyone
 * reading a results photo should be handed.
 */
enum class TrackerType(val label: String) {
    TILE("Tile type"),
    APPLE("Apple type"),
    GOOGLE("Google type"),
    SAMSUNG("Samsung type"),
    CHIPOLO("Chipolo type"),
    UNKNOWN("unknown type"),
    ;

    companion object {

        /**
         * Works it out from whatever the device advertised.
         *
         * Service IDs are checked before the company ID because a tracker that
         * carries both is better named by its own UUID: Chipolo's Find My
         * models advertise as Apple, and calling one "Apple type" would be
         * true of the protocol and useless to the person reading it.
         */
        fun of(serviceUuids: List<String>, serviceDataUuids: List<String>, companyId: Int?): TrackerType {
            val ids = (serviceUuids + serviceDataUuids).map { it.uppercase() }.toSet()
            return when {
                ids.contains("FEED") || ids.contains("FEEC") -> TILE
                ids.contains("FE33") -> CHIPOLO
                ids.contains("FD5A") || ids.contains("FD59") -> SAMSUNG
                ids.contains("FEAA") -> GOOGLE
                companyId == Filters.APPLE_COMPANY -> APPLE
                else -> UNKNOWN
            }
        }
    }
}

/**
 * How weak a tracker may be before the run is worth repeating.
 *
 * The instruction is to put the tracker **right on top of the phone**, which
 * should read far stronger than this. Anything weaker is probably a device
 * across the room, and every later step would then be measuring the wrong
 * thing - better to say so at the start than to produce a tidy table of
 * numbers about a stranger's headphones.
 */
const val WEAK_TRACKER_DBM = -60

/** The sentence shown when the pick is too weak to trust. */
const val MOVE_CLOSER = "Move the tracker closer and start again."
