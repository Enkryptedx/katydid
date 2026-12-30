package com.katydid.screentest

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.WifiManager
import android.os.Build
import android.os.BatteryManager
import android.os.IBinder
import android.os.ParcelUuid
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.security.SecureRandom
import java.util.UUID

/**
 * Runs the six steps with the screen off, and reports counts.
 *
 * A foreground service because that is the only honest way to ask the question:
 * an ordinary background process would be frozen within minutes and the numbers
 * would describe Android's process limits rather than what the radio can hear.
 */
class ScreenTestService : Service() {

    companion object {
        const val ACTION_START = "com.katydid.screentest.START"
        const val ACTION_STOP = "com.katydid.screentest.STOP"
        const val CHANNEL_ID = "screen_test"
        const val NOTIFICATION_ID = 1

        /** Progress for the UI, in memory only. */
        @Volatile
        var running: Boolean = false
            private set

        @Volatile
        var statusLine: String = ""
            private set

        @Volatile
        var lastFinished: RunResults? = null

        /**
         * Set while step 6 needs the screen genuinely dimmed.
         *
         * A service cannot dim anything: screen brightness belongs to a
         * window, so the Activity watches this and turns its own brightness
         * down. If the Activity is not in front there is no window to dim,
         * which is why [appInForeground] gates the step rather than letting it
         * run against a screen at whatever brightness it happened to be.
         */
        @Volatile
        var wantsDim: Boolean = false

        /** Set by the Activity, so step 6 knows whether a window exists. */
        @Volatile
        var appInForeground: Boolean = false

        /** Shown on the start page when a step is waiting for the person. */
        @Volatile
        var waitingFor: String = ""
    }

    private var job: Job? = null

    private val MAX_RETRIES = 2

    /** Step 5 asks this often for the whole four minutes. */
    private val WIFI_ASK_EVERY_MS = 30_000L

    private var scope: CoroutineScope? = null
    private var wakeLock: PowerManager.WakeLock? = null

    /** Random per run, memory only, dropped when the run ends. */
    private var hasher: Hasher? = null

