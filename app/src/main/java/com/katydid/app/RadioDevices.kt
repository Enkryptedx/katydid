package com.katydid.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.core.content.ContextCompat

/**
 * Stage 5 — passive radio detection, shared model.
 *
 * ## What this does
 *
 * Listens to the advertisements that nearby devices broadcast publicly, of
 * their own accord, and matches them against a signature library. That is the
 * same information the system's own Bluetooth and WiFi screens show.
 *
 * ## What this never does
 *
 * No connecting. No pairing or bonding. No joining a network. No probing for
 * credentials. No monitor mode, no raw packet capture, no deauthentication,
 * no transmission of any kind beyond the standard OS scan request. The app
 * reads the public device list and nothing else.
 *
 * ## Retention
 *
 * Zero. Addresses, SSIDs, RSSI values and match results exist only in the
 * in-memory map held by [RadioDeviceStore], which is dropped when the screen
 * leaves composition and pruned continuously by [Tuning.RADIO_FORGET_MS].
 * Nothing here is written to a file, a database, SharedPreferences, or the
 * log. There is deliberately no logging call anywhere in the radio code.
 */

/** Which radio heard the device. */
enum class RadioKind { BLUETOOTH, WIFI }

/**
 * Coarse proximity, derived from signal strength.
 *
 * Three buckets on purpose: RSSI is not distance. It moves by tens of dB with
 * antenna orientation, a body in the way, a wall, or simply a different
 * transmit power, so converting it to metres would be inventing precision the
 * radio cannot supply.
 */
enum class Closeness(val label: String) {
    NEAR("Near"),
    MEDIUM("Medium"),
    FAR("Far"),
    ;

    companion object {
        fun fromRssi(rssi: Int): Closeness = when {
            rssi >= Tuning.RSSI_NEAR_DBM -> NEAR
            rssi >= Tuning.RSSI_MEDIUM_DBM -> MEDIUM
            else -> FAR
        }
    }
}

/**
 * 1-4 signal bars, the visual companion to Near/Medium/Far.
 *
 * Bars rather than a dBm figure on the main card: "-73 dBm" tells a general
 * audience nothing, and worse, it reads as a precise measurement of distance,
 * which it is not. The number is still available in the card's details for
 * anyone who wants it.
 */
fun signalBars(rssi: Int): Int = when {
    rssi >= Tuning.BARS_4_DBM -> 4
    rssi >= Tuning.BARS_3_DBM -> 3
    rssi >= Tuning.BARS_2_DBM -> 2
    else -> 1
}

/**
 * A signature-library hit.
 *
 * [evidence] names *why* this matched, so the UI can show its working and the
 * user can judge it rather than trusting a label.
 */
data class SignatureMatch(
    val label: String,
    val evidence: String,
    /** True when the match is the kind of device this app exists to surface. */
    val surveillance: Boolean,
    /** Best-effort matches (rotating IDs, generic names) say so in the UI. */
    val bestEffort: Boolean = false,
    /**
     * Set only when this signature identifies a tracker family whose identifier
     * is stable enough to follow across time — which is what makes the sighting
     * eligible for the "Following me" log. Null for everything else, including
     * trackers whose ID rotates too fast to compare and every name- or
     * OUI-based guess. See [TrackerType] for why the list is short.
     *
     * Declared here, in the signature library, rather than inferred later from
     * [label] text: the library is where the evidence is known, and a follow
     * decision must never rest on a string match against a human-readable name
     * that was written to be read, not parsed.
     */
    val trackerType: TrackerType? = null,
    /**
     * Which signature family this match belongs to.
     *
     * Drives the per-family toggle and whether the match may alert at all -
     * see [SignatureCategory.alerts]. Null only for matches that are named but
     * never flagged (an ordinary Apple handoff beacon), which belong to no
     * family because they are not surveillance of anything.
     */
    val category: SignatureCategory? = null,
    /**
     * How much weight the evidence deserves.
     *
     * Declared next to the evidence rather than inferred from the label, for
     * the same reason [trackerType] is: the library is the only place that
     * knows what the match actually rests on.
     */
    val tier: ConfidenceTier = ConfidenceTier.MODERATE,
    /**
     * The registered maker, carried rather than read back out of [label].
     *
     * Several labels have no maker in them: Motorola Solutions and Harris
     * WiFi gear both read "Public-safety vendor gear". Parsing the brackets
     * gave those two different companies the same name, which let them
     * corroborate each other. Null where no one company owns the match, such
     * as a name typed by whoever set the device up.
     */
    val maker: String? = null,
) {
    /**
     * Whether this match may raise the radio alert.
     *
     * Both conditions must hold: the match is the kind of thing the app exists
     * to surface, AND its family is one of the few that alerts. A body camera
     * alerts; a shop's label printer is listed in silence.
     */
    val mayAlert: Boolean get() = surveillance && (category?.alerts ?: true)
}

