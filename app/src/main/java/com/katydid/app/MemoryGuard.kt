package com.katydid.app

/**
 * The safety net: what to do when the process is growing toward the point
 * where Android kills it.
 *
 * Android closed vc72 at rss 4208 MB. Long before that, this decides from
 * the same 30 s readings the memory log keeps. Two rules, deliberately pure:
 *
 * - Over [releaseMapAtKb] total PSS (or [releaseNativeAtKb] native), the
 *   maps - both of them, the MapLibre map and the osmdroid map with its
 *   tile cache and bitmap pool - are the thing to give up: they are the
 *   largest optional allocations and both can be rebuilt. Scanning is NOT touched - the app exists to listen,
 *   and a quiet stop is the one failure this file must never cause. The
 *   user is told, on screen, what happened and why.
 * - The release is said once per climb: after it fires, nothing fires again
 *   until memory has fallen back under [rearmBelowKb], so a reading that
 *   hovers near the line does not re-release every 30 s.
 *
 * The thresholds sit well under a 6 GB phone's kill line and well over a
 * healthy reading (the new map with every camera loaded measured ~550 MB
 * on the emulator), so a false release costs one map rebuild and a real
 * one buys the minutes that matter.
 */
class MemoryGuard(
    private val releaseMapAtKb: Int = RELEASE_MAP_AT_KB,
    private val releaseNativeAtKb: Int = RELEASE_NATIVE_AT_KB,
    private val rearmBelowKb: Int = REARM_BELOW_KB,
) {
    enum class Action { NONE, RELEASE_MAP }

    private var armed = true

    /** Why the last release fired, for the on-screen notice. Null until one does. */
    var lastReason: String? = null
        private set

    fun evaluate(sample: MemoryLog.Sample): Action {
        val total = sample.totalPssKb
        val native = sample.nativeKb
        if (!armed) {
            if (total < rearmBelowKb) armed = true
            return Action.NONE
        }
        val over = when {
            total >= releaseMapAtKb -> "memory reached ${total / 1024} MB"
            native >= releaseNativeAtKb -> "native memory reached ${native / 1024} MB"
            else -> null
        } ?: return Action.NONE
        armed = false
        lastReason = over
        return Action.RELEASE_MAP
    }

    companion object {
        const val RELEASE_MAP_AT_KB = 1_500 * 1024
        const val RELEASE_NATIVE_AT_KB = 1_200 * 1024
        const val REARM_BELOW_KB = 900 * 1024

        /** The sentence shown when the map is released. Scanning is unaffected and says so. */
        fun notice(reason: String): String =
            "Memory is high ($reason), so the maps were released to keep Katydid open. " +
                "Scanning is unaffected. The map rebuilds where you left it."
    }
}
