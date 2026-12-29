package com.katydid.app

import android.content.Context
import org.json.JSONObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * The encrypted sighting log — the one and only thing Katydid writes down.
 *
 * ## What this file is, exactly
 *
 * `filesDir/followme.enc`, app-private, encrypted record-by-record under the
 * data key that [FollowMeSecret] releases only when the user enters their code
 * or safe word. It holds three kinds of record:
 *
 * - **consent**, written once when the user turns the feature on. Its presence
 *   *is* the setting - see below.
 * - **sighting**, one per tracker per [Tuning.FOLLOW_WINDOW_MS] window, holding
 *   the tracker's identifier and type, the time, and where the phone was.
 * - **send**, at most one, recording what the last exported report covered so
 *   the screen can tell "there is new evidence since you sent a copy" from
 *   "you have already sent this". See [Record.Send].
 *
 * ## Locked and unlocked
 *
 * Stage B put a knowledge secret in front of this file, so the log now has a
 * third state between "off" and "on": **on but locked**. [dataKey] is null
 * until an unlock succeeds and is dropped when the app session ends, and every
 * method that reads or rewrites records refuses while it is null. That refusal
 * is not a UI nicety that could be patched out — without the key there is
 * nothing to decrypt the records *with*, because the key exists only in this
 * process's memory, only after the secret opened the envelope.
 *
 * This is what makes "view, clear and turn off all need the secret" true of the
 * storage layer rather than of the screen. Clearing and disabling have to
 * rewrite or delete records, and a locked log will not do either.
 *
 * ## Why the file is also the setting
 *
 * There is no `SharedPreferences` entry for "Following me is on", and that is
 * deliberate rather than lazy. Katydid had reached the point of persisting
 * nothing whatsoever - the disclaimer's expanded state was taken *out* of
 * preferences precisely so the app could say that - and a feature whose whole
 * claim is "one opt-in encrypted file and nothing else" should not quietly
 * arrive with a second, plaintext file next to it saying what the user has
 * enabled. So the consent record inside the encrypted log is the flag: the
 * file exists and opens, therefore the user said yes. Turning the feature off
 * deletes the file and the key together, which is why "off" and "wiped" are
 * the same operation here and cannot drift apart.
 *
 * ## Why not a database
 *
 * A sighting is append-only and is only ever read in bulk. Room or SQLCipher
 * would buy indexes and queries for a workload that has neither, and SQLCipher
 * in particular would add a native library to protect a few hundred short
 * records. A framed file read whole into memory is the honest size of this
 * problem.
 *
 * ## Threading
 *
 * Every method here does file I/O and must be called off the main thread;
 * [FollowMeEngine] owns that discipline and is the only caller.
 */
/**
 * The names of the files Following keeps, where anything may read them.
 *
 * The Offline-ready section asks whether a record exists by looking for the
 * file itself rather than trusting a flag, and it must not guess the name.
 */
internal object FollowMeFiles {
    const val RECORD = "followme.enc"
}

class FollowMeLog(context: Context) {

    private val appContext = context.applicationContext
    private val file: File get() = File(appContext.filesDir, FILENAME)
    private val random = SecureRandom()

    /**
     * The record key, held only while this app session is unlocked.
     *
     * Volatile because the flush coroutine and the UI thread both touch it.
     * Never written to disk in any form: what *is* on disk is the envelope in
     * `followme.lock`, which needs both the phone's hardware key and the user's
     * secret to open. See [FollowMeSecret].
     */
    @Volatile
    private var dataKey: ByteArray? = null

    /** True once an unlock has handed over the key. */
    val unlocked: Boolean get() = dataKey != null

    /** Takes the key from a successful unlock or a fresh setup. */
    fun useKey(key: ByteArray) {
        dataKey = key
    }

    /**
     * Forgets the key without touching a byte on disk.
     *
     * Re-locks the log: the records stay, and nothing short of the secret
     * re-opens them.
     */
    fun forgetKey() {
        dataKey?.fill(0)
        dataKey = null
    }

