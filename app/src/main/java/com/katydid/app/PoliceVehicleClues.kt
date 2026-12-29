package com.katydid.app

/**
 * Several weak clues that, together, suggest one police vehicle.
 *
 * A vehicle router on its own is a router: ambulances, buses, delivery vans
 * and stores run the same hardware. A public-safety radio on its own is a
 * radio, carried by utilities and cab fleets as well as police. But a router
 * AND a radio from two different makers, heard within a minute of each other,
 * is a different proposition - and saying so once is more useful than listing
 * two shrugs.
 *
 * Every rule lives here, with the clock passed in, so all of it is tested
 * without a phone, a radio or a scan.
 *
 * What this is careful about:
 *
 *  * **One minute.** Clues further apart than that are two separate things.
 *  * **Two different sources.** The same device heard twice is one clue, and
 *    so is two devices from the same maker - a patrol car with two Sierra
 *    Wireless modems is not corroboration. Peplink and Pepwave are one maker.
 *  * **One buzz.** The phone vibrates once for an episode, never again while
 *    it lasts, and not at all if a body camera already buzzed - that warning
 *    is louder and has been given.
 *  * **Nothing that sits still.** Two weak clues parked outside a police
 *    station are the station, not a vehicle. After [STATIONARY_AFTER_MS] of
 *    the same pair, the banner stays and the buzzing stops.
 *  * **Only gear that means something.** A mapped camera, a home camera, a
 *    tracker or a drone is never a clue, however close it is.
 */
object PoliceVehicleClues {

    const val HEADLINE = "Possible police vehicle nearby"

    /** Two clues further apart than this are two separate things. */
    const val WINDOW_MS = 60_000L

    /** After this long on the same pair, the banner stays but the buzzing stops. */
    const val STATIONARY_AFTER_MS = 5 * 60_000L

    /**
     * One thing heard, reduced to what the rules need.
     *
     * @param deviceKey identifies the device itself, so one device heard
     *   repeatedly is still one clue.
     * @param maker the registered maker, already normalised by [sameMaker].
     * @param weak true when this clue on its own would be listed, not alerted.
     */
    data class Clue(
        val deviceKey: String,
        val maker: String,
        val category: SignatureCategory,
        val label: String,
        val seenAtMs: Long,
        val weak: Boolean,
    )

    /** What the screen remembers between looks. */
    data class Memory(
        /** When this episode first buzzed, if it has. */
        val buzzedAtMs: Long? = null,
        /** The pair that buzzed, so a different pair is a new episode. */
        val pairKey: String? = null,
        /** When the current pair was first seen, for the stationary rule. */
        val pairSinceMs: Long? = null,
    )

    data class Verdict(
        val show: Boolean,
        val headline: String = HEADLINE,
        /** The clue labels, in the order they were heard. */
        val clues: List<String> = emptyList(),
        val buzz: Boolean = false,
        val memory: Memory = Memory(),
    )

    /**
     * Families that can corroborate a vehicle. A mapped camera, a home
     * camera, a tracker and a drone are deliberately absent: none of them
     * says anything about a vehicle, and a tracker beside a router would
     * otherwise read as police when it is a set of keys.
     */
    private val CLUE_FAMILIES = setOf(
        SignatureCategory.VEHICLE_ROUTER,
        SignatureCategory.PUBLIC_SAFETY,
        SignatureCategory.BODY_CAMERA,
        SignatureCategory.HOLSTER_SENSOR,
        SignatureCategory.SPEED_RADAR,
        SignatureCategory.PLATE_READER,
        SignatureCategory.GUNSHOT_SENSOR,
        SignatureCategory.SURVEILLANCE_TRAILER,
        SignatureCategory.FINGERPRINT_SCANNER,
        SignatureCategory.FLEET_VIDEO,
    )

    /** One of these must be present: they are what says "vehicle". */
    private val ANCHORS = setOf(
        SignatureCategory.VEHICLE_ROUTER,
        SignatureCategory.PUBLIC_SAFETY,
    )

