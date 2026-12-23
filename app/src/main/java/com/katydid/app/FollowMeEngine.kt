package com.katydid.app

import android.content.Context
import android.location.Location
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * One tracker as the watched list shows it.
 *
 * Every field is a count or a timestamp the user can check against their own
 * memory of their day. Nothing here is a score, a confidence percentage or a
 * threat level: those invite trust the underlying data cannot support.
 */
data class WatchedTracker(
    /** Full advertised identifier. Held to match across windows; never shown. */
    val id: String,
    /** The last two octets, which is all the UI ever renders. */
    val shortId: String,
    val type: TrackerType,
    /** Occasions, not advertisements - one per window at most. */
    val windows: Int,
    val firstSeenMs: Long,
    val lastSeenMs: Long,
    val flagged: Boolean,
) {
    val spanMs: Long get() = lastSeenMs - firstSeenMs
}

/**
 * Observable state for the "Following me" screen.
 *
 * [enabled] is read from the encrypted log rather than held as a preference -
 * see [FollowMeLog] on why the file *is* the setting.
 */
@Stable
class FollowMeState {
    /** Null until the log has been read once, so the UI can avoid flashing. */
    var enabled by mutableStateOf<Boolean?>(null)
        internal set

    /** Flagged first, then by most recent sighting. */
    var trackers by mutableStateOf<List<WatchedTracker>>(emptyList())
        internal set

    /** Where the encryption key actually lives on this phone. */
    var backing by mutableStateOf(FollowMeCrypto.Backing.UNKNOWN)
        internal set

    /** True while a wipe or a toggle is in flight, so buttons can't double-fire. */
    var busy by mutableStateOf(false)
        internal set

    val flaggedCount: Int get() = trackers.count { it.flagged }
}

/**
 * The "Following me" engine.
 *
 * ## What it does
 *
 * Takes every sighting the radios already produce, keeps the ones from a
 * [TrackerType] family whose identifier is stable enough to compare, buckets
 * them into [Tuning.FOLLOW_WINDOW_MS] windows, and writes **at most one record
 * per tracker per window** to the encrypted log. A tracker that appears in
 * [Tuning.FOLLOW_MIN_WINDOWS] or more distinct windows spanning at least
 * [Tuning.FOLLOW_MIN_SPAN_MS] is flagged.
 *
 * ## Why the window bucket is load-bearing
 *
 * A tracker in a bag at arm's length advertises several times a second. The
 * bucket is what turns that into one record, which matters three times over:
 * the log stays small, a Bluetooth callback never touches the filesystem, and
 * - most importantly - the number on screen means something. "Seen 3 times over
 * 40 minutes" is a fact about the user's day. "Seen 9,000 times" is a fact about
 * BLE advertising intervals, dressed up as alarming.
 *
 * ## Foreground only
 *
 * This hangs off the sightings [rememberRadioScan] already produces, and that
 * scan is tied to [ProcessLifecycleOwner]. No service, no `WorkManager`, no wake
 * lock, no new permission. When the app is away, nothing is heard and nothing is
 * written - which is Stage A's boundary and the reason the screen says so out
 * loud instead of letting the user assume they are covered while the phone is in
 * a pocket.
 */