    /** A single decoded record. */
    sealed interface Record {
        data class Consent(val atMs: Long) : Record

        data class Sighting(
            val trackerId: String,
            val type: TrackerType,
            val atMs: Long,
            val latitude: Double?,
            val longitude: Double?,
        ) : Record

        /**
         * What the last exported report covered.
         *
         * ## Why this lives inside the encrypted log
         *
         * The reminder nudge has to answer "is there anything here the user has
         * not already sent a copy of?", and that question needs a memory of
         * the last send. The obvious place for it would be a preference - and
         * that would be the one genuinely dangerous place to put it, because a
         * plaintext `last_sent_at` sitting in `shared_prefs` tells anybody who
         * picks up the phone that the owner exported evidence, and roughly
         * when. For this feature's users that is precisely the fact that must
         * not leak.
         *
         * So it goes in here: same file, same key, same secret in front of it,
         * same automatic wipe when the feature is turned off. No new file is
         * created and nothing about it is readable without the user's code.
         *
         * [flagged] maps tracker id to the occasion count at the moment of the
         * send, which is what makes both halves of "new evidence" answerable -
         * a tracker absent from the map is newly flagged, and one whose count
         * has risen has been seen again since.
         */
        data class Send(
            val atMs: Long,
            val flagged: Map<String, Int>,
        ) : Record
    }

    /**
     * True when the feature has been consented to.
     *
     * All three parts must be present: the records, the envelope that gates
     * them, and the hardware key that forms the envelope's outer layer. Any one
     * missing means the feature is off, because any one missing makes the
     * others useless. Deliberately answerable while locked — the screen has to
     * know whether to show "off" or "locked" before anybody types anything.
     */
    fun isEnabled(): Boolean =
        file.exists() && FollowMeSecret.hasLock(appContext) && FollowMeCrypto.hasKey()

    /**
     * Turns the feature on: fresh file, one consent record, under the key the
     * caller's lock setup just minted.
     *
     * [FollowMeSecret.create] has already destroyed any previous lock, counter
     * and hardware key by this point, so enabling can never land on leftovers
     * from an earlier opt-in — which also means a stale ciphertext file
     * recovered from a backup cannot be read by the new key, whatever secret
     * its owner remembers.
     */
    fun enable(atMs: Long, key: ByteArray) {
        useKey(key)
        file.delete()
        appendRecords(listOf(consentJson(atMs)), truncate = true)
    }

    /**
     * Turns the feature off and wipes everything.
     *
     * Records first, then the envelope, then the hardware key: if the process
     * dies part-way, what is left behind is material with nothing to decrypt
     * rather than records with a live key. Every order wipes; this one fails
     * safe at each step.
     *
     * Refuses while locked. Turning the feature off is destructive and is one
     * of the three actions Stage B puts behind the secret, so the key has to be
     * in hand even though none of these deletions technically needs it.
     */
    fun disableAndWipe(): Boolean {
        if (!unlocked) return false
        file.delete()
        File(appContext.filesDir, "$FILENAME.tmp").delete()
        FollowMeSecret.wipe(appContext)
        FollowMeCrypto.deleteKey()
        FollowMeCrypto.deleteLegacyKey()
        forgetKey()
        return true
    }

