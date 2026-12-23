package com.katydid.app

import android.content.Context
import org.json.JSONObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File

/**
 * The encrypted sighting log — the one and only thing Katydid writes down.
 *
 * ## What this file is, exactly
 *
 * `filesDir/followme.enc`, app-private, encrypted record-by-record by
 * [FollowMeCrypto]. It holds two kinds of record:
 *
 * - **consent**, written once when the user turns the feature on. Its presence
 *   *is* the setting - see below.
 * - **sighting**, one per tracker per [Tuning.FOLLOW_WINDOW_MS] window, holding
 *   the tracker's identifier and type, the time, and where the phone was.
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
class FollowMeLog(context: Context) {

    private val appContext = context.applicationContext
    private val file: File get() = File(appContext.filesDir, FILENAME)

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
    }

    /** True when the feature has been consented to and the log is readable. */
    fun isEnabled(): Boolean = file.exists() && FollowMeCrypto.hasKey()

    /**
     * Turns the feature on: fresh key, fresh file, one consent record.
     *
     * Any previous key is dropped first, so enabling can never land on a
     * leftover key from an earlier opt-in - which also means a stale ciphertext
     * file recovered from a backup cannot be read by the new key.
     */
    fun enable(atMs: Long) {
        FollowMeCrypto.deleteKey()
        file.delete()
        appendRecords(listOf(consentJson(atMs)), truncate = true)
    }

    /**
     * Turns the feature off and wipes everything.
     *
     * File first, then key: if the process dies between the two, what is left
     * behind is a key with nothing to decrypt rather than records with a live
     * key. Both orders wipe; this one fails safe.
     */
    fun disableAndWipe() {
        file.delete()
        FollowMeCrypto.deleteKey()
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
        if (!isEnabled()) return emptyList()
        if (sightings.isEmpty()) return read()

        val existing = read()
        val consent = existing.filterIsInstance<Record.Consent>().firstOrNull()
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
            (listOfNotNull(consent) + kept)
        } else {
            rewrite(consent, kept)
        }
    }

    /** Drops every sighting but keeps the feature on. */
    fun clearSightings(): List<Record> {
        if (!isEnabled()) return emptyList()
        val consent = read().filterIsInstance<Record.Consent>().firstOrNull()
        return rewrite(consent, emptyList())
    }

    /** Drops one tracker's sightings, keeping everything else. */
    fun deleteTracker(trackerId: String): List<Record> {
        if (!isEnabled()) return emptyList()
        val existing = read()
        val consent = existing.filterIsInstance<Record.Consent>().firstOrNull()
        val kept = existing.filterIsInstance<Record.Sighting>()
            .filterNot { it.trackerId == trackerId }
        return rewrite(consent, kept)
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
        if (!target.exists()) return emptyList()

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
                    val plain = FollowMeCrypto.open(sealed) ?: continue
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
    private fun rewrite(consent: Record.Consent?, sightings: List<Record.Sighting>): List<Record> {
        val payload = buildList {
            consent?.let { add(consentJson(it.atMs)) }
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
        return listOfNotNull(consent) + sightings
    }

    private fun appendRecords(payload: List<JSONObject>, truncate: Boolean) {
        writeTo(file, payload, truncate)
    }

    private fun writeTo(target: File, payload: List<JSONObject>, truncate: Boolean) {
        val fresh = truncate || !target.exists() || target.length() < MAGIC.size
        DataOutputStream(java.io.FileOutputStream(target, !fresh).buffered()).use { output ->
            if (fresh) output.write(MAGIC)
            for (json in payload) {
                val sealed = FollowMeCrypto.seal(json.toString().toByteArray(Charsets.UTF_8))
                output.writeInt(sealed.size)
                output.write(sealed)
            }
            output.flush()
        }
    }

    private fun consentJson(atMs: Long): JSONObject = JSONObject()
        .put(FIELD_TYPE, TYPE_CONSENT)
        .put(FIELD_AT, atMs)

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
        const val FILENAME = "followme.enc"

        /**
         * Plaintext file magic. Not a security measure - it is how [read] tells
         * "somebody else's file at this path" from "our file, empty".
         */
        val MAGIC = "KTDFM1\n".toByteArray(Charsets.US_ASCII)

        /** Framing sanity bound. A sighting record is a couple of hundred bytes. */
        const val MAX_RECORD_BYTES = 64 * 1024

        const val FIELD_TYPE = "t"
        const val FIELD_AT = "at"
        const val FIELD_ID = "id"
        const val FIELD_TRACKER_TYPE = "ty"
        const val FIELD_LAT = "lat"
        const val FIELD_LON = "lon"

        const val TYPE_CONSENT = "consent"
        const val TYPE_SIGHTING = "s"
    }
}