/**
 * One device heard on one radio.
 *
 * [key] is the hardware address, held in memory purely to recognise the same
 * device across scan windows. It is never written anywhere and never shown in
 * full; the UI renders [shortId].
 */
data class DetectedDevice(
    val key: String,
    val kind: RadioKind,
    val shortId: String,
    val name: String?,
    val rssi: Int,
    /** WiFi only: 2.4/5/6 GHz channel, null for Bluetooth. */
    val channel: Int?,
    val match: SignatureMatch?,
    val lastSeenElapsed: Long,
    /**
     * Remote ID messages decoded from this advertisement, if it carried any.
     *
     * Parsed in the scanner rather than later, because the ASTM payload lives in
     * [android.bluetooth.le.ScanRecord]'s service data and that record does not
     * survive into the device list. Empty for the overwhelming majority of
     * advertisements, which cost one map lookup to establish.
     */
    val remoteId: List<RemoteIdMessage> = emptyList(),
    /**
     * Position in first-seen order, assigned once by [RadioDeviceStore] and
     * never revised. This is what holds a row still: list order is a function
     * of when a device was first heard, not of how strong it sounds right now,
     * so a row cannot slide out from under a reading finger when its signal
     * drifts. The scanners leave this at the default; the store fills it in.
     */
    val order: Long = 0L,
    /**
     * Signal at the moment of first sighting, also fixed for life.
     *
     * The Flagged list is ordered strongest-first by *this*, not by the live
     * reading, so it opens with the closest detection without re-sorting
     * itself every time a number twitches.
     */
    val firstRssi: Int = rssi,
    /**
     * A synthetic advertisement from the Test alert button.
     *
     * It travels the REAL match, buzz and banner path - that is the whole
     * point of the button, since a test that takes a shortcut proves nothing
     * about the path a police car would take. So it has to be labelled, or it
     * is indistinguishable from a real detection: the banner says "(test)"
     * and [FollowMeEngine] refuses to log it.
     */
    val isTest: Boolean = false,
    /**
     * What the PLATFORM said this address type is - never what we guessed.
     *
     * Bluetooth only. `BluetoothDevice.getAddressType()` arrived in API 35, so
     * on older phones, when the controller declines to say, or when the call is
     * refused, this stays [Signatures.BluetoothAddressKind.UNKNOWN] and the
     * detail page says "Not reported" rather than inventing an answer.
     *
     * Deliberately NOT the bit heuristic in [Signatures.isRandomBluetoothAddress].
     * That test is sound enough to *withhold* a maker match, because erring
     * toward random errs toward silence; it is not sound enough to print as a
     * fact about the device, since the top two bits being 0b01 or 0b11 is legal
     * in a real IEEE registration. A displayed guess would be indistinguishable
     * from a measurement.
     */
    val addressKind: Signatures.BluetoothAddressKind =
        Signatures.BluetoothAddressKind.UNKNOWN,
) {
    val closeness: Closeness get() = Closeness.fromRssi(rssi)
    val bars: Int get() = signalBars(rssi)
}