    /**
     * Appends sightings, pruning anything older than
     * [Tuning.FOLLOW_RETENTION_MS] and trimming to [Tuning.FOLLOW_MAX_RECORDS].
     *
     * Pruning is done here, on the write path, rather than on a timer: a log
     * nobody is adding to is a log nobody is reading either, and a background
     * job to tidy a file the user may have already wiped is machinery this
     * feature does not need.
     *
     * @return the full record set after the write, so the caller does not have
     *   to read the file back.
     */
    fun append(sightings: List<Record.Sighting>, nowMs: Long): List<Record> {
        if (!isEnabled() || !unlocked) return emptyList()
        if (sightings.isEmpty()) return read()

        val existing = read()
        val consent = existing.filterIsInstance<Record.Consent>().firstOrNull()
        val send = existing.filterIsInstance<Record.Send>().maxByOrNull { it.atMs }
        val merged = existing.filterIsInstance<Record.Sighting>() + sightings

        val cutoff = nowMs - Tuning.FOLLOW_RETENTION_MS
        var kept = merged.filter { it.atMs >= cutoff }.sortedBy { it.atMs }
        if (kept.size > Tuning.FOLLOW_MAX_RECORDS) {
            kept = kept.takeLast(Tuning.FOLLOW_MAX_RECORDS)
        }

        // A rewrite rather than a true append whenever anything was dropped.
        // Appending blind would let the file grow past the cap it claims to
        // hold, and the cap is a promise about the user's disk, not a hint.
        return if (kept.size == merged.size) {
            appendRecords(sightings.map { sightingJson(it) }, truncate = false)
            (listOfNotNull(consent) + listOfNotNull(send) + kept)
        } else {
            rewrite(consent, send, kept)
        }
    }

    /**
     * Records that a report covering [flagged] was exported at [atMs].
     *
     * A rewrite rather than an append, because only the newest send is of any
     * use and a marker per tap would grow without bound. Sends are a deliberate
     * user action and happen a handful of times at most, so the cost of
     * rewriting a few hundred short records is irrelevant here.
     */
    fun recordSend(atMs: Long, flagged: Map<String, Int>): List<Record> {
        if (!isEnabled() || !unlocked) return emptyList()
        val existing = read()
        val consent = existing.filterIsInstance<Record.Consent>().firstOrNull()
        return rewrite(
            consent,
            Record.Send(atMs, flagged),
            existing.filterIsInstance<Record.Sighting>(),
        )
    }

    /**
     * Drops every sighting but keeps the feature on. Refuses while locked.
     *
     * The send marker goes with them: the evidence it referred to no longer
     * exists, so keeping it would suppress the nudge for a fresh tracker whose
     * occasion count started again from one.
     */
    fun clearSightings(): List<Record> {
        if (!isEnabled() || !unlocked) return emptyList()
        val consent = read().filterIsInstance<Record.Consent>().firstOrNull()
        return rewrite(consent, null, emptyList())
    }

    /** Drops one tracker's sightings, keeping everything else. Locked: refuses. */
    fun deleteTracker(trackerId: String): List<Record> {
        if (!isEnabled() || !unlocked) return emptyList()
        val existing = read()
        val consent = existing.filterIsInstance<Record.Consent>().firstOrNull()
        val send = existing.filterIsInstance<Record.Send>().maxByOrNull { it.atMs }
        val kept = existing.filterIsInstance<Record.Sighting>()
            .filterNot { it.trackerId == trackerId }
        // The deleted tracker leaves the send marker too, so re-flagging it
        // later reads as new evidence rather than as already sent.
        val trimmed = send?.let { Record.Send(it.atMs, it.flagged - trackerId) }
        return rewrite(consent, trimmed, kept)
    }

    /**
     * Reads and decrypts the whole log.
     *
     * A record that fails to open is skipped rather than fatal - see
     * [FollowMeCrypto.open] on why every failure mode collapses to "drop it".
     * A missing or foreign magic header means this is not our file, and the
     * right answer is an empty log rather than a guess at its contents.
     */
    fun read(): List<Record> {
        val target = file
        if (!target.exists() || !unlocked) return emptyList()

        return runCatching {
            DataInputStream(target.inputStream().buffered()).use { input ->
                val magic = ByteArray(MAGIC.size)
                input.readFully(magic)
                if (!magic.contentEquals(MAGIC)) return emptyList()

                val records = mutableListOf<Record>()
                while (true) {
                    val length = try {
                        input.readInt()
                    } catch (_: EOFException) {
                        break
                    }
                    // A length outside sane bounds means a truncated or
                    // corrupt tail; stop rather than trying to resynchronise,
                    // because there is no framing marker to resynchronise to.
                    if (length <= 0 || length > MAX_RECORD_BYTES) break
                    val sealed = ByteArray(length)
                    try {
                        input.readFully(sealed)
                    } catch (_: EOFException) {
                        break
                    }
                    val plain = open(sealed) ?: continue
                    decode(plain)?.let { records.add(it) }
                }
                records
            }
        }.getOrDefault(emptyList())
    }