    /** Never a clue, whatever else is heard with it. */
    val NEVER_A_CLUE = setOf(
        SignatureCategory.HOME_CAMERA,
        SignatureCategory.TRACKER,
        SignatureCategory.DRONE_MAKER,
        SignatureCategory.DRONE_REMOTE_ID,
    )

    /**
     * Whether two makers are really the same company.
     *
     * Peplink sells its routers as Pepwave, and registered blocks under both
     * names; two of its boxes are one maker, not corroboration.
     */
    fun sameMaker(a: String, b: String): Boolean = normaliseMaker(a) == normaliseMaker(b)

    private fun normaliseMaker(maker: String): String {
        val lower = maker.lowercase().trim()
        return when {
            lower.startsWith("peplink") || lower.startsWith("pepwave") -> "peplink"
            else -> lower
        }
    }

    /**
     * The maker out of a card label: "Possible vehicle router (Sierra
     * Wireless)" is Sierra Wireless.
     *
     * Labels without a maker in brackets fall back to the whole label, which
     * still de-duplicates a device against itself.
     */
    fun makerOf(label: String): String {
        val open = label.lastIndexOf('(')
        val close = label.lastIndexOf(')')
        return if (open in 0 until close) label.substring(open + 1, close).trim() else label.trim()
    }

    /**
     * @param heard every clue-worthy thing heard recently, in any order.
     * @param nowMs the clock, passed in.
     * @param bodyCameraBuzzed true when a body camera has already buzzed for
     *   this episode: the banner still updates, but nothing buzzes again.
     * @param memory what the last call returned.
     */
    fun evaluate(
        heard: List<Clue>,
        nowMs: Long,
        bodyCameraBuzzed: Boolean,
        memory: Memory = Memory(),
    ): Verdict {
        // Only gear that means something, and only while it is still recent.
        val eligible = heard
            .filter { it.category in CLUE_FAMILIES && it.category !in NEVER_A_CLUE }
            .filter { nowMs - it.seenAtMs in 0..WINDOW_MS }
            .sortedBy { it.seenAtMs }

        // One device is one clue, and one maker is one clue.
        val distinct = mutableListOf<Clue>()
        for (clue in eligible) {
            val duplicate = distinct.any {
                it.deviceKey == clue.deviceKey || sameMaker(it.maker, clue.maker)
            }
            if (!duplicate) distinct.add(clue)
        }

        val anchor = distinct.firstOrNull { it.category in ANCHORS }
            ?: return Verdict(show = false, memory = Memory())
        val other = distinct.firstOrNull { it.category != anchor.category }
            ?: return Verdict(show = false, memory = Memory())

        // Both within a minute of EACH OTHER, not merely both recent.
        if (kotlin.math.abs(anchor.seenAtMs - other.seenAtMs) > WINDOW_MS) {
            return Verdict(show = false, memory = Memory())
        }

        val pair = listOf(anchor, other).sortedBy { it.deviceKey }
        val pairKey = pair.joinToString("|") { it.deviceKey }
        val sincePair = if (memory.pairKey == pairKey) memory.pairSinceMs ?: nowMs else nowMs
        val sameEpisode = memory.pairKey == pairKey

        val stationary = sameEpisode && nowMs - sincePair >= STATIONARY_AFTER_MS
        val bothWeak = pair.all { it.weak }

        val buzz = when {
            // The louder warning has already been given.
            bodyCameraBuzzed -> false
            // Already buzzed for this pair.
            sameEpisode && memory.buzzedAtMs != null -> false
            // Two weak clues that have not moved are furniture, not a vehicle.
            stationary && bothWeak -> false
            else -> true
        }

        return Verdict(
            show = true,
            headline = HEADLINE,
            clues = pair.sortedBy { it.seenAtMs }.map { it.label },
            buzz = buzz,
            memory = Memory(
                buzzedAtMs = if (buzz) nowMs else memory.buzzedAtMs.takeIf { sameEpisode },
                pairKey = pairKey,
                pairSinceMs = sincePair,
            ),
        )
    }
}