/**
 * How an address type reads on the device detail page.
 *
 * Three states and no fourth: the controller said IEEE-assigned, the
 * controller said random, or nothing reported it. "Not reported" covers
 * Android below API 35, a controller that answered UNKNOWN, and a call the
 * platform refused - all of which are the same thing to the user, namely that
 * the phone did not say.
 */
fun addressKindLabel(kind: Signatures.BluetoothAddressKind): String = when (kind) {
    Signatures.BluetoothAddressKind.PUBLIC -> "Public"
    Signatures.BluetoothAddressKind.RANDOM -> "Random"
    Signatures.BluetoothAddressKind.UNKNOWN -> "Not reported"
}

/**
 * What that address type means for following this device over time.
 *
 * The label alone is jargon. A public address is a fixed registration, so the
 * same device answers to the same address tomorrow and a name marked against
 * it sticks. A random address rotates - Apple Find My tags roughly daily - so
 * it cannot be followed across days and a marked name comes loose when it
 * turns over. "Not reported" must not be dressed up as either.
 */
fun addressKindCaption(kind: Signatures.BluetoothAddressKind): String = when (kind) {
    Signatures.BluetoothAddressKind.PUBLIC ->
        "IEEE-assigned and fixed \u2014 this device keeps this address, so it " +
            "can be recognized again later"
    Signatures.BluetoothAddressKind.RANDOM ->
        "Rotates, often about once a day \u2014 it cannot be followed across " +
            "days, and a name marked against it will come loose"
    Signatures.BluetoothAddressKind.UNKNOWN ->
        "This phone did not say \u2014 Android only reports address type from " +
            "version 15, and Katydid will not guess it from the digits"
}

/**
 * The in-memory device table.
 *
 * Not a cache and not a history: entries are overwritten on each sighting and
 * dropped once stale. This class is the *only* place scan data lives.
 */
class RadioDeviceStore {

    private val devices = LinkedHashMap<String, DetectedDevice>()

    /**
     * Keys already buzzed for, so one device can never buzz twice.
     *
     * Insertion-ordered so the eldest entry can be dropped once the set hits
     * [Tuning.ALERTED_MAX]. In memory only, cleared by [clear] when the app
     * leaves the foreground, exactly like the device table itself.
     */
    private val alerted = LinkedHashSet<String>()

    /**
     * When each alert-eligible device was LAST HEARD, on the monotonic clock.
     *
     * Deliberately NOT the device table: this survives [prune], which is the
     * entire point. A device that goes quiet is dropped from the table after
     * [Tuning.RADIO_FORGET_MS], so the table cannot answer "how long was this
     * thing away?" for the devices whose absence actually matters - the ones
     * that left and came back.
     *
     * Kept separate from [alerted] rather than folded into it as a timestamp,
     * because the two answer different questions. [alerted] means "this has
     * buzzed"; a device suppressed by another family's cooldown must stay OUT
     * of it to keep its chance to buzz later, while still having its sighting
     * time recorded here. One map doing both jobs would re-introduce exactly
     * the bug that silenced a body camera first seen inside someone else's
     * quiet window.
     *
     * Bounded the same way as [alerted], and dropped by [clear] with
     * everything else.
     */
    private val lastHeard = LinkedHashMap<String, Long>()

    /**
     * When the last buzz was allowed through, PER CATEGORY, on the monotonic
     * clock.
     *
     * Per category rather than one global floor. A single shared floor meant
     * a neighbour's doorbell, a shop's label printer or a passing Tile could
     * silence a police body camera that appeared seconds later - and a body
     * camera beside you is the one thing this app exists to tell you about.
     *
     * Absent means "never", deliberately distinct from "a long time ago": the
     * first genuinely new detection in a category should always buzz.
     */
    private val lastAlertByCategory = HashMap<SignatureCategory?, Long>()