    /**
     * Writes a whole new file, atomically.
     *
     * Temp file then rename, so a process death mid-write leaves the previous
     * log intact rather than a half-written one. Rename on the same filesystem
     * is the only atomic primitive available here and is enough.
     */
    private fun rewrite(
        consent: Record.Consent?,
        send: Record.Send?,
        sightings: List<Record.Sighting>,
    ): List<Record> {
        val payload = buildList {
            consent?.let { add(consentJson(it.atMs)) }
            send?.let { add(sendJson(it)) }
            sightings.forEach { add(sightingJson(it)) }
        }
        val temp = File(appContext.filesDir, "$FILENAME.tmp")
        temp.delete()
        writeTo(temp, payload, truncate = true)
        if (!temp.renameTo(file)) {
            // Rename failed: fall back to writing in place rather than leaving
            // the user with no log and no error they can act on.
            writeTo(file, payload, truncate = true)
            temp.delete()
        }
        return listOfNotNull(consent) + listOfNotNull(send) + sightings
    }

    private fun appendRecords(payload: List<JSONObject>, truncate: Boolean) {
        writeTo(file, payload, truncate)
    }

    private fun writeTo(target: File, payload: List<JSONObject>, truncate: Boolean) {
        val fresh = truncate || !target.exists() || target.length() < MAGIC.size
        DataOutputStream(java.io.FileOutputStream(target, !fresh).buffered()).use { output ->
            if (fresh) output.write(MAGIC)
            for (json in payload) {
                val sealed = seal(json.toString().toByteArray(Charsets.UTF_8))
                output.writeInt(sealed.size)
                output.write(sealed)
            }
            output.flush()
        }
    }

    /**
     * Seals one record as `IV || ciphertext || tag` under the data key.
     *
     * The IV is generated here rather than by Keystore, which is the one place
     * Stage B had to take that responsibility back: the data key is an
     * in-memory [SecretKeySpec], not a Keystore handle, so no provider is
     * policing IV reuse on the app's behalf. A fresh 12 bytes from
     * [SecureRandom] per record is the requirement, and nothing here ever reuses
     * one — every call site goes through this method.
     */
    private fun seal(plaintext: ByteArray): ByteArray {
        val key = dataKey ?: error("sealing a record while locked")
        val cipher = Cipher.getInstance(TRANSFORMATION)
        val iv = ByteArray(GCM_IV_BYTES).also { random.nextBytes(it) }
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        return iv + cipher.doFinal(plaintext)
    }