    private val scanner: BluetoothLeScanner?
        get() = (getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)
            ?.adapter?.takeIf { it.isEnabled }?.bluetoothLeScanner

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopRun()
                return START_NOT_STICKY
            }
            else -> startRun()
        }
        return START_NOT_STICKY
    }

    private fun startRun() {
        if (running) return
        running = true
        createChannel()
        startForeground(NOTIFICATION_ID, notification("Starting"))
        acquireWakeLock()
        val created = CoroutineScope(SupervisorJob())
        scope = created
        job = created.launch { runAll() }
    }

    private fun stopRun() {
        running = false
        statusLine = "Stopped"
        runCatching { job?.cancel() }
        runCatching { scope?.cancel() }
        releaseWakeLock()
        hasher = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        running = false
        releaseWakeLock()
        hasher = null
        super.onDestroy()
    }

    // -----------------------------------------------------------------
    // The run
    // -----------------------------------------------------------------

    private suspend fun runAll() {
        val salt = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val localHasher = Hasher(salt)
        hasher = localHasher

        val batteryAtStart = batteryPercent()
        val done = ArrayList<StepResult>()
        var tracker: TrackerFingerprint? = null
        var filters = Filters.forRun(null)

        // Buzzing is for the person, not for the log. Three moments need
        // them: screen off please, screen back on please, and finished.
        // A buzz between steps 3 and 4 - with the screen already off and
        // nothing to do - is just the phone talking to itself in a pocket.
        var askedForScreenOff = false

        for (step in TestPlan.steps) {
            if (!running) break

            if (step.screen == ScreenNeed.OFF) {
                if (!askedForScreenOff) {
                    askedForScreenOff = true
                    statusLine = "Step ${step.number}: turn the screen off"
                    waitingFor = "Turn the screen off to start step ${step.number}."
                    update(statusLine)
                    buzz(short = true)
                }
                val wentOff = awaitScreenOff()
                waitingFor = ""
                if (!wentOff || !running) {
                    done += notRun(step, "The screen never went off, so this step did not start.")
                    continue
                }
            }

            if (step.screen == ScreenNeed.DIM) {
                askedForScreenOff = false
                statusLine = "Step ${step.number}: screen back on, as dim as it goes"
                waitingFor = "Turn the screen back on and open the app."
                update(statusLine)
                buzz(short = false)
                awaitScreenOn()
                // A service has no window, so without the app in front there
                // is nothing to dim and the step would measure a bright screen.
                val ready = awaitForeground()
                waitingFor = ""
                if (!ready || !running) {
                    done += notRun(step, "The app was not open, so the screen could not be dimmed.")
                    continue
                }
                wantsDim = true
            }

            statusLine = "Step ${step.number} of 6: ${step.title}"
            update(statusLine)

            // A screen-off step that is interrupted gets another go, because a
            // notification waking the screen for a second should not cost a
            // two-minute measurement. Twice, and then it is recorded as what
            // it is rather than retried forever.
            var attempt = 0
            var outcome = runStep(step, filters, tracker, localHasher)
            while (
                running &&
                step.screen == ScreenNeed.OFF &&
                outcome.result.outcome == StepOutcome.INTERRUPTED &&
                attempt < MAX_RETRIES
            ) {
                attempt++
                statusLine = "Step ${step.number}: screen came on, waiting to start again"
                waitingFor = "Turn the screen off again to repeat step ${step.number}."
                update(statusLine)
                val wentOff = awaitScreenOff()
                waitingFor = ""
                if (!wentOff || !running) break
                statusLine = "Step ${step.number} of 6: ${step.title} (try ${attempt + 1})"
                update(statusLine)
                outcome = runStep(step, filters, tracker, localHasher)
            }
            if (step.screen == ScreenNeed.DIM) wantsDim = false

            val noted = if (attempt > 0 && outcome.result.outcome == StepOutcome.INTERRUPTED) {
                outcome.result.copy(
                    note = "The screen kept coming on; tried ${attempt + 1} times.",
                )
            } else {
                outcome.result
            }
            done += noted

            if (step === TestPlan.trackerPickingStep) {
                tracker = TrackerPick.choose(outcome.sightings)
                filters = Filters.forRun(tracker)
            }
        }
        wantsDim = false

        val results = RunResults(
            finishedAtMs = System.currentTimeMillis(),
            androidRelease = Build.VERSION.RELEASE ?: "?",
            sdkInt = Build.VERSION.SDK_INT,
            phoneModel = "${Build.MANUFACTURER} ${Build.MODEL}",
            batterySaverOn = batterySaverOn(),
            batteryUsedPercent = (batteryAtStart - batteryPercent()).coerceAtLeast(0),
            trackerChosen = tracker != null,
            trackerIsFilterable = filters.trackerIsFilterable,
            trackerSightings = tracker?.sightings ?: 0,
            trackerTypeLabel = (tracker?.type ?: TrackerType.UNKNOWN).label,
            trackerRssi = tracker?.medianRssi ?: 0,
            trackerTooWeak = tracker?.tooWeak ?: false,
            steps = done,
        )
        ResultsStore.save(this, results)
        lastFinished = results
        statusLine = "Finished"
        running = false
        hasher = null
        buzz(short = false)
        releaseWakeLock()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /** Says plainly how step 5's requests went, because the count is the point. */
    private fun wifiNote(step: TestStep, accepted: Int, refused: Int, stale: Int): String? {
        if (step.kind != ScanKind.WIFI) return null
        if (accepted == 0 && refused == 0) return null
        return "Asked for $accepted scan${if (accepted == 1) "" else "s"}, " +
            "$refused refused, $stale already-seen list${if (stale == 1) "" else "s"} ignored."
    }

    private fun notRun(step: TestStep, why: String) = StepResult(
        number = step.number,
        title = step.title,
        outcome = StepOutcome.NOT_RUN,
        results = 0,
        trackerResults = 0,
        distinctDevices = 0,
        longestSilentGapSeconds = step.durationMs / 1000,
        note = why,
    )

    private class StepOutput(val result: StepResult, val sightings: List<Sighting>)

    private suspend fun runStep(
        step: TestStep,
        filters: FilterSet,
        tracker: TrackerFingerprint?,
        localHasher: Hasher,
    ): StepOutput {
        val startedAt = SystemClock.elapsedRealtime()
        val counter = StepCounter(startedAt, tracker?.hashedAddress, tracker)
        val collected = ArrayList<Sighting>()
        var note: String? = null
        var failed = false

        val onSighting: (Sighting) -> Unit = { sighting ->
            counter.record(sighting)
            // Only step 1 needs to keep them, to choose the tracker.
            if (step === TestPlan.trackerPickingStep) collected += sighting
        }

        var wifiAccepted = 0
        var wifiRefused = 0
        var wifiStale = 0
        val stop: (() -> Unit)? = when (step.kind) {
            ScanKind.WIFI -> startWifi(
                localHasher,
                onSighting,
                { note = it; failed = true },
            ) { a, r, st -> wifiAccepted = a; wifiRefused = r; wifiStale = st }
            else -> startBle(step, filters, localHasher, onSighting) { note = it; failed = true }
        }

        var interrupted = false
        val endBy = startedAt + step.durationMs
        while (SystemClock.elapsedRealtime() < endBy && running) {
            delay(500)
            val wrongScreen = when (step.screen) {
                ScreenNeed.OFF -> screenIsOn()
                // Steps 1 and 6 are measurements of a phone being looked at.
                // If the screen drops out they are measuring something else.
                ScreenNeed.ON, ScreenNeed.DIM -> !screenIsOn()
            }
            if (wrongScreen) {
                interrupted = true
                break
            }
        }
        runCatching { stop?.invoke() }

        val endedAt = SystemClock.elapsedRealtime()
        val outcome = when {
            failed -> StepOutcome.FAILED
            interrupted -> StepOutcome.INTERRUPTED
            !running -> StepOutcome.NOT_RUN
            else -> StepOutcome.COMPLETED
        }
        return StepOutput(
            StepResult(
                number = step.number,
                title = step.title,
                outcome = outcome,
                results = counter.results,
                trackerResults = counter.trackerResults,
                distinctDevices = counter.distinctDevices,
                longestSilentGapSeconds = counter.longestSilentGapSeconds(endedAt),
                sameTypeResults = counter.sameTypeResults,
                note = wifiNote(step, wifiAccepted, wifiRefused, wifiStale) ?: note ?: if (interrupted) {
                    if (step.screen == ScreenNeed.OFF) {
                        "The screen came back on."
                    } else {
                        "The screen went off, so this step could not finish."
                    }
                } else {
                    null
                },
            ),
            collected,
        )
    }

    // -----------------------------------------------------------------
    // Radios
    // -----------------------------------------------------------------

    private fun startBle(
        step: TestStep,
        filters: FilterSet,
        localHasher: Hasher,
        onSighting: (Sighting) -> Unit,
        onFail: (String) -> Unit,
    ): (() -> Unit)? {
        val le = scanner ?: run {
            onFail("Bluetooth is off, or this phone reported no LE scanner.")
            return null
        }
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .setReportDelay(0)
            .build()
        val scanFilters = when (step.kind) {
            ScanKind.BLE_UNFILTERED -> emptyList()
            else -> buildFilters(filters)
        }

        if (step.kind == ScanKind.BLE_FILTERED_PENDING_INTENT) {
            val intent = Intent(this, ScanResultReceiver::class.java)
            val pending = PendingIntent.getBroadcast(
                this, 0, intent,
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            // Named, not positional: serviceDataUuids sits between the UUID
            // list and the company ID, and a positional call put the company
            // ID into the UUID list without complaint until the types moved.
            ScanResultReceiver.listener = { address, rssi, uuids, dataUuids, company ->
                onSighting(
                    Sighting(
                        hashedAddress = localHasher.hash(address),
                        atMs = SystemClock.elapsedRealtime(),
                        rssi = rssi,
                        serviceUuids = uuids,
                        serviceDataUuids = dataUuids,
                        companyId = company,
                    ),
                )
            }
            val started = runCatching { le.startScan(scanFilters, settings, pending) }
            if (started.isFailure) {
                onFail("The phone refused a PendingIntent scan: ${started.exceptionOrNull()?.javaClass?.simpleName}")
                return null
            }
            return {
                runCatching { le.stopScan(pending) }
                ScanResultReceiver.listener = null
            }
        }

        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult?) {
                val device = result ?: return
                onSighting(sightingOf(device, localHasher))
            }

            override fun onBatchScanResults(results: MutableList<ScanResult>?) {
                results?.forEach { onSighting(sightingOf(it, localHasher)) }
            }

            override fun onScanFailed(errorCode: Int) {
                onFail("The scan was refused by the system, code $errorCode.")
            }
        }
        val started = runCatching { le.startScan(scanFilters, settings, callback) }
        if (started.isFailure) {
            onFail("Could not start the scan: ${started.exceptionOrNull()?.javaClass?.simpleName}")
            return null
        }
        return { runCatching { le.stopScan(callback) } }
    }

    private fun sightingOf(result: ScanResult, localHasher: Hasher): Sighting {
        val record = result.scanRecord
        val uuids = record?.serviceUuids?.mapNotNull { shortUuid(it) } ?: emptyList()
        // Google's FEAA and several others put their ID here instead.
        val dataUuids = record?.serviceData?.keys?.mapNotNull { shortUuid(it) } ?: emptyList()
        val company = record?.manufacturerSpecificData?.let { data ->
            if (data.size() > 0) data.keyAt(0) else null
        }
        return Sighting(
            hashedAddress = localHasher.hash(result.device.address),
            atMs = SystemClock.elapsedRealtime(),
            rssi = result.rssi,
            serviceUuids = uuids,
            serviceDataUuids = dataUuids,
            companyId = company,
        )
    }

    private fun shortUuid(parcel: ParcelUuid): String? {
        val text = parcel.uuid.toString().lowercase()
        if (!text.endsWith("-0000-1000-8000-00805f9b34fb")) return null
        return text.substring(4, 8).uppercase()
    }

    private fun buildFilters(filters: FilterSet): List<ScanFilter> {
        val out = ArrayList<ScanFilter>()
        filters.serviceUuids.forEach { short ->
            runCatching {
                val uuid = UUID.fromString("0000${short.lowercase()}-0000-1000-8000-00805f9b34fb")
                val parcel = ParcelUuid(uuid)
                out += ScanFilter.Builder().setServiceUuid(parcel).build()
                // A tracker that carries its ID in service data is NOT matched
                // by setServiceUuid: the UUID never appears in the service list
                // at all. Google's FEAA works this way, so without this the
                // filtered steps would silently miss it.
                out += ScanFilter.Builder().setServiceData(parcel, ByteArray(0)).build()
            }
        }
        filters.companyIds.forEach { id ->
            runCatching {
                out += ScanFilter.Builder()
                    .setManufacturerData(id, ByteArray(0))
                    .build()
            }
        }
        return out
    }

    /**
     * Step 5.
     *
     * v1 asked for a single scan and then counted whatever arrived, which
     * conflated two different things: results Android produced for someone
     * else, and the same stale list delivered again. This asks every
     * [WIFI_ASK_EVERY_MS] for the whole step, counts how many requests were
     * accepted and refused, and only counts results the system marked as
     * **fresh**. One refusal is throttling, not a failed step.
     */
    private fun startWifi(
        localHasher: Hasher,
        onSighting: (Sighting) -> Unit,
        onFail: (String) -> Unit,
        onTally: (accepted: Int, refused: Int, staleBatches: Int) -> Unit,
    ): (() -> Unit)? {
        val wifi = getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: run {
            onFail("No WiFi service.")
            return null
        }
        var accepted = 0
        var refused = 0
        var stale = 0
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                // False means "here is the list you already had".
                val fresh = intent?.getBooleanExtra(WifiManager.EXTRA_RESULTS_UPDATED, false) ?: false
                if (!fresh) {
                    stale++
                    onTally(accepted, refused, stale)
                    return
                }
                val found = runCatching { wifi.scanResults }.getOrNull() ?: return
                found.forEach { result ->
                    onSighting(
                        Sighting(
                            hashedAddress = localHasher.hash(result.BSSID ?: return@forEach),
                            atMs = SystemClock.elapsedRealtime(),
                            rssi = result.level,
                        ),
                    )
                }
                onTally(accepted, refused, stale)
            }
        }
        registerReceiver(receiver, IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION))

        val asker = CoroutineScope(SupervisorJob()).launch {
            while (running) {
                val ok = runCatching { @Suppress("DEPRECATION") wifi.startScan() }
                    .getOrDefault(false)
                if (ok) accepted++ else refused++
                onTally(accepted, refused, stale)
                delay(WIFI_ASK_EVERY_MS)
            }
        }
        return {
            runCatching { asker.cancel() }
            runCatching { unregisterReceiver(receiver) }
            onTally(accepted, refused, stale)
        }
    }

    // -----------------------------------------------------------------
    // Screen, battery, buzz
    // -----------------------------------------------------------------

    private fun power() = getSystemService(Context.POWER_SERVICE) as PowerManager

    private fun screenIsOn(): Boolean = power().isInteractive

    private suspend fun awaitScreenOff(): Boolean {
        val giveUpAt = SystemClock.elapsedRealtime() + 120_000
        while (running && SystemClock.elapsedRealtime() < giveUpAt) {
            if (!screenIsOn()) return true
            delay(500)
        }
        return !screenIsOn()
    }

    private suspend fun awaitScreenOn() {
        val giveUpAt = SystemClock.elapsedRealtime() + 120_000
        while (running && SystemClock.elapsedRealtime() < giveUpAt) {
            if (screenIsOn()) return
            delay(500)
        }
    }

    /** Step 6 needs a window to dim, which means the app in front. */
    private suspend fun awaitForeground(): Boolean {
        val giveUpAt = SystemClock.elapsedRealtime() + 120_000
        while (running && SystemClock.elapsedRealtime() < giveUpAt) {
            if (appInForeground) return true
            delay(500)
        }
        return appInForeground
    }

    private fun batterySaverOn(): Boolean = power().isPowerSaveMode

    private fun batteryPercent(): Int =
        (getSystemService(Context.BATTERY_SERVICE) as? BatteryManager)
            ?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: 0

    private fun vibrator(): Vibrator? =
        (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator

    private fun buzz(short: Boolean) {
        val device = vibrator() ?: return
        if (!device.hasVibrator()) return
        val timings = if (short) longArrayOf(0, 180) else longArrayOf(0, 300, 150, 300, 150, 300)
        val amps = IntArray(timings.size) { if (it % 2 == 0) 0 else 255 }
        runCatching { device.vibrate(VibrationEffect.createWaveform(timings, amps, -1)) }
    }

    private fun acquireWakeLock() {
        val lock = power().newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "screentest:run")
        runCatching { lock.acquire(40 * 60 * 1000L) }
        wakeLock = lock
    }

    private fun releaseWakeLock() {
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
        wakeLock = null
    }

    // -----------------------------------------------------------------
    // Notification
    // -----------------------------------------------------------------

    private fun createChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID, "Screen test", NotificationManager.IMPORTANCE_LOW,
        ).apply { description = "Shows the step running, and a Stop button." }
        (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
            .createNotificationChannel(channel)
    }

    private fun notification(text: String): Notification {
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, ScreenTestService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val open = PendingIntent.getActivity(
            this, 2, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("Katydid Screen Test")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(
                Notification.Action.Builder(null as android.graphics.drawable.Icon?, "Stop", stop).build(),
            )
            .build()
    }

    private fun update(text: String) {
        runCatching {
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                .notify(NOTIFICATION_ID, notification(text))
        }
    }
}