    /** Sizes of every collection this store holds, for the memory log. Numbers only. */
    fun sizes(): String = "devices=${devices.size} alerted=${alerted.size} lastHeard=${lastHeard.size}"

    /**
     * How long a category must stay quiet after a buzz.
     *
     * Body cameras get no cooldown at all: they alert on first sight whatever
     * else just buzzed. The cooldown exists to stop the phone machine-gunning
     * as rotating BLE addresses churn through the list, and that reasoning
     * simply does not apply to a body camera appearing next to you.
     */
    private fun cooldownFor(category: SignatureCategory?): Long = when (category) {
        SignatureCategory.BODY_CAMERA -> 0L
        else -> Tuning.ALERT_COOLDOWN_MS
    }

    /** Monotonic, so first-seen order is explicit rather than incidental. */
    private var nextOrder = 0L

    /**
     * Records a sighting.
     *
     * A device already known keeps its [DetectedDevice.order] and
     * [DetectedDevice.firstRssi] from its first sighting; only the live values
     * are replaced. That is what makes the list stable: re-hearing a device
     * updates what its card says, never where its card sits.
     *
     * @return true when this is a newly seen surveillance match **and** the
     *   cooldown has elapsed, which is the only thing that earns a haptic
     *   buzz. A body camera heard again after [Tuning.BODY_CAMERA_REBUZZ_MS]
     *   of silence counts as newly seen; see below.
     *
     * @param nowElapsed the monotonic clock, injectable so the returning-device
     *   rule is reachable in a unit test without waiting five real minutes.
     */
    fun record(
        device: DetectedDevice,
        nowElapsed: Long = SystemClock.elapsedRealtime(),
    ): Boolean {
        val existing = devices[device.key]
        devices[device.key] = if (existing == null) {
            device.copy(order = nextOrder++, firstRssi = device.rssi)
        } else {
            device.copy(order = existing.order, firstRssi = existing.firstRssi)
        }
        // mayAlert, not surveillance: a match in an informational family -
        // a shop's label printer, a neighbour's doorbell - is listed and named
        // but must never buzz. See SignatureCategory.alerts.
        val match = device.match
        if (match?.mayAlert != true) return false

        // Floor between buzzes, within this category only. BLE addresses
        // rotate, so in a crowd a churn of "new" devices is really a handful
        // of real ones wearing new names every few minutes - without this,
        // each rotation is a fresh buzz and the phone machine-guns.
        val now = nowElapsed
        val category = match.category

        // A BODY CAMERA THAT WENT AWAY AND CAME BACK IS A NEW EVENT.
        //
        // The gap is measured against this device's previous SIGHTING, not
        // its last buzz, and the stamp below advances on every sighting - so
        // a camera that simply stays beside you can never accumulate a gap and
        // still buzzes exactly once, however long it stays.
        //
        // Only body cameras. Every other family keeps one buzz per session:
        // a tag reappearing from a bag is the same object doing nothing new,
        // and buzzing for it is most of why the alerts felt constant.
        val previouslyHeard = lastHeard[device.key]
        markHeard(device.key, now)
        val returning = category == SignatureCategory.BODY_CAMERA &&
            previouslyHeard != null &&
            now - previouslyHeard >= Tuning.BODY_CAMERA_REBUZZ_MS
        // Re-arms the one-buzz-per-device rule for this key alone. Not a
        // blanket reset: everything else in the set keeps its mute.
        if (returning) alerted.remove(device.key)

        val cooldown = cooldownFor(category)
        val last = lastAlertByCategory[category] ?: 0L
        if (cooldown > 0L && last != 0L && now - last < cooldown) {
            // SUPPRESSED, and deliberately NOT marked as alerted.
            //
            // This is the bug that let a body camera through silently. The
            // old order marked the device first and checked the clock second,
            // so a device first seen during someone else's cooldown was
            // recorded as "already buzzed" and never got another chance - it
            // sat in the list, named and alerting-eligible, having never once
            // vibrated. A suppressed device must stay eligible.
            return false
        }
        if (!markAlerted(device.key)) return false
        // A test must not spend a real device's quiet window. Its key is
        // unique per tap, so it can never collide with a real device's alert
        // slot, and it deliberately does not stamp the category cooldown -
        // otherwise tapping Test alert would silence the next genuine
        // detection in that family.
        if (!device.isTest) lastAlertByCategory[category] = now
        return true
    }