    /**
     * Opens one sealed record, or returns null.
     *
     * Null covers every failure the same way on purpose: a wrong key, a
     * truncated record, a flipped bit and a deliberately tampered record are
     * all simply unreadable, and the caller's correct response to each is
     * identical — drop it and carry on with the records that did open. GCM is
     * what makes tampering detectable rather than silently successful: a record
     * edited on disk fails its tag and lands here.
     */
    private fun open(sealed: ByteArray): ByteArray? {
        val key = dataKey ?: return null
        if (sealed.size <= GCM_IV_BYTES) return null
        return runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                SecretKeySpec(key, "AES"),
                GCMParameterSpec(GCM_TAG_BITS, sealed, 0, GCM_IV_BYTES),
            )
            cipher.doFinal(sealed, GCM_IV_BYTES, sealed.size - GCM_IV_BYTES)
        }.getOrNull()
    }

    private fun consentJson(atMs: Long): JSONObject = JSONObject()
        .put(FIELD_TYPE, TYPE_CONSENT)
        .put(FIELD_AT, atMs)

    private fun sendJson(send: Record.Send): JSONObject = JSONObject()
        .put(FIELD_TYPE, TYPE_SEND)
        .put(FIELD_AT, send.atMs)
        .put(
            FIELD_FLAGGED,
            JSONObject().apply {
                send.flagged.forEach { (id, windows) -> put(id, windows) }
            },
        )

    private fun sightingJson(sighting: Record.Sighting): JSONObject = JSONObject()
        .put(FIELD_TYPE, TYPE_SIGHTING)
        .put(FIELD_ID, sighting.trackerId)
        .put(FIELD_TRACKER_TYPE, sighting.type.name)
        .put(FIELD_AT, sighting.atMs)
        .apply {
            // Absent rather than zero when there was no fix. A sighting with no
            // position is still evidence of a repeat encounter; writing 0,0
            // would put it in the Gulf of Guinea and make the map lie.
            sighting.latitude?.let { put(FIELD_LAT, it) }
            sighting.longitude?.let { put(FIELD_LON, it) }
        }

    private fun decode(plain: ByteArray): Record? = runCatching {
        val json = JSONObject(String(plain, Charsets.UTF_8))
        when (json.optString(FIELD_TYPE)) {
            TYPE_CONSENT -> Record.Consent(json.optLong(FIELD_AT))
            TYPE_SEND -> {
                val flagged = mutableMapOf<String, Int>()
                json.optJSONObject(FIELD_FLAGGED)?.let { obj ->
                    obj.keys().forEach { key -> flagged[key] = obj.optInt(key) }
                }
                Record.Send(json.optLong(FIELD_AT), flagged)
            }
            TYPE_SIGHTING -> {
                val id = json.optString(FIELD_ID).takeIf { it.isNotEmpty() }
                    ?: return@runCatching null
                // An unrecognised tracker type is dropped rather than guessed;
                // see TrackerType.parse.
                val type = TrackerType.parse(json.optString(FIELD_TRACKER_TYPE))
                    ?: return@runCatching null
                Record.Sighting(
                    trackerId = id,
                    type = type,
                    atMs = json.optLong(FIELD_AT),
                    latitude = if (json.has(FIELD_LAT)) json.optDouble(FIELD_LAT) else null,
                    longitude = if (json.has(FIELD_LON)) json.optDouble(FIELD_LON) else null,
                )
            }
            else -> null
        }
    }.getOrNull()

    private companion object {
        const val FILENAME = FollowMeFiles.RECORD

        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_TAG_BITS = 128
        const val GCM_IV_BYTES = 12

        /**
         * Plaintext file magic. Not a security measure - it is how [read] tells
         * "somebody else's file at this path" from "our file, empty".
         *
         * Bumped to 2 for Stage B, because the records are now sealed under the
         * secret-gated data key rather than the Keystore key directly. A Stage A
         * file therefore reads as a foreign file and yields an empty log, which
         * is the correct answer: its key was destroyed when the new lock was
         * set up, so those records are unreadable by anyone now.
         */
        val MAGIC = "KTDFM2\n".toByteArray(Charsets.US_ASCII)

        /** Framing sanity bound. A sighting record is a couple of hundred bytes. */
        const val MAX_RECORD_BYTES = 64 * 1024

        const val FIELD_TYPE = "t"
        const val FIELD_AT = "at"
        const val FIELD_ID = "id"
        const val FIELD_TRACKER_TYPE = "ty"
        const val FIELD_LAT = "lat"
        const val FIELD_LON = "lon"
        const val FIELD_FLAGGED = "f"

        const val TYPE_CONSENT = "consent"
        const val TYPE_SIGHTING = "s"

        /**
         * A Stage B file has no send record and reads fine here; a Stage C file
         * opened by older code drops the record as an unrecognised type and
         * loses only the nudge. Neither direction needs a magic bump, so the
         * header stays at 2 and existing records stay readable.
         */
        const val TYPE_SEND = "send"
    }
}
