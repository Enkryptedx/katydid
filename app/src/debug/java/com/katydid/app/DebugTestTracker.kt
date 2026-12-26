package com.katydid.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Writes a synthetic tracker that crosses the flag threshold. **Debug only.**
 *
 * ## Why this lives in `src/debug/`
 *
 * It used to sit in [FollowMeEngine] behind a `BuildConfig.DEBUG` guard. That
 * guard is a compile-time constant and R8 does strip the body from a release
 * build, so the old arrangement was *probably* safe - but "probably, as long
 * as nobody edits the guard, and as long as minification stays on" is a weak
 * thing to rest on when the capability in question is **writing fabricated
 * evidence into the user's encrypted log**.
 *
 * Here the guarantee is structural rather than conditional. The release
 * variant compiles `src/release/java/.../DebugTestTracker.kt` instead, which
 * is a no-op with the same signature. There is no flag to get wrong, no
 * optimiser pass to depend on, and the fabrication logic is simply not part of
 * the release source set. Someone auditing the release APK will not find this
 * code, because it was never compiled into it.
 *
 * ## What it fabricates, and why it is shaped this way
 *
 * Five occasions against a threshold of three, spaced 13 minutes apart so no
 * two collapse into one window bucket, spanning 52 minutes against a 30-minute
 * minimum - comfortably over the line rather than balanced on it, so a test
 * does not fail because a boundary moved by a minute.
 *
 * One of the five deliberately carries **no position**, so the "no location
 * fix" path in the timeline, the occasion list and the evidence report is
 * exercised by default rather than only the happy one.
 */
object DebugTestTracker {

    /**
     * Whether the test-tracker control should be offered at all.
     *
     * The UI reads this rather than `BuildConfig.DEBUG`, so the button and the
     * behaviour it triggers are governed by the same switch and cannot drift
     * apart - a visible control that does nothing is its own small lie.
     */
    const val AVAILABLE = true

    /**
     * A plausible static-looking address, so the row and the report render
     * exactly as a real one would - the UI only ever shows the last two
     * octets, and a fake like "TE:ST" would not survive shortening.
     */
    private const val TRACKER_ID = "D4:1A:9C:3B:7E:A2"

    /** Five occasions, against a threshold of three. */
    private const val OCCASIONS = 5

    /**
     * 13 minutes apart: comfortably more than the 5-minute window, so no two
     * sightings collapse into one bucket, and 4 x 13 = 52 minutes of span
     * against a 30-minute minimum.
     */
    private const val GAP_MS = 13L * 60L * 1000L

    /** The newest sighting lands 2 minutes ago, so "last seen" reads live. */
    private const val NEWEST_AGE_MS = 2L * 60L * 1000L

    /** Which of the five carries no position fix. */
    private const val BLIND_INDEX = 2

    /** ~15 m per step, so the points read as a short walk rather than a pin. */
    private const val DRIFT_DEG = 0.00014

    fun inject(engine: FollowMeEngine) {
        val state = engine.state
        if (state.enabled != true || !engine.log.unlocked || state.busy) return

        state.busy = true
        engine.scope.launch {
            val now = System.currentTimeMillis()
            // Live fix if there is one, otherwise the last real fix this
            // session saw. If neither exists the occasions carry no position
            // at all - which the report already renders honestly as "no
            // position fix" - rather than a made-up coordinate.
            val fix = engine.lastLocation ?: engine.debugLastKnownFix
            val baseLat = fix?.latitude
            val baseLon = fix?.longitude
            val sightings = (0 until OCCASIONS).map { i ->
                // Oldest first, ending a couple of minutes ago.
                val at = now - NEWEST_AGE_MS - ((OCCASIONS - 1 - i) * GAP_MS)
                val blind = i == BLIND_INDEX
                FollowMeLog.Record.Sighting(
                    trackerId = TRACKER_ID,
                    type = TrackerType.APPLE_FIND_MY,
                    atMs = at,
                    latitude = if (blind) null else baseLat?.plus(i * DRIFT_DEG),
                    longitude = if (blind) null else baseLon?.plus(i * DRIFT_DEG),
                )
            }

            val records = withContext(Dispatchers.IO) { engine.log.append(sightings, now) }
            engine.adopt(records)
            state.busy = false
        }
    }
}
