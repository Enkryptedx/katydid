package com.katydid.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Where one state's download is, for the row. */
sealed interface StateMapStatus {
    data object NotInstalled : StateMapStatus
    data object Installed : StateMapStatus
    data class Downloading(val bytesOnDisk: Long, val total: Long) : StateMapStatus {
        val fraction: Float get() = StateMapPolicy.fraction(bytesOnDisk, total)
    }
    /** Verifying the SHA-256 after the last byte, which takes a few seconds. */
    data object Verifying : StateMapStatus
    /** A resumable partial is on disk; the row offers Resume. */
    data class Paused(val bytesOnDisk: Long, val total: Long, val reason: String) : StateMapStatus
    data class Failed(val reason: String) : StateMapStatus
}

/**
 * Downloads one state archive the way the owner specified: only on a tap,
 * WiFi by default, size shown and space checked first, resumable after a
 * drop, written beside any installed map, hashed, and only then installed.
 */
class StateMapDownloader(
    private val store: StateMapStore,
    private val network: () -> NetworkState,
    /** "Never use the internet" from Settings; read at every start. */
    private val offlineOnly: () -> Boolean = { false },
) {
    data class NetworkState(val online: Boolean, val metered: Boolean)

    /**
     * Runs the transfer on IO and reports through [onStatus] (called on the
     * caller's dispatcher is NOT guaranteed; the composable wrapper hops to
     * main). Honors cancellation at every chunk: a cancelled download keeps
     * its `.part` so it can resume.
     */
    suspend fun download(
        entry: StateMapEntry,
        allowMetered: Boolean,
        onStatus: (StateMapStatus) -> Unit,
    ): StateMapStatus = withContext(Dispatchers.IO) {
        if (offlineOnly()) {
            // Before the network is even asked. The part on disk is kept.
            return@withContext fail(entry, Settings.BLOCKED_BY_OFFLINE, onStatus, keepPartial = true)
        }
        val net = network()
        val check = StateMapPolicy.startCheck(
            entry = entry,
            partialBytes = store.partialBytes(entry),
            freeBytes = store.usableBytes(),
            online = net.online,
            metered = net.metered,
            allowMetered = allowMetered,
        )
        // None of these three has touched the file, so none of them may
        // delete it: tapping Resume with no signal used to throw away a
        // half-finished map. keepPartial is explicit on each so a later edit
        // cannot drop it by taking the default.
        when (check) {
            is StateMapPolicy.StartCheck.Offline ->
                return@withContext fail(entry, "No internet connection.", onStatus, keepPartial = true)
            is StateMapPolicy.StartCheck.MeteredNetwork ->
                return@withContext fail(
                    entry,
                    "Waiting for WiFi. This download is ${StateMapCatalog.sizeLabel(entry.sizeBytes)}.",
                    onStatus,
                    keepPartial = true,
                )
            is StateMapPolicy.StartCheck.NotEnoughSpace ->
                return@withContext fail(
                    entry,
                    "Not enough free space: needs ${StateMapCatalog.sizeLabel(check.neededBytes)}, " +
                        "${StateMapCatalog.sizeLabel(check.freeBytes)} free.",
                    onStatus,
                    keepPartial = true,
                )
            StateMapPolicy.StartCheck.Ok -> Unit
        }

        val part = store.partFile(entry)
        var from = store.partialBytes(entry)
        onStatus(StateMapStatus.Downloading(from, entry.sizeBytes))

        var conn: HttpURLConnection? = null
        try {
            conn = (URL(entry.url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 30_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Katydid state maps")
                if (from > 0L) setRequestProperty("Range", "bytes=$from-")
            }
            val status = conn.responseCode
            val decision = StateMapPolicy.resumeDecision(
                requestedFrom = from,
                httpStatus = status,
                contentRange = conn.getHeaderField("Content-Range"),
                contentLength = conn.contentLengthLong,
                expectedTotal = entry.sizeBytes,
            )
            val append = when (decision) {
                is StateMapPolicy.Resume.Append -> true
                StateMapPolicy.Resume.Restart -> {
                    store.discardPartial(entry)
                    from = 0L
                    false
                }
                is StateMapPolicy.Resume.Refuse -> {
                    if (status == 404) {
                        return@withContext fail(entry, "Not published yet (HTTP 404).", onStatus, keepPartial = true)
                    }
                    return@withContext fail(entry, "Download refused: ${decision.reason}.", onStatus, keepPartial = true)
                }
            }

            var onDisk = from
            conn.inputStream.use { input ->
                FileOutputStream(part, append).use { out ->
                    val buffer = ByteArray(1 shl 16)
                    var sinceReport = 0L
                    while (true) {
                        ensureActive()
                        // The master switch, inside the loop: flipping it on
                        // mid-transfer stops here, and the part is kept.
                        OfflineSwitch.checkInLoop()
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        onDisk += n
                        sinceReport += n
                        // Hard stop: a server that keeps sending past the
                        // catalog size is not sending the file the catalog
                        // describes.
                        if (onDisk > entry.sizeBytes) {
                            return@withContext fail(entry, "Server sent more than the catalog size.", onStatus)
                        }
                        if (sinceReport >= REPORT_EVERY_BYTES) {
                            sinceReport = 0L
                            onStatus(StateMapStatus.Downloading(onDisk, entry.sizeBytes))
                        }
                    }
                    out.fd.sync()
                }
            }
            // A clean EOF short of the catalog size is still a dropped
            // connection (a proxy or a 1.0 server closes without an error).
            // Keep the part and offer Resume rather than hashing a stub.
            if (onDisk < entry.sizeBytes) {
                val paused = StateMapStatus.Paused(onDisk, entry.sizeBytes, "Connection dropped")
                onStatus(paused)
                return@withContext paused
            }
        } catch (e: CancellationException) {
            // The user's Cancel, or the screen went away: keep the part for
            // Resume and say so.
            val kept = store.partialBytes(entry)
            val why = if (e is OfflineSwitch.StoppedBySwitch || OfflineSwitch.on) OfflineSwitch.STOPPED else "Cancelled"
            onStatus(StateMapStatus.Paused(kept, entry.sizeBytes, why))
            throw e
        } catch (e: IOException) {
            // A dropped connection: the part stays, the row offers Resume.
            val kept = store.partialBytes(entry)
            val paused = StateMapStatus.Paused(kept, entry.sizeBytes, "Connection dropped")
            onStatus(paused)
            return@withContext paused
        } finally {
            conn?.disconnect()
        }

        onStatus(StateMapStatus.Verifying)
        return@withContext when (val verdict = store.promote(entry)) {
            StateMapStore.Verdict.Installed -> StateMapStatus.Installed.also(onStatus)
            StateMapStore.Verdict.Missing -> fail(entry, "The download vanished before it could be checked.", onStatus)
            is StateMapStore.Verdict.WrongSize ->
                fail(entry, "Size check failed (${verdict.actual} of ${verdict.expected} bytes). The file was deleted.", onStatus)
            is StateMapStore.Verdict.WrongHash ->
                fail(entry, "SHA-256 check failed. The file was deleted; the map you had is unchanged.", onStatus)
            is StateMapStore.Verdict.IoFailure -> fail(entry, verdict.reason, onStatus, keepPartial = true)
        }
    }

    private fun fail(
        entry: StateMapEntry,
        reason: String,
        onStatus: (StateMapStatus) -> Unit,
        keepPartial: Boolean = false,
    ): StateMapStatus {
        if (!keepPartial) store.discardPartial(entry)
        return StateMapStatus.Failed(reason).also(onStatus)
    }

    companion object {
        const val REPORT_EVERY_BYTES = 512L * 1024

        /** Reads the live network state. ACCESS_NETWORK_STATE is already declared. */
        fun networkState(context: Context): NetworkState {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return NetworkState(online = false, metered = true)
            val caps = runCatching { cm.getNetworkCapabilities(cm.activeNetwork) }.getOrNull()
                ?: return NetworkState(online = false, metered = true)
            val online = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            // isActiveNetworkMetered honours the user's own "metered" setting
            // on a hotspot, which the transport type alone would miss.
            val metered = runCatching { cm.isActiveNetworkMetered }.getOrDefault(true)
            return NetworkState(online = online, metered = metered)
        }
    }
}

/**
 * Compose-facing state for the map list: one status per state code, the
 * running job (one at a time), and the actions the rows call.
 */
class StateMapsState internal constructor(
    val store: StateMapStore,
    internal val downloader: StateMapDownloader,
) {
    val status = mutableStateMapOf<String, StateMapStatus>()

    /** Bumped whenever an archive is installed or deleted, so the map reloads its sources. */
    var installedRevision by mutableStateOf(0)
        internal set

    internal var job: Job? = null
    internal var activeCode: String? = null

    val isBusy: Boolean get() = job?.isActive == true

    internal var launch: (StateMapEntry, Boolean) -> Unit = { _, _ -> }

    fun refresh() {
        for (entry in StateMapCatalog.available) {
            val current = status[entry.code]
            // Do not stamp over a live transfer.
            if (current is StateMapStatus.Downloading || current is StateMapStatus.Verifying) continue
            val partial = store.partialBytes(entry)
            status[entry.code] = when {
                store.isInstalled(entry) -> StateMapStatus.Installed
                // A refused start (offline, metered, no space) keeps its part;
                // the row says why AND how much is kept, and offers Resume.
                partial > 0L && current is StateMapStatus.Failed ->
                    StateMapStatus.Paused(partial, entry.sizeBytes, current.reason)
                partial > 0L -> StateMapStatus.Paused(partial, entry.sizeBytes, "Resume")
                current is StateMapStatus.Failed -> current
                else -> StateMapStatus.NotInstalled
            }
        }
    }

    /** Only ever called from a tap. */
    fun download(entry: StateMapEntry, allowMetered: Boolean = false) = launch(entry, allowMetered)

    fun cancel() {
        // Cancel is the whole run: a "Download all" in progress must not
        // carry on with the next state after the user stopped this one.
        queue = emptyList()
        job?.cancel()
    }

    fun delete(entry: StateMapEntry) {
        if (activeCode == entry.code) cancel()
        store.delete(entry)
        refresh()
        installedRevision++
    }

    /** Delete ONE version of a state (any version, published or older). */
    fun deleteVersion(code: String, versionDate: String) {
        if (activeCode == code) cancel()
        store.deleteVersion(code, versionDate)
        refresh()
        installedRevision++
    }

    /**
     * Make this version the one the map opens for its state.
     *
     * The fingerprint check hashes a file of 100 MB or more, so it runs on
     * IO with "Checking the map" shown meanwhile; the choice is recorded
     * first, the verdict goes to the store's bad list, and openable() -
     * the SAME call the map uses - then names the version in use. What the
     * notice says and what the map draws cannot disagree.
     */
    fun choose(code: String, versionDate: String) {
        val v = store.versions(code).firstOrNull { it.versionDate == versionDate } ?: return
        store.choose(code, versionDate)
        checking = code
        fallbackNotice = null
        scope?.launch {
            withContext(Dispatchers.IO) { store.verify(v) }
            checking = null
            noteFallback(code)
            installedRevision++
        }
    }

    /** The state whose file is being hashed right now, for the row to say "Checking the map". */
    var checking by mutableStateOf<String?>(null)

    /** Reads openable() and sets the notice if a fallback is in effect. */
    internal fun noteFallback(code: String) {
        fallbackNotice = store.openable(code)?.fellBackFrom?.let { bad ->
            val using = store.openable(code)!!.using
            "The ${StateMapsScreenWording.versionName(bad.versionDate)} version of $code did not pass its check, " +
                "so the ${StateMapsScreenWording.versionName(using.versionDate)} version is in use instead."
        }
    }

    /**
     * The map could not open this state's file. Mark the version it was
     * trying bad, so the next sync falls back to another and the screen
     * says so. Called from the map's own failure path, not only from Use.
     */
    fun mapFailedToOpen(code: String) {
        val using = store.openable(code)?.using ?: return
        store.markBad(code, using.versionDate)
        noteFallback(code)
        installedRevision++
    }

    /** Runs the legacy-file migration once per process, off the main thread. */
    fun migrateOnStart() {
        scope?.launch {
            val moved = withContext(Dispatchers.IO) { store.migrateLegacy() }
            if (moved.isNotEmpty()) {
                refresh()
                installedRevision++
            }
            migrated = true
        }
    }

    /** True once migrateOnStart has finished; the screen waits for it before listing. */
    var migrated by mutableStateOf(false)

    internal var scope: kotlinx.coroutines.CoroutineScope? = null

    /** Set when the chosen version failed and another was used. Cleared by the UI. */
    var fallbackNotice by mutableStateOf<String?>(null)

    /** Result of the last Load a copy / Save a copy, for the row to say. */
    var copyNotice by mutableStateOf<String?>(null)

    /** Queue for "Download all": codes still to fetch, in order. */
    internal var queue: List<StateMapEntry> = emptyList()
    internal var queueMetered: Boolean = false

    /**
     * Debug builds only: narrows the "Download all" queue to a few codes, so
     * Cancel, Resume and the master switch can be driven on small states
     * instead of 8.4 GB. Set by dropping codes in `files/debug-states`;
     * absent on a release build and absent unless the file exists.
     */
    internal var queueLimit: () -> Set<String>? = { null }

    /** Every published state not yet installed at its current version, in catalog order. */
    fun missing(): List<StateMapEntry> {
        val all = StateMapCatalog.available.filter { !store.isInstalled(it) }
        val only = queueLimit()
        return if (only.isNullOrEmpty()) all else all.filter { it.code in only }
    }

    /** Starts the queue; each download runs through the same path as a single tap. */
    fun downloadAll(allowMetered: Boolean) {
        val todo = missing()
        if (todo.isEmpty() || isBusy) return
        queue = todo.drop(1)
        queueMetered = allowMetered
        launch(todo.first(), allowMetered)
    }
}

@Composable
fun rememberStateMaps(): StateMapsState {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val state = remember {
        val store = StateMapStore(context)
        StateMapsState(store, StateMapDownloader(store, { StateMapDownloader.networkState(context) }, { Settings.offlineOnly(context) }))
            .also { it.scope = scope; it.refresh(); it.migrateOnStart() }
    }
    state.scope = scope
    state.queueLimit = {
        if (!BuildConfig.DEBUG) {
            null
        } else {
            runCatching {
                val file = java.io.File(context.filesDir, "debug-states")
                if (!file.exists()) {
                    null
                } else {
                    file.readText().split(Regex("[^A-Za-z]+"))
                        .filter { it.length == 2 }
                        .map { it.uppercase() }
                        .toSet()
                        .ifEmpty { null }
                }
            }.getOrNull()
        }
    }
    state.launch = { entry, allowMetered ->
        if (!state.isBusy) {
            state.activeCode = entry.code
            // The download job ends BEFORE the queue is continued: the old
            // code called launch(next) from inside this job, while it was
            // still active, so isBusy was true and the second state of
            // "Download all" never started. The continuation now runs in a
            // sibling coroutine that waits for this job to finish.
            val job = scope.launch {
                try {
                    val result = state.downloader.download(entry, allowMetered) { s ->
                        scope.launch { state.status[entry.code] = s }
                    }
                    if (result is StateMapStatus.Installed) state.installedRevision++
                } finally {
                    state.activeCode = null
                    state.refresh()
                }
            }
            state.job = job
            OfflineSwitch.register(job)
            scope.launch {
                job.join()
                // The switch empties the queue as well as stopping the job.
                if (OfflineSwitch.on) state.queue = emptyList()
                // Continue only after a success; a failure (no WiFi, no space)
                // or Cancel (which empties the queue) stops the run so the
                // same reason is not repeated for every state.
                val next = state.queue.firstOrNull()
                if (next != null && state.status[entry.code] == StateMapStatus.Installed) {
                    state.queue = state.queue.drop(1)
                    state.launch(next, state.queueMetered)
                } else {
                    state.queue = emptyList()
                }
            }
        }
    }
    return state
}