@Stable
class FollowMeEngine(
    context: Context,
    private val scope: CoroutineScope,
) {
    private val log = FollowMeLog(context)
    val state = FollowMeState()

    /**
     * The latest fix, written from composition and read from radio callbacks.
     *
     * Volatile because those are different threads and a stale position on a
     * sighting is a wrong answer to "where was I when this happened". Null is a
     * legitimate value - no fix yet, or the grant refused - and is recorded as
     * a sighting with no position rather than being dropped, because a repeat
     * encounter is evidence whether or not the map can show it.
     */
    @Volatile
    private var lastLocation: Location? = null

    /** Guards both collections below against the radio-callback threads. */
    private val lock = Any()

    /**
     * Sightings buffered for the next flush, keyed by tracker and window so a
     * second sighting in the same window replaces rather than appends.
     */
    private val pending = LinkedHashMap<String, FollowMeLog.Record.Sighting>()

    /**
     * Tracker+window pairs already on disk or already buffered.
     *
     * This is what makes the write rate bounded rather than merely throttled:
     * a pair in here is never enqueued again, so a tracker shouting for an hour
     * costs twelve records, not one per advertisement.
     */
    private val recorded = HashSet<String>()

    fun updateLocation(location: Location?) {
        lastLocation = location
    }

    /**
     * Called for every device the radios hear. Must stay cheap: this runs on a
     * BLE scan callback.
     *
     * Everything expensive is deferred - the only work here is a type check, a
     * division and a set lookup. No file I/O, no cipher, no allocation beyond
     * the one record that a genuinely new window produces.
     */
    fun onSighting(device: DetectedDevice, nowMs: Long = System.currentTimeMillis()) {
        if (state.enabled != true) return
        val type = device.match?.trackerType ?: return

        val window = nowMs / Tuning.FOLLOW_WINDOW_MS
        val slot = "${device.key}@$window"
        val fix = lastLocation

        synchronized(lock) {
            if (!recorded.add(slot)) return
            pending[slot] = FollowMeLog.Record.Sighting(
                trackerId = device.key,
                type = type,
                atMs = nowMs,
                latitude = fix?.latitude,
                longitude = fix?.longitude,
            )
        }
    }

    /** Reads the log and publishes the watched list. */
    suspend fun load() {
        val enabled = withContext(Dispatchers.IO) { log.isEnabled() }
        state.enabled = enabled
        if (!enabled) {
            state.trackers = emptyList()
            synchronized(lock) {
                pending.clear()
                recorded.clear()
            }
            return
        }
        state.backing = withContext(Dispatchers.IO) { FollowMeCrypto.backing() }
        val records = withContext(Dispatchers.IO) { log.read() }
        adopt(records)
    }

    /**
     * Writes buffered sightings. No-op when there is nothing new, so this is
     * safe to call on a tick.
     */
    suspend fun flush() {
        if (state.enabled != true) return
        val batch = synchronized(lock) {
            if (pending.isEmpty()) return
            pending.values.toList().also { pending.clear() }
        }
        val records = withContext(Dispatchers.IO) {
            log.append(batch, System.currentTimeMillis())
        }
        adopt(records)
    }

    /**
     * Turns the feature on. Only ever called from an explicit confirmation.
     *
     * There is no code path that enables this without a tap on the confirm
     * button in [FollowMeEnableScreen] - no default, no migration, no "we
     * noticed you might like this".
     */
    fun enable() {
        state.busy = true
        scope.launch {
            withContext(Dispatchers.IO) { log.enable(System.currentTimeMillis()) }
            synchronized(lock) {
                pending.clear()
                recorded.clear()
            }
            load()
            state.busy = false
        }
    }

    /** Turns the feature off, which also wipes the log and destroys the key. */
    fun disable() {
        state.busy = true
        scope.launch {
            synchronized(lock) {
                pending.clear()
                recorded.clear()
            }
            withContext(Dispatchers.IO) { log.disableAndWipe() }
            state.enabled = false
            state.trackers = emptyList()
            state.busy = false
        }
    }

    /** Wipes every sighting, leaving the feature on. */
    fun clearHistory() {
        state.busy = true
        scope.launch {
            synchronized(lock) {
                pending.clear()
                recorded.clear()
            }
            val records = withContext(Dispatchers.IO) { log.clearSightings() }
            adopt(records)
            state.busy = false
        }
    }

    /** Wipes one tracker. */
    fun forget(trackerId: String) {
        state.busy = true
        scope.launch {
            synchronized(lock) {
                pending.keys.removeAll { it.substringBeforeLast('@') == trackerId }
                recorded.removeAll { it.substringBeforeLast('@') == trackerId }
            }
            val records = withContext(Dispatchers.IO) { log.deleteTracker(trackerId) }
            adopt(records)
            state.busy = false
        }
    }

    /**
     * Publishes a record set and re-seeds the de-dupe index from it.
     *
     * Re-seeding matters after a wipe: the pairs that were on disk are gone, so
     * a tracker still in range must be allowed to log its current window again.
     * Without this, clearing the history would leave the list stubbornly empty
     * until every window the user had already been seen in had rolled past.
     */
    private fun adopt(records: List<FollowMeLog.Record>) {
        val sightings = records.filterIsInstance<FollowMeLog.Record.Sighting>()
        synchronized(lock) {
            recorded.clear()
            sightings.forEach {
                recorded.add("${it.trackerId}@${it.atMs / Tuning.FOLLOW_WINDOW_MS}")
            }
            pending.keys.forEach { recorded.add(it) }
        }
        state.trackers = summarise(sightings)
    }

    private companion object {
        /**
         * Collapses raw sightings into one row per tracker and applies the
         * threshold.
         *
         * Both conditions are required, and both come from [Tuning]. The window
         * count alone is satisfiable inside about eleven minutes, which one long
         * wait at a bus stop would produce from any tracker in a nearby bag;
         * the span alone is satisfiable by two sightings an hour apart, which
         * is what walking past the same parked car twice looks like. Together
         * they describe a tracker that was near the user, and then still near
         * them much later - which is the only pattern a phone can honestly call
         * suspicious.
         */
        fun summarise(sightings: List<FollowMeLog.Record.Sighting>): List<WatchedTracker> =
            sightings
                .groupBy { it.trackerId }
                .map { (id, rows) ->
                    val windows = rows.map { it.atMs / Tuning.FOLLOW_WINDOW_MS }.distinct().size
                    val first = rows.minOf { it.atMs }
                    val last = rows.maxOf { it.atMs }
                    WatchedTracker(
                        id = id,
                        shortId = shortenAddress(id),
                        // Rows for one tracker can in principle disagree if a
                        // signature matched by a different rule on a later
                        // sighting; the most recent reading wins.
                        type = rows.maxBy { it.atMs }.type,
                        windows = windows,
                        firstSeenMs = first,
                        lastSeenMs = last,
                        flagged = windows >= Tuning.FOLLOW_MIN_WINDOWS &&
                            last - first >= Tuning.FOLLOW_MIN_SPAN_MS,
                    )
                }
                .sortedWith(
                    compareByDescending<WatchedTracker> { it.flagged }
                        .thenByDescending { it.lastSeenMs },
                )
    }
}

/**
 * Builds the engine, loads the log once, and flushes on a tick and on leaving
 * the foreground.
 *
 * The background flush is the important one: [Tuning.FOLLOW_FLUSH_MS] of
 * buffered sightings would otherwise be lost when the user pockets the phone,
 * and those are exactly the sightings from the end of a walk.
 */
@Composable
fun rememberFollowMe(userLocation: Location?): FollowMeEngine {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val engine = remember { FollowMeEngine(context.applicationContext, scope) }

    engine.updateLocation(userLocation)

    LaunchedEffect(engine) { engine.load() }

    LaunchedEffect(engine) {
        while (true) {
            delay(Tuning.FOLLOW_FLUSH_MS)
            engine.flush()
        }
    }

    val processOwner = ProcessLifecycleOwner.get()
    DisposableEffect(processOwner, engine) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                scope.launch { engine.flush() }
            }
        }
        processOwner.lifecycle.addObserver(observer)
        onDispose { processOwner.lifecycle.removeObserver(observer) }
    }

    return engine
}
