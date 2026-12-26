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

    /**
     * True once this app session has opened the envelope.
     *
     * Enabled-but-locked is the normal state on every app start. Nothing in
     * [trackers] is populated until this flips, because there is nothing to
     * populate it from: the records cannot be decrypted without the key the
     * user's secret releases.
     */
    var unlocked by mutableStateOf(false)
        internal set

    /** Which secret to ask for. Null until the lock file has been read. */
    var lockKind by mutableStateOf<FollowMeSecret.Kind?>(null)
        internal set

    /** Whether a recovery code was generated at setup. */
    var hasRecovery by mutableStateOf(false)
        internal set

    /** Epoch millis until which further attempts are refused. Zero means now. */
    var waitUntilMs by mutableStateOf(0L)
        internal set

    /** Running wrong-guess count, so the screen can warn before the penalty bites. */
    var failures by mutableStateOf(0)
        internal set

    /** What to tell the user after a failed attempt. Cleared on the next try. */
    var unlockError by mutableStateOf<String?>(null)
        internal set

    /**
     * The freshly generated recovery code, held for exactly as long as the
     * "write this down" screen is up.
     *
     * This is the only place it ever exists outside the user's own notes: it is
     * never written to disk, never logged, and dropped from memory as soon as
     * they acknowledge it. Losing it after that point means it is gone, which
     * is what "shown once" has to mean to be worth saying.
     */
    var recoveryCode by mutableStateOf<String?>(null)
        internal set

    /** Flagged first, then by most recent sighting. */
    var trackers by mutableStateOf<List<WatchedTracker>>(emptyList())
        internal set

    /**
     * The individual occasions behind [trackers], for the screen that lists
     * them.
     *
     * ## Why this is here and what it is not
     *
     * This is a **read-only surfacing of data the engine already holds
     * decrypted in memory** ([FollowMeEngine.lastSightings]) and already hands
     * to the evidence report. It changes nothing about what is detected, what
     * is written, what is flagged, or what leaves the phone - the timeline
     * strip and the occasion list on the Following me screen simply had no way
     * to read what the summary above them was computed from.
     *
     * It follows the same lifecycle as everything else here: empty until the
     * secret unlocks the log, and cleared the moment it re-locks or the
     * feature is switched off. Nothing extra is persisted.
     */
    var sightings by mutableStateOf<List<FollowMeLog.Record.Sighting>>(emptyList())
        internal set

    /** Where the encryption key actually lives on this phone. */
    var backing by mutableStateOf(FollowMeCrypto.Backing.UNKNOWN)
        internal set

    /** True while a wipe or a toggle is in flight, so buttons can't double-fire. */
    var busy by mutableStateOf(false)
        internal set

    /** True while the report is being drawn, so the send button can't double-fire. */
    var sharing by mutableStateOf(false)
        internal set

    /** What went wrong with the last send attempt, if anything. */
    var shareError by mutableStateOf<String?>(null)
        internal set

    /** When a copy was last sent, from the send marker in the log. Null: never. */
    var lastSendAtMs by mutableStateOf<Long?>(null)
        internal set

    /**
     * True when something is flagged that the last sent copy did not cover.
     *
     * Either a newly flagged tracker, or more occasions on one that was already
     * flagged when the last copy went out. With no send on record, anything
     * flagged counts as new.
     */
    var newEvidence by mutableStateOf(false)
        internal set

    /**
     * A fingerprint of the current flagged set and its occasion counts.
     *
     * Compared against [dismissedSignature] so that dismissing the nudge hides
     * it for *this* evidence rather than for good: the moment the counts move
     * again, the fingerprint changes and the prompt is allowed back.
     */
    var evidenceSignature by mutableStateOf("")
        internal set

    /**
     * The fingerprint the user last dismissed. Session state on purpose - a
     * dismissal is "not right now", and it would be wrong to carry that across
     * days in a file the user never agreed to have one written in.
     */
    var dismissedSignature by mutableStateOf<String?>(null)
        internal set

    val flaggedCount: Int get() = trackers.count { it.flagged }

    /** Whether the reminder prompt should be on screen right now. */
    val nudgeVisible: Boolean
        get() = newEvidence && evidenceSignature.isNotEmpty() &&
            evidenceSignature != dismissedSignature

    /** A report needs something to report on. */
    val canSend: Boolean get() = unlocked && flaggedCount > 0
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
    private val appContext = context.applicationContext
    private val log = FollowMeLog(appContext)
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

    /**
     * The most recent NON-null fix, kept only for the debug injector.
     *
     * [lastLocation] is allowed to fall back to null - the grant can be
     * revoked, the provider can drop out - and that is correct for the real
     * path, which records a sighting with no position rather than a guessed
     * one. But it means a debug occasion added a moment later has nothing to
     * place itself at, and the first version of the injector filled that gap
     * with a hard-coded constant in central London. The result was a test
     * report showing a phone crossing the Atlantic four times in ninety
     * minutes, in a document whose entire purpose is to be believed.
     *
     * So the injector gets its own sticky copy of the last real fix instead.
     * Written only in debug builds and read only by [injectDebugSighting];
     * nothing on the real sighting path ever looks at it.
     */
    @Volatile
    private var debugLastKnownFix: Location? = null

    /** Guards both collections below against the radio-callback threads. */
    private val lock = Any()

    /**
     * Sightings buffered for the next flush, keyed by tracker and window so a
     * second sighting in the same window replaces rather than appends.
     */
    private val pending = LinkedHashMap<String, FollowMeLog.Record.Sighting>()

    /**
     * The decrypted record set from the last read, held in ordinary memory.
     *
     * This is what the evidence report is built from, which is why generating
     * one re-reads no file and decrypts nothing a second time. It is the same
     * data the watch list on screen is already showing, dies with the process
     * like everything else in this app, and is dropped on re-lock.
     */
    @Volatile
    private var lastSightings: List<FollowMeLog.Record.Sighting> = emptyList()

    @Volatile
    private var lastConsentAtMs: Long? = null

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
        // Debug-only side record, and deliberately NOT part of the real
        // sighting path: lastLocation keeps its exact previous semantics, and
        // this line compiles out of a release build entirely.
        if (BuildConfig.DEBUG && location != null) debugLastKnownFix = location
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
            // While locked these pile up in memory and land on disk at the
            // first flush after an unlock, rather than being thrown away. The
            // buffer is ordinary process memory with the app's usual
            // zero-retention behaviour - it dies with the process - and is
            // bounded so a day left open in a dense area cannot grow it without
            // limit. See Tuning.FOLLOW_LOCKED_BUFFER_MAX.
            if (pending.size >= Tuning.FOLLOW_LOCKED_BUFFER_MAX) return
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

    /**
     * Reads what can be known without the secret, and the records if unlocked.
     *
     * Safe to call while locked, and does the honest thing then: the setting,
     * the kind of secret to ask for and the penalty state are all readable from
     * outside the envelope, and the watched list stays empty because it cannot
     * be anything else.
     */
    suspend fun load() {
        val enabled = withContext(Dispatchers.IO) { log.isEnabled() }
        state.enabled = enabled
        if (!enabled) {
            state.trackers = emptyList()
            state.unlocked = false
            state.lockKind = null
            state.hasRecovery = false
            synchronized(lock) {
                pending.clear()
                recorded.clear()
            }
            return
        }
        withContext(Dispatchers.IO) {
            val lockInfo = FollowMeSecret.readLock(appContext)
            val backing = FollowMeCrypto.backing()
            val wait = FollowMeSecret.throttleUntil(appContext)
            val fails = FollowMeSecret.failureCount(appContext)
            withContext(Dispatchers.Main) {
                state.lockKind = lockInfo?.kind
                state.hasRecovery = lockInfo?.hasRecovery == true
                state.backing = backing
                state.waitUntilMs = wait
                state.failures = fails
            }
        }
        state.unlocked = log.unlocked
        if (!log.unlocked) {
            state.trackers = emptyList()
            return
        }
        val records = withContext(Dispatchers.IO) { log.read() }
        adopt(records)
    }

    /**
     * Sets up the lock and turns the feature on, in that order.
     *
     * The lock comes first because the data key is its product: there is no
     * window, however brief, in which records exist under a key the secret does
     * not gate. A failure here leaves the feature off rather than half-on.
     *
     * Runs off the main thread - the KDF is deliberately about a second of work.
     */
    fun setUp(secret: String, kind: FollowMeSecret.Kind, withRecovery: Boolean) {
        state.busy = true
        scope.launch {
            val created = withContext(Dispatchers.IO) {
                FollowMeSecret.create(appContext, secret, kind, withRecovery)
            }
            if (created == null) {
                state.unlockError = "Could not set up the lock on this phone."
                state.busy = false
                return@launch
            }
            withContext(Dispatchers.IO) {
                log.enable(System.currentTimeMillis(), created.dek)
            }
            synchronized(lock) {
                pending.clear()
                recorded.clear()
            }
            state.recoveryCode = created.recoveryCode
            state.unlockError = null
            load()
            state.busy = false
        }
    }

    /** Drops the shown-once recovery code from memory. */
    fun acknowledgeRecovery() {
        state.recoveryCode = null
    }

    /**
     * Attempts an unlock with what the user typed.
     *
     * @param viaRecovery true when this is the off-phone recovery code rather
     *   than the code or safe word.
     */
    fun unlock(entry: String, viaRecovery: Boolean) {
        state.busy = true
        state.unlockError = null
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                FollowMeSecret.unlock(appContext, entry, viaRecovery)
            }
            when (result) {
                is FollowMeSecret.UnlockResult.Success -> {
                    log.useKey(result.dek)
                    state.waitUntilMs = 0L
                    state.failures = 0
                    // Any report left in cache from a previous session goes
                    // now: the share it was written for has long finished, and
                    // this is the first moment it is safe to remove.
                    withContext(Dispatchers.IO) { FollowMeReport.clearCache(appContext) }
                    load()
                    // Anything heard while locked is on disk from here.
                    flush()
                }
                is FollowMeSecret.UnlockResult.Wrong -> {
                    state.failures = result.fails
                    state.waitUntilMs = result.waitUntilMs
                    state.unlockError = if (viaRecovery) {
                        "That recovery code does not open this record."
                    } else {
                        "That is not the right " +
                            if (state.lockKind == FollowMeSecret.Kind.PIN) "code." else "safe word."
                    }
                }
                is FollowMeSecret.UnlockResult.Throttled -> {
                    state.waitUntilMs = result.waitUntilMs
                    state.unlockError = "Too many tries. Wait before trying again."
                }
                FollowMeSecret.UnlockResult.Unavailable -> {
                    state.unlockError =
                        if (viaRecovery) "No recovery code was set up for this record."
                        else "This record cannot be opened on this phone."
                }
            }
            state.busy = false
        }
    }

    /**
     * Forgets the key, leaving the records where they are.
     *
     * Called when the app leaves the foreground, which is the part that makes
     * the lock mean something to somebody holding the phone: coming back to
     * Katydid costs the secret again, every time. Nothing is deleted and
     * nothing is lost - buffered sightings stay buffered and land at the next
     * flush after the next unlock.
     */
    fun relock() {
        log.forgetKey()
        state.unlocked = false
        state.trackers = emptyList()
        state.unlockError = null
        state.recoveryCode = null
        state.shareError = null
        state.newEvidence = false
        state.evidenceSignature = ""
        state.dismissedSignature = null
        state.lastSendAtMs = null
        lastSightings = emptyList()
        state.sightings = emptyList()
        lastConsentAtMs = null
    }

    /** Hides the reminder for the evidence as it stands right now. */
    fun dismissNudge() {
        state.dismissedSignature = state.evidenceSignature
    }

    /**
     * Writes a synthetic tracker that crosses the flag threshold. Debug only.
     *
     * ## Why this exists
     *
     * The end of this feature - generating the PDF and handing it to the share
     * sheet - can only be reached once something is actually flagged, and
     * flagging honestly requires a real separated tag near the phone for over
     * half an hour. That makes the last and most important screen in the
     * feature the one nobody can look at on demand, which is how a broken
     * export ships unnoticed.
     *
     * ## What it does not do
     *
     * It does not touch the detection criteria. The records it writes go in
     * through the same [FollowMeLog.append] as every real sighting and are then
     * judged by the same unmodified [summarise] thresholds - the tracker is
     * flagged because it genuinely satisfies
     * [Tuning.FOLLOW_MIN_WINDOWS] and [Tuning.FOLLOW_MIN_SPAN_MS], not because
     * anything was waived for it. So what the test exercises is the real
     * pipeline, and "Send somewhere safe" lighting up afterwards is evidence
     * that the real path works.
     *
     * It is also an ordinary record in every other respect: it sits in the
     * encrypted log, needs the secret like everything else, is wiped by "Clear
     * history", and ages out after [Tuning.FOLLOW_RETENTION_MS] on its own.
     *
     * ## The gate
     *
     * [BuildConfig.DEBUG] is checked here *and* at the call site. The caller's
     * check is what keeps the control off the screen; this one is what makes
     * the capability absent from a release build even if a future edit forgets
     * the first.
     */
    fun injectDebugSighting() {
        if (!BuildConfig.DEBUG) return
        if (state.enabled != true || !log.unlocked || state.busy) return

        state.busy = true
        scope.launch {
            val now = System.currentTimeMillis()
            // Live fix if there is one, otherwise the last real fix this
            // session saw. If neither exists the occasions carry no position
            // at all - which is what the report already renders honestly as
            // "no position fix" - rather than a made-up coordinate.
            val fix = lastLocation ?: debugLastKnownFix
            val baseLat = fix?.latitude
            val baseLon = fix?.longitude
            val sightings = (0 until DEBUG_OCCASIONS).map { i ->
                // Oldest first, ending a couple of minutes ago. Spaced well
                // past the window size so each lands in a distinct bucket, and
                // spanning comfortably more than the minimum.
                val at = now - DEBUG_NEWEST_AGE_MS -
                    ((DEBUG_OCCASIONS - 1 - i) * DEBUG_GAP_MS)
                // One occasion deliberately carries no position, so the report
                // and the map both get their "no fix" path exercised rather
                // than only the happy one. A null base does the same for all
                // of them, via the safe call below.
                val blind = i == DEBUG_BLIND_INDEX
                FollowMeLog.Record.Sighting(
                    trackerId = DEBUG_TRACKER_ID,
                    type = TrackerType.APPLE_FIND_MY,
                    atMs = at,
                    latitude = if (blind) null else baseLat?.plus(i * DEBUG_DRIFT_DEG),
                    longitude = if (blind) null else baseLon?.plus(i * DEBUG_DRIFT_DEG),
                )
            }

            val records = withContext(Dispatchers.IO) { log.append(sightings, now) }
            adopt(records)
            state.busy = false
        }
    }

    /**
     * Builds the evidence report and hands it to the phone's own share sheet.
     *
     * One tap by design: the section had to be unlocked with the secret to get
     * here at all, so putting a second confirmation in front of the send would
     * be asking the same question twice. The share sheet itself is the
     * confirmation - nothing leaves until the user picks an app in it.
     *
     * @param context the Activity context, so the chooser opens in this task
     *   rather than a new one. See [FollowMeReport.launch].
     */
    fun shareReport(context: Context) {
        if (!log.unlocked || state.sharing) return
        val flagged = state.trackers.filter { it.flagged }
        if (flagged.isEmpty()) {
            state.shareError = "There is nothing flagged to send yet."
            return
        }

        state.sharing = true
        state.shareError = null
        scope.launch {
            val byTracker = lastSightings.groupBy { it.trackerId }
            val subjects = flagged.map { tracker ->
                FollowMeReport.Subject(
                    tracker = tracker,
                    sightings = byTracker[tracker.id].orEmpty(),
                )
            }
            val others = state.trackers.count { !it.flagged }
            val now = System.currentTimeMillis()

            val chooser = withContext(Dispatchers.IO) {
                FollowMeReport.buildShareIntent(
                    context = appContext,
                    subjects = subjects,
                    otherTrackersSeen = others,
                    consentAtMs = lastConsentAtMs,
                    nowMs = now,
                )
            }
            if (chooser == null) {
                state.shareError = "Could not create the report on this phone."
                state.sharing = false
                return@launch
            }
            if (!FollowMeReport.launch(context, chooser)) {
                state.shareError = "No app on this phone offered to send a file."
                state.sharing = false
                return@launch
            }

            // Recorded once the sheet is up rather than on a delivery
            // confirmation, because there is no delivery confirmation to wait
            // for - the app the user picks never reports back. Marking it here
            // means a cancelled share counts as sent and the nudge goes quiet;
            // the alternative is nagging somebody who did send a copy, which is
            // the worse of the two for this feature.
            val records = withContext(Dispatchers.IO) {
                log.recordSend(now, flagged.associate { it.id to it.windows })
            }
            adopt(records)
            state.sharing = false
        }
    }

    /**
     * Writes buffered sightings. No-op when there is nothing new, so this is
     * safe to call on a tick.
     */
    suspend fun flush() {
        if (state.enabled != true || !log.unlocked) return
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
     * Turns the feature off, wiping the log, the lock and the hardware key.
     *
     * Gated on the session being unlocked, which is the third of the three
     * actions Stage B puts behind the secret. The storage layer enforces it as
     * well as this guard does - see [FollowMeLog.disableAndWipe] - so removing
     * the check here would not open a path.
     */
    fun disable() {
        if (!log.unlocked) return
        state.busy = true
        scope.launch {
            synchronized(lock) {
                pending.clear()
                recorded.clear()
            }
            withContext(Dispatchers.IO) {
                log.disableAndWipe()
                FollowMeReport.clearCache(appContext)
            }
            state.enabled = false
            state.unlocked = false
            state.lockKind = null
            state.hasRecovery = false
            state.trackers = emptyList()
            state.newEvidence = false
            state.evidenceSignature = ""
            state.dismissedSignature = null
            state.lastSendAtMs = null
            lastSightings = emptyList()
            state.sightings = emptyList()
            lastConsentAtMs = null
            state.busy = false
        }
    }

    /** Wipes every sighting, leaving the feature on. Needs the secret. */
    fun clearHistory() {
        if (!log.unlocked) return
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

    /** Wipes one tracker. Needs the secret. */
    fun forget(trackerId: String) {
        if (!log.unlocked) return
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
        lastSightings = sightings
        lastConsentAtMs = records.filterIsInstance<FollowMeLog.Record.Consent>()
            .firstOrNull()?.atMs

        val trackers = summarise(sightings)
        state.trackers = trackers
        // Same decrypted set the summary and the report are built from.
        state.sightings = sightings

        val send = records.filterIsInstance<FollowMeLog.Record.Send>().maxByOrNull { it.atMs }
        state.lastSendAtMs = send?.atMs
        state.evidenceSignature = signatureOf(trackers)
        state.newEvidence = hasNewEvidence(trackers, send)
    }

    private companion object {

        // ---- the debug-only test sighting. See injectDebugSighting. ----

        /**
         * A plausible static-looking address, so the row and the report render
         * exactly as a real one would - the UI only ever shows the last two
         * octets, and a fake like "TE:ST" would not survive [shortenAddress].
         */
        const val DEBUG_TRACKER_ID = "D4:1A:9C:3B:7E:A2"

        /** Five occasions, against a threshold of three. */
        const val DEBUG_OCCASIONS = 5

        /**
         * 13 minutes apart: comfortably more than the 5-minute window, so no
         * two sightings collapse into one bucket, and 4 x 13 = 52 minutes of
         * span against a 30-minute minimum.
         */
        const val DEBUG_GAP_MS = 13L * 60L * 1000L

        /** The newest sighting lands 2 minutes ago, so "last seen" reads live. */
        const val DEBUG_NEWEST_AGE_MS = 2L * 60L * 1000L

        /** Which of the five carries no position fix. */
        const val DEBUG_BLIND_INDEX = 2

        /** ~15 m per step, so the points read as a short walk rather than a pin. */
        const val DEBUG_DRIFT_DEG = 0.00014

        /**
         * Whether anything flagged is not covered by the last sent copy.
         *
         * Compares occasion counts rather than timestamps, because the count is
         * what the report actually states about each tracker. A tracker missing
         * from the marker reads as zero occasions sent, which makes a newly
         * flagged tracker and a newly-seen-again one the same comparison.
         */
        fun hasNewEvidence(
            trackers: List<WatchedTracker>,
            send: FollowMeLog.Record.Send?,
        ): Boolean {
            val flagged = trackers.filter { it.flagged }
            if (flagged.isEmpty()) return false
            val sent = send?.flagged ?: return true
            return flagged.any { (sent[it.id] ?: 0) < it.windows }
        }

        /** Stable fingerprint of the flagged set, for the dismissal check. */
        fun signatureOf(trackers: List<WatchedTracker>): String =
            trackers.filter { it.flagged }
                .sortedBy { it.id }
                .joinToString(",") { "${it.id}:${it.windows}" }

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
                // Flush, then re-lock. The order matters: anything heard during
                // this foreground session is sealed to disk first, and only
                // then is the key dropped. Coming back to the app costs the
                // secret again, which is what stops somebody who picks up the
                // unlocked phone from simply opening the tab.
                scope.launch {
                    engine.flush()
                    engine.relock()
                }
            }
        }
        processOwner.lifecycle.addObserver(observer)
        onDispose { processOwner.lifecycle.removeObserver(observer) }
    }

    return engine
}
