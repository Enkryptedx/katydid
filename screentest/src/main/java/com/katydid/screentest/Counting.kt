package com.katydid.screentest

import java.security.MessageDigest

/**
 * What the run remembers about the chosen tracker.
 *
 * Held in memory for the length of a run and never written anywhere. The
 * address is kept only as a salted hash, so even this object cannot give it
 * back.
 */
data class TrackerFingerprint(
    /** Salted hash of the address. Not reversible, not stored, not shown. */
    val hashedAddress: String,
    val serviceUuids: List<String>,
    val companyId: Int?,
    val medianRssi: Int,
    val sightings: Int,
)

/**
 * Turns an address into a short salted hash.
 *
 * The salt is random per run and lives only in memory, so two runs cannot be
 * joined up and nothing on disk can be matched back to a device. This is the
 * only thing that ever touches an address: counting distinct devices needs to
 * know "same or different", and a salted hash answers exactly that and nothing
 * else.
 */
class Hasher(private val salt: ByteArray) {

    fun hash(address: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(salt)
        digest.update(address.uppercase().toByteArray(Charsets.US_ASCII))
        // Twelve hex characters is far more than enough to tell a few hundred
        // devices apart, and is not a usable handle for anything else.
        return digest.digest().take(6).joinToString("") { "%02x".format(it) }
    }
}

/** One radio result, reduced to the little this test needs. */
data class Sighting(
    val hashedAddress: String,
    val atMs: Long,
    val rssi: Int,
    val serviceUuids: List<String> = emptyList(),
    val companyId: Int? = null,
)

/**
 * Counts for a single step.
 *
 * Counts only: how many results arrived, how many were the tracker, how many
 * distinct devices, and the longest stretch of silence. No addresses, no
 * names, no positions.
 */
class StepCounter(
    private val startedAtMs: Long,
    private val trackerHash: String?,
) {
    private val distinct = LinkedHashSet<String>()
    private val arrivals = ArrayList<Long>()

    var results: Int = 0
        private set

    var trackerResults: Int = 0
        private set

    fun record(sighting: Sighting) {
        results++
        distinct.add(sighting.hashedAddress)
        arrivals.add(sighting.atMs)
        if (trackerHash != null && sighting.hashedAddress == trackerHash) trackerResults++
    }

    val distinctDevices: Int get() = distinct.size

    /**
     * The longest run of silence, in whole seconds.
     *
     * Measured across the **whole step**, so the wait before the first result
     * and the wait after the last both count. A step that heard one thing in
     * its first second and then nothing for two minutes is not a step that was
     * listening well, and a gap measured only between results would hide that.
     * A step that heard nothing at all has a gap as long as the step.
     */
    fun longestSilentGapSeconds(endedAtMs: Long): Long {
        val boundedEnd = maxOf(endedAtMs, startedAtMs)
        if (arrivals.isEmpty()) return (boundedEnd - startedAtMs) / 1000
        val points = arrivals.sorted()
        var worst = points.first() - startedAtMs
        for (i in 1 until points.size) {
            worst = maxOf(worst, points[i] - points[i - 1])
        }
        worst = maxOf(worst, boundedEnd - points.last())
        return maxOf(0L, worst) / 1000
    }
}

/**
 * Chooses "your tracker" from step 1.
 *
 * The instruction to the person is to put the tracker **right on top of the
 * phone**, so the intended device should be both the strongest and a steady
 * presence. Strongest alone is not enough: one loud passing advertisement from
 * a neighbour's device would win, and then every later step would be scored
 * against something that left the room. So a candidate must have been heard at
 * least [MIN_SIGHTINGS] times, and among those the best median signal wins.
 *
 * Median rather than mean, because a single reflected reading should not decide
 * it.
 */
object TrackerPick {

    const val MIN_SIGHTINGS = 3

    fun choose(sightings: List<Sighting>): TrackerFingerprint? {
        if (sightings.isEmpty()) return null
        val byDevice = sightings.groupBy { it.hashedAddress }
        val steady = byDevice.filterValues { it.size >= MIN_SIGHTINGS }
        // Nothing was steady: this is a real outcome, not a reason to guess.
        if (steady.isEmpty()) return null

        val best = steady.maxByOrNull { (_, seen) -> medianOf(seen.map { it.rssi }) } ?: return null
        val seen = best.value
        return TrackerFingerprint(
            hashedAddress = best.key,
            // Everything it was ever heard advertising, so step 3 and 4 can
            // filter for the real thing rather than a single reading of it.
            serviceUuids = seen.flatMap { it.serviceUuids }.distinct(),
            companyId = seen.firstNotNullOfOrNull { it.companyId },
            medianRssi = medianOf(seen.map { it.rssi }),
            sightings = seen.size,
        )
    }

    internal fun medianOf(values: List<Int>): Int {
        if (values.isEmpty()) return Int.MIN_VALUE
        val sorted = values.sorted()
        val middle = sorted.size / 2
        return if (sorted.size % 2 == 1) {
            sorted[middle]
        } else {
            // Round down, so a median never reports a stronger signal than was
            // actually heard.
            (sorted[middle - 1] + sorted[middle]).let { if (it < 0) (it - 1) / 2 else it / 2 }
        }
    }
}