    /**
     * Remembers a key as having buzzed. False when it already had.
     *
     * Bounded: past [Tuning.ALERTED_MAX] the eldest key is forgotten, so a
     * long session in a dense area cannot grow this without limit.
     */
    private fun markAlerted(key: String): Boolean {
        if (!alerted.add(key)) return false
        if (alerted.size > Tuning.ALERTED_MAX) {
            val eldest = alerted.iterator()
            if (eldest.hasNext()) {
                eldest.next()
                eldest.remove()
            }
        }
        return true
    }

    /**
     * Stamps a device as heard now, bounded like [alerted].
     *
     * Re-inserted rather than updated in place so insertion order tracks
     * recency: past the cap it is the device nobody has heard from in the
     * longest time that is forgotten, which at worst lets one very old body
     * camera buzz a second time.
     */
    private fun markHeard(key: String, nowElapsed: Long) {
        lastHeard.remove(key)
        lastHeard[key] = nowElapsed
        if (lastHeard.size > Tuning.ALERTED_MAX) {
            val eldest = lastHeard.iterator()
            if (eldest.hasNext()) {
                eldest.next()
                eldest.remove()
            }
        }
    }

    /**
     * Drops anything not heard from inside the retention window.
     *
     * Removal is debounced well past [Tuning.DEVICE_LINGER_MS]: an intermittent
     * advertiser keeps its row between beacons instead of flickering out and
     * back, which would shuffle everything below it.
     */
    fun prune(nowElapsed: Long = SystemClock.elapsedRealtime()) {
        val grace = maxOf(Tuning.RADIO_FORGET_MS, Tuning.DEVICE_LINGER_MS)
        val cutoff = nowElapsed - grace
        val gone = devices.entries.filter { it.value.lastSeenElapsed < cutoff }.map { it.key }
        for (key in gone) {
            devices.remove(key)
        }
        // Deliberately NOT removing these from [alerted]. A device dropping
        // out of range and coming back is the single most common thing a
        // radio does - a tag in a bag three metres away fades and returns all
        // day. Forgetting it here meant every reappearance counted as a new
        // detection and buzzed again, which is most of why the alerts felt
        // constant. Once a device has buzzed, it has buzzed for this session.
    }

    /**
     * One radio's devices in a **stable** order: flagged first, then
     * recognised-but-not-surveillance, then unknowns, and within each group by
     * first-seen order.
     *
     * Deliberately not sorted by live RSSI. Sorting by signal meant every scan
     * callback could reshuffle the list, so rows moved while the user was
     * reading them. A device now takes a position when it is first heard and
     * keeps it until it is dropped.
     */
    fun snapshot(kind: RadioKind): List<DetectedDevice> = devices.values
        .filter { it.kind == kind }
        .sortedWith(STABLE_ORDER)

    /**
     * Flagged devices from both radios together, strongest first by the signal
     * at first sighting, then first-seen order. Fixed at discovery time, so
     * this list is ordered by closeness without re-sorting as readings drift.
     */
    fun flagged(): List<DetectedDevice> = devices.values
        .filter { it.match?.mayAlert == true }
        .sortedWith(FLAGGED_ORDER)

