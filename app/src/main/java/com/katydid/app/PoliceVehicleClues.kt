package com.katydid.app

/**
 * Several clues that, together, suggest one police vehicle.
 *
 * A vehicle router on its own is a router: ambulances, buses, delivery vans
 * and stores run the same hardware. A public-safety radio on its own is a
 * radio, carried by utilities and cab fleets as well as police. Two of them
 * together, from different companies, is a different proposition - and
 * saying so once is more useful than listing two shrugs.
 *
 * Every rule lives here with the clock passed in, so all of it is tested
 * without a phone, a radio or a scan.
 *
 * ## What an episode is
 *
 * An episode is **everything around you**, not one pair of devices. The
 * first version tied an episode to the exact pair that happened to be heard
 * first; with four devices parked nearby the pair kept swapping and a
 * twenty-minute simulation buzzed 222 times. An episode now ends only after
 * [EPISODE_ENDS_AFTER_MS] with no valid combination at all, so devices
 * joining and leaving - or a patchy signal dropping one for a few seconds -
 * change the list on screen and nothing else.
 *
 * ## What counts as corroboration
 *
 * Only gear that actually says "police vehicle":
 *
 *  * a router and a radio;
 *  * a router or a radio, with a body or in-car camera, a holster sensor, or
 *    an ELSAG plate reader;
 *  * a radio with speed radar.
 *
 * Deliberately **not** clues, because the obvious counter-example is
 * ordinary: a bus has a router and bus video; a camera trailer has a router
 * inside it; a bank has a fingerprint scanner and a router; a toll booth has
 * a plate reader; a roadside speed sign is radar beside nothing. Speed radar
 * with a router alone is therefore not enough - that is a speed sign on a
 * pole with a modem in it.
 */
object PoliceVehicleClues {

    const val HEADLINE = "Possible police vehicle nearby"

    /** Said under the clue list, every time. */
    const val COULD_ALSO_BE =
        "Could also be an ambulance, a fire truck or a business using the same gear."

    /** Two clues further apart than this are two separate things. */
    const val WINDOW_MS = 60_000L

    /** An episode ends only after this long with no valid combination at all. */
    const val EPISODE_ENDS_AFTER_MS = 10 * 60_000L

    /** Two buzzes that rest only on weak clues are at least this far apart. */
    const val WEAK_BUZZ_GAP_MS = 30 * 60_000L

    /** The maker of the only plate reader that corroborates a vehicle. */
    const val ELSAG_MAKER = "Selex ES"

    /**
     * One thing heard, reduced to what the rules need.
     *
     * @param maker the registered maker, carried on the match rather than
     *   read out of its label - see [SignatureMatch.maker].
     */
    data class Clue(
        val deviceKey: String,
        val maker: String?,
        val category: SignatureCategory,
        val label: String,
        val seenAtMs: Long,
        val weak: Boolean,
    )

    /**
     * What the screen remembers between looks.
     *
     * Kept through dropouts and across a rebuild of the screen: losing it is
     * what let a patchy signal buzz again.
     */
    data class Memory(
        /** The last time a valid combination was present. */
        val lastValidMs: Long? = null,
        /** When the current episode buzzed, if it has. */
        val buzzedAtMs: Long? = null,
        /** When a weak-only combination last buzzed, for [WEAK_BUZZ_GAP_MS]. */
        val lastWeakBuzzMs: Long? = null,
    )

    data class Verdict(
        val show: Boolean,
        val headline: String = HEADLINE,
        /** Clue labels, strongest first - never in the order they were heard. */
        val clues: List<String> = emptyList(),
        val alsoCouldBe: String = COULD_ALSO_BE,
        val buzz: Boolean = false,
        val memory: Memory = Memory(),
    )

    /** What says "vehicle" on its own. */
    private val ANCHORS = setOf(
        SignatureCategory.VEHICLE_ROUTER,
        SignatureCategory.PUBLIC_SAFETY,
    )

    /**
     * Clue families loud enough to buzz for themselves.
     *
     * If one of these has already buzzed, this episode counts as buzzed: a
     * holster sensor buzzing and then the several-clues banner buzzing
     * seconds later is two warnings for one thing.
     */
    val STRONG_CLUE_FAMILIES = setOf(
        SignatureCategory.BODY_CAMERA,
        SignatureCategory.HOLSTER_SENSOR,
    )

    /** Corroborates either anchor. */
    private val CORROBORATES_ANY_ANCHOR = setOf(
        SignatureCategory.BODY_CAMERA,
        SignatureCategory.HOLSTER_SENSOR,
    )

    /**
     * Families that never corroborate anything, listed so the reason is
     * readable rather than implied by absence.
     */
    val NEVER_A_CLUE = setOf(
        SignatureCategory.HOME_CAMERA,
        SignatureCategory.TRACKER,
        SignatureCategory.DRONE_MAKER,
        SignatureCategory.DRONE_REMOTE_ID,
        // A bus has router and video. A trailer has a router inside it. A
        // bank has a fingerprint scanner and a router. None is a police car.
        SignatureCategory.FLEET_VIDEO,
        SignatureCategory.GUNSHOT_SENSOR,
        SignatureCategory.SURVEILLANCE_TRAILER,
        SignatureCategory.FINGERPRINT_SCANNER,
    )

    /** Peplink sells its routers as Pepwave; two of its boxes are one maker. */
    fun sameMaker(a: String?, b: String?): Boolean {
        if (a == null || b == null) return false
        return normaliseMaker(a) == normaliseMaker(b)
    }

    private fun normaliseMaker(maker: String): String {
        val lower = maker.lowercase().trim()
        return if (lower.startsWith("peplink") || lower.startsWith("pepwave")) "peplink" else lower
    }