/** Receives step 4's results, which arrive as a broadcast rather than a callback. */
class ScanResultReceiver : BroadcastReceiver() {

    companion object {
        /** Set only while step 4 runs; memory only. */
        @Volatile
        var listener: ((String, Int, List<String>, List<String>, Int?) -> Unit)? = null
    }

    override fun onReceive(context: Context?, intent: Intent?) {
        val handler = listener ?: return
        val results: List<ScanResult> =
            intent?.getParcelableArrayListExtra(
                BluetoothLeScanner.EXTRA_LIST_SCAN_RESULT, ScanResult::class.java,
            ) ?: return
        results.forEach { result ->
            val record = result.scanRecord
            fun shortOf(parcel: ParcelUuid): String? {
                val text = parcel.uuid.toString().lowercase()
                return if (text.endsWith("-0000-1000-8000-00805f9b34fb")) {
                    text.substring(4, 8).uppercase()
                } else {
                    null
                }
            }
            val uuids = record?.serviceUuids?.mapNotNull { shortOf(it) } ?: emptyList()
            // Step 4 must see service-data IDs too, or a Google-type tracker
            // delivered by PendingIntent would arrive looking like nothing.
            val dataUuids = record?.serviceData?.keys?.mapNotNull { shortOf(it) } ?: emptyList()
            val company = record?.manufacturerSpecificData?.let { data ->
                if (data.size() > 0) data.keyAt(0) else null
            }
            handler(result.device.address, result.rssi, uuids, dataUuids, company)
        }
    }
}