    /**
     * Drops every synthetic test device, returning the keys removed.
     *
     * ## Why the test probe needs evicting at all
     *
     * "Test alert" deliberately uses a UNIQUE key per tap - see
     * [RadioScanning]'s fireTestAlert - because that is what makes it fire
     * EVERY time despite the one-buzz-per-device rule, and what stops it
     * consuming a real device's alert. The cost is that each tap adds a new
     * row: four taps produced "5 things worth a look, 4 of these are the test
     * alert", which is the app shouting about its own demo.
     *
     * So a new test REPLACES the last one. The unique key stays, because the
     * buzz depends on it; the previous probe is removed just before the new one
     * is recorded. The alerted set and the last-heard table go with it, or a
     * stale key would keep a cooldown alive for a device that no longer exists.
     *
     * [lastAlertByCategory] is deliberately NOT touched: fireTestAlert already
     * bypasses the per-category floor, and clearing it here would let a test tap
     * reset the cooldown that governs REAL body cameras.
     */
    fun removeTests(): List<String> {
        val keys = devices.values.filter { it.isTest }.map { it.key }
        for (key in keys) {
            devices.remove(key)
            alerted.remove(key)
            lastHeard.remove(key)
        }
        return keys
    }

    fun clear() {
        devices.clear()
        alerted.clear()
        lastHeard.clear()
        // Order and the cooldown restart with the table: nothing survives
        // backgrounding, which is the zero-retention promise.
        nextOrder = 0L
        lastAlertByCategory.clear()
    }

    private companion object {
        val STABLE_ORDER = compareByDescending<DetectedDevice> {
            it.match?.mayAlert == true
        }
            .thenByDescending { it.match != null }
            .thenBy { it.order }

        val FLAGGED_ORDER = compareByDescending<DetectedDevice> { it.firstRssi }
            .thenBy { it.order }
    }
}

/**
 * Last two octets of a hardware address, e.g. `…:A3:7F`.
 *
 * Enough to tell two devices apart on screen without rendering a full,
 * trackable identifier. The full address is never displayed and never stored.
 */
fun shortenAddress(address: String): String {
    val parts = address.split(":")
    return if (parts.size >= 2) {
        "…:" + parts.takeLast(2).joinToString(":").uppercase()
    } else {
        "…"
    }
}

/** The runtime permissions this build needs for each radio, by API level. */
object RadioPermissions {

    /**
     * Android 12+ gates scanning behind BLUETOOTH_SCAN. Below that, the
     * install-time BLUETOOTH/BLUETOOTH_ADMIN pair plus the location grant the
     * app already holds is what allows a BLE scan.
     */
    val bluetooth: Array<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN)
        } else {
            emptyArray()
        }

    /**
     * Android 13+ has a dedicated NEARBY_WIFI_DEVICES permission; before that,
     * scan results are covered by the existing location grant.
     */
    val wifi: Array<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            arrayOf(Manifest.permission.NEARBY_WIFI_DEVICES)
        } else {
            emptyArray()
        }

    val all: Array<String> get() = (bluetooth + wifi).distinct().toTypedArray()

    fun granted(context: Context, permissions: Array<String>): Boolean =
        permissions.all {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }

    /**
     * On API 26-30 a BLE scan still needs the location grant, because the
     * platform treated nearby radios as a location signal before the
     * neverForLocation split existed.
     */
    fun bluetoothUsable(context: Context, locationGranted: Boolean): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            granted(context, bluetooth)
        } else {
            locationGranted
        }

    /**
     * WiFi scan results are readable with NEARBY_WIFI_DEVICES **or** the
     * location grant, on every API level this app supports.
     *
     * Getting this wrong is what made the WiFi section sit on "Permission
     * needed - tap to allow scanning" while the list below it was filling up:
     * the check demanded NEARBY_WIFI_DEVICES on API 33+, but the location
     * permission the app already held was satisfying the platform perfectly
     * well. Either grant is sufficient, so either grant counts.
     */
    fun wifiUsable(context: Context, locationGranted: Boolean): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            granted(context, wifi) || locationGranted
        } else {
            locationGranted
        }
}