    /** An ELSAG reader is the one plate reader that corroborates. */
    private fun isElsag(clue: Clue): Boolean =
        clue.category == SignatureCategory.PLATE_READER &&
            clue.maker?.contains(ELSAG_MAKER, ignoreCase = true) == true

    /** Could this clue ever take part? */
    private fun eligible(clue: Clue): Boolean = when {
        clue.category in NEVER_A_CLUE -> false
        clue.category in ANCHORS -> true
        clue.category in CORROBORATES_ANY_ANCHOR -> true
        clue.category == SignatureCategory.SPEED_RADAR -> true
        isElsag(clue) -> true
        else -> false
    }

    /** Does this pair actually say "police vehicle"? */
    private fun validPair(a: Clue, b: Clue): Boolean {
        val categories = setOf(a.category, b.category)
        val hasRouter = SignatureCategory.VEHICLE_ROUTER in categories
        val hasRadio = SignatureCategory.PUBLIC_SAFETY in categories
        val elsag = isElsag(a) || isElsag(b)
        return when {
            hasRouter && hasRadio -> true
            // Radar beside a radio is a patrol car; radar beside a router
            // alone is a speed sign with a modem in it.
            SignatureCategory.SPEED_RADAR in categories -> hasRadio
            (hasRouter || hasRadio) && categories.any { it in CORROBORATES_ANY_ANCHOR } -> true
            (hasRouter || hasRadio) && elsag -> true
            else -> false
        }
    }

    /** Strongest first: families that alert, then by tier, then by name. */
    private fun strength(clue: Clue): Int {
        var score = 0
        if (clue.category.alerts) score += 100
        if (!clue.weak) score += 10
        if (isElsag(clue)) score += 5
        return score
    }

    fun evaluate(
        heard: List<Clue>,
        nowMs: Long,
        /**
         * True when a clue that buzzes for itself - a body camera or a
         * holster sensor - has already warned about this episode.
         */
        strongClueBuzzed: Boolean,
        memory: Memory = Memory(),
        /**
         * True while the Locate screen is open. No alert buzzes there, so
         * neither does this one - and the episode counts as buzzed, so
         * closing Locate does not produce a late surprise.
         */
        locateOpen: Boolean = false,
    ): Verdict {
        // Still-recent clues that could take part at all.
        val recent = heard
            .filter { eligible(it) && nowMs - it.seenAtMs in 0..WINDOW_MS }
            .sortedByDescending { strength(it) }

        // One device is one clue, and one maker is one clue. Strongest first,
        // so the survivor of a duplicate is the stronger one.
        val distinct = mutableListOf<Clue>()
        for (clue in recent) {
            val duplicate = distinct.any {
                it.deviceKey == clue.deviceKey || sameMaker(it.maker, clue.maker)
            }
            if (!duplicate) distinct.add(clue)
        }

        // Any valid pair at all, preferring the strongest.
        var pair: Pair<Clue, Clue>? = null
        outer@ for (i in distinct.indices) {
            for (j in i + 1 until distinct.size) {
                val a = distinct[i]
                val b = distinct[j]
                if (kotlin.math.abs(a.seenAtMs - b.seenAtMs) > WINDOW_MS) continue
                if (validPair(a, b)) {
                    pair = a to b
                    break@outer
                }
            }
        }

        if (pair == null) {
            // Nothing valid right now. The episode is NOT forgotten: a patchy
            // signal must not be able to buzz again, so memory is kept until
            // the episode times out.
            val expired = memory.lastValidMs == null ||
                nowMs - memory.lastValidMs > EPISODE_ENDS_AFTER_MS
            return Verdict(
                show = false,
                memory = if (expired) {
                    Memory(lastValidMs = null, buzzedAtMs = null, lastWeakBuzzMs = memory.lastWeakBuzzMs)
                } else {
                    memory
                },
            )
        }

        val sameEpisode = memory.lastValidMs != null &&
            nowMs - memory.lastValidMs <= EPISODE_ENDS_AFTER_MS
        val buzzedThisEpisode = sameEpisode && memory.buzzedAtMs != null

        // Everything on screen, not only the pair that justified it.
        val shown = distinct.filter { clue ->
            clue.category in ANCHORS ||
                clue.category in CORROBORATES_ANY_ANCHOR ||
                isElsag(clue) ||
                (clue.category == SignatureCategory.SPEED_RADAR &&
                    distinct.any { it.category == SignatureCategory.PUBLIC_SAFETY })
        }
        val weakOnly = shown.all { it.weak }
        val weakGateOpen = !weakOnly || memory.lastWeakBuzzMs == null ||
            nowMs - memory.lastWeakBuzzMs >= WEAK_BUZZ_GAP_MS

        val silenced = strongClueBuzzed || locateOpen
        val buzz = !silenced && !buzzedThisEpisode && weakGateOpen

        return Verdict(
            show = true,
            headline = HEADLINE,
            clues = shown.map { it.label },
            alsoCouldBe = COULD_ALSO_BE,
            buzz = buzz,
            memory = Memory(
                lastValidMs = nowMs,
                buzzedAtMs = when {
                    buzz -> nowMs
                    // A strong clue buzzing for itself, or Locate being
                    // open, counts as this episode having had its buzz.
                    // Without this the phone buzzed again seconds after a
                    // holster sensor, and again when a body camera went out
                    // of range leaving only the router and radio.
                    silenced -> memory.buzzedAtMs ?: nowMs
                    sameEpisode -> memory.buzzedAtMs
                    else -> null
                },
                lastWeakBuzzMs = if (buzz && weakOnly) nowMs else memory.lastWeakBuzzMs,
            ),
        )
    }
}
