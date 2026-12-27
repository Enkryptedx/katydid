package com.katydid.app

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * "This one's mine" — the user's own gear, excluded from their own alerts.
 *
 * ## The problem this solves
 *
 * The detector is working correctly when it flags the AirTag in your wallet
 * and the Arlo camera on your porch. It is also useless, because an alert that
 * fires every day for your own property is an alert you learn to dismiss
 * without reading - and the one time it means something, you dismiss that too.
 * Letting a user retire their own devices is what keeps the remaining alerts
 * worth looking at.
 *
 * ## What this never does
 *
 * It does not change how anything is flagged. [SignatureMatch.surveillance] and
 * [WatchedTracker.flagged] are computed exactly as before and a marked device
 * is still detected, still listed and still shown with its match. The only
 * thing that changes is whether it *counts toward a verdict*. That separation
 * is deliberate: "I know about this one" and "this is not surveillance" are
 * different claims, and the app should only ever make the first on the user's
 * behalf.
 */

// ---------------------------------------------------------------------------
// Crypto
// ---------------------------------------------------------------------------

/**
 * AES-256-GCM sealing for the owner's device list.
 *
 * ## Why this is not [FollowMeCrypto]
 *
 * It is the same construction, deliberately duplicated rather than shared,
 * because the two keys must have **independent lifetimes**.
 * [FollowMeCrypto.deleteKey] runs whenever the user switches Following-me off,
 * and sharing an alias would mean that turning off follow-detection silently
 * made the list of your own devices unreadable - so your own AirTag would come
 * back as a threat the moment you disabled an unrelated feature.
 *
 * There is also no user secret in this path on purpose. The whitelist has to be
 * readable while Following-me is locked, because a user marking their own Arlo
 * camera on the Scan screen may never have enabled Following-me at all. The
 * key therefore lives only in the Keystore, which ties it to this install on
 * this device and nothing else.
 */
private object MineCrypto {

    private const val PROVIDER = "AndroidKeyStore"
    private const val KEY_ALIAS = "katydid.mine.wrap.v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128
    private const val GCM_IV_BYTES = 12
    private const val KEY_BITS = 256

    fun wrap(plaintext: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val iv = cipher.iv
        require(iv.size == GCM_IV_BYTES) { "unexpected GCM IV length ${iv.size}" }
        return iv + cipher.doFinal(plaintext)
    }

    fun unwrap(sealed: ByteArray): ByteArray? {
        if (sealed.size <= GCM_IV_BYTES) return null
        return runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                key(),
                GCMParameterSpec(GCM_TAG_BITS, sealed, 0, GCM_IV_BYTES),
            )
            cipher.doFinal(sealed, GCM_IV_BYTES, sealed.size - GCM_IV_BYTES)
        }.getOrNull()
    }

    /** Destroys the key, which makes any remaining file permanently unreadable. */
    fun deleteKey() {
        runCatching {
            KeyStore.getInstance(PROVIDER).apply { load(null) }.deleteEntry(KEY_ALIAS)
        }
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance(PROVIDER).apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        return generate()
    }

    private fun generate(): SecretKey {
        val base = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(KEY_BITS)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching {
                return generateWith(base.setIsStrongBoxBacked(true).build())
            }.onFailure { error ->
                // Only a StrongBox refusal is retried without it. Anything else
                // is a real failure and must not be papered over.
                if (error !is StrongBoxUnavailableException) throw error
            }
        }
        return generateWith(base.setIsStrongBoxBacked(false).build())
    }

    private fun generateWith(spec: KeyGenParameterSpec): SecretKey {
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER)
        generator.init(spec)
        return generator.generateKey()
    }
}

// ---------------------------------------------------------------------------
// Model
// ---------------------------------------------------------------------------

/**
 * One device the user has claimed as their own.
 *
 * [id] is the same key the radio store and the Following engine use —
 * `bt:<address>` or `wifi:<bssid>` — so a mark made on the Locate screen
 * suppresses the same device everywhere without a second identity scheme.
 *
 * ## How long an id stays true
 *
 * This is the honest limit of the feature and the UI says so. A Wi-Fi BSSID
 * does not change, so a marked access point - a home camera, a doorbell - stays
 * marked indefinitely. Tile and Chipolo use static hardware addresses and
 * behave the same.
 *
 * A separated Apple Find My tag holds one address for roughly 24 hours and then
 * rotates, so a marked AirTag will eventually reappear as a new device and has
 * to be marked again. That is a property of the tag, not a bug here, and the
 * alternative - matching on something softer, like the advertised name - would
 * let an attacker's tag inherit a whitelist entry by copying a name. A mark
 * that expires is safer than a mark that can be impersonated.
 *
 * [markedAtMs] is shown in the list so a stale entry is visible as stale.
 */
data class MyDeviceEntry(
    val id: String,
    /** What the device was called when marked, for the user's own list. */
    val label: String,
    val markedAtMs: Long,
    /**
     * The user's own name for it, e.g. "My wallet". Null when unnamed.
     *
     * Kept separate from [label] rather than overwriting it: [label] is what
     * the radio called the device and is still the honest answer to "what did
     * Katydid actually detect", while this is what the *user* calls it. Losing
     * the detected label would make an un-naming irreversible and would hide
     * the signature match behind a nickname.
     */
    val name: String? = null,
) {
    /** What to show the user: their name if they gave one, else the label. */
    val displayName: String get() = name?.takeIf { it.isNotBlank() } ?: label
}

/** A temporary suppression that expires on its own. */
data class SnoozeEntry(
    val id: String,
    val untilMs: Long,
)

// ---------------------------------------------------------------------------
// Store
// ---------------------------------------------------------------------------

/**
 * The owner's device list, sealed on disk.
 *
 * Written to `filesDir/mydevices.enc` — app-private internal storage, so no
 * other app can read it and no storage permission is involved. The plaintext
 * never touches disk: the JSON is sealed by [MineCrypto] before the write.
 *
 * Nothing here is ever transmitted. This class has no network code and the app
 * has exactly one outbound path (the static camera dataset download), which
 * does not read this file.
 */
class MyDevicesStore(context: Context) {

    private val file = File(context.applicationContext.filesDir, FILE_NAME)
    private val lock = Any()

    private var devices: MutableMap<String, MyDeviceEntry> = LinkedHashMap()
    private var snoozes: MutableMap<String, Long> = LinkedHashMap()
    private var loaded = false

    /** True when there is nothing marked and nothing snoozed. */
    val isEmpty: Boolean get() = synchronized(lock) { ensureLoaded(); devices.isEmpty() }

    fun entries(): List<MyDeviceEntry> = synchronized(lock) {
        ensureLoaded()
        devices.values.sortedByDescending { it.markedAtMs }
    }

    /** Live snoozes only; expired ones are dropped as a side effect. */
    fun activeSnoozes(nowMs: Long = System.currentTimeMillis()): List<SnoozeEntry> =
        synchronized(lock) {
            ensureLoaded()
            pruneSnoozes(nowMs)
            snoozes.map { SnoozeEntry(it.key, it.value) }.sortedBy { it.untilMs }
        }

    fun isMine(id: String): Boolean = synchronized(lock) { ensureLoaded(); devices.containsKey(id) }

    fun snoozedUntil(id: String, nowMs: Long = System.currentTimeMillis()): Long? =
        synchronized(lock) {
            ensureLoaded()
            val until = snoozes[id] ?: return null
            if (until <= nowMs) {
                snoozes.remove(id)
                persist()
                null
            } else {
                until
            }
        }

    /**
     * Whether this device should be left out of the alert maths right now.
     *
     * The single question every verdict asks. Marked devices are suppressed
     * permanently; snoozed ones until their expiry.
     */
    fun isSuppressed(id: String, nowMs: Long = System.currentTimeMillis()): Boolean =
        isMine(id) || snoozedUntil(id, nowMs) != null

    fun mark(id: String, label: String, nowMs: Long = System.currentTimeMillis()) {
        synchronized(lock) {
            ensureLoaded()
            devices[id] = MyDeviceEntry(id, label, nowMs)
            // A device the user owns does not also need a snooze.
            snoozes.remove(id)
            persist()
        }
    }

    fun unmark(id: String) {
        synchronized(lock) {
            ensureLoaded()
            if (devices.remove(id) != null) persist()
        }
    }

    /** The user's name for a device, or null when unmarked or unnamed. */
    fun nameOf(id: String): String? = synchronized(lock) {
        ensureLoaded()
        devices[id]?.name?.takeIf { it.isNotBlank() }
    }

    /**
     * Set or clear the user's name for a device already on the list.
     *
     * Deliberately does nothing for an unmarked device: a name is a property
     * of a claimed device, and allowing one without a claim would create a
     * second, invisible store of identifiers that nothing in the UI lists or
     * can remove.
     */
    fun rename(id: String, name: String?) {
        synchronized(lock) {
            ensureLoaded()
            val existing = devices[id] ?: return
            devices[id] = existing.copy(name = name?.trim()?.takeIf { it.isNotEmpty() })
            persist()
        }
    }

    fun snooze(id: String, forMs: Long = Tuning.SNOOZE_MS, nowMs: Long = System.currentTimeMillis()) {
        synchronized(lock) {
            ensureLoaded()
            snoozes[id] = nowMs + forMs
            persist()
        }
    }

    fun clearSnooze(id: String) {
        synchronized(lock) {
            ensureLoaded()
            if (snoozes.remove(id) != null) persist()
        }
    }

    /**
     * Delete everything, including the key.
     *
     * Deleting the file alone would leave the Keystore entry behind; deleting
     * the key as well means that even a forensic recovery of the file from
     * unallocated storage yields ciphertext nobody can open, including us.
     */
    fun forgetAll() {
        synchronized(lock) {
            devices = LinkedHashMap()
            snoozes = LinkedHashMap()
            loaded = true
            file.delete()
            MineCrypto.deleteKey()
        }
    }

    private fun ensureLoaded() {
        if (loaded) return
        loaded = true
        if (!file.exists()) return
        val sealed = runCatching { file.readBytes() }.getOrNull() ?: return
        val plain = MineCrypto.unwrap(sealed)
        if (plain == null) {
            // Unreadable: a restored backup sealed by a key this install does
            // not have, or a wiped Keystore. Removing it is the only honest
            // option - a list that cannot be read also cannot be shown to the
            // user or removed by them, and leaving it would mean the app was
            // holding a file it can never account for.
            file.delete()
            return
        }
        runCatching {
            val root = JSONObject(String(plain, Charsets.UTF_8))
            val deviceArray = root.optJSONArray("devices") ?: JSONArray()
            for (index in 0 until deviceArray.length()) {
                val item = deviceArray.optJSONObject(index) ?: continue
                val id = item.optString("id").takeIf { it.isNotEmpty() } ?: continue
                devices[id] = MyDeviceEntry(
                    id = id,
                    label = item.optString("label").ifEmpty { id },
                    markedAtMs = item.optLong("markedAt"),
                    // Absent in a v1 file, which loads as an unnamed entry
                    // rather than failing - the schema only ever gained a
                    // field, so there is nothing to migrate.
                    name = item.optString("name").takeIf { it.isNotEmpty() },
                )
            }
            val snoozeArray = root.optJSONArray("snoozes") ?: JSONArray()
            for (index in 0 until snoozeArray.length()) {
                val item = snoozeArray.optJSONObject(index) ?: continue
                val id = item.optString("id").takeIf { it.isNotEmpty() } ?: continue
                snoozes[id] = item.optLong("until")
            }
            pruneSnoozes(System.currentTimeMillis())
        }
    }

    private fun pruneSnoozes(nowMs: Long) {
        val expired = snoozes.filterValues { it <= nowMs }.keys
        if (expired.isNotEmpty()) {
            expired.forEach { snoozes.remove(it) }
            persist()
        }
    }

    private fun persist() {
        val root = JSONObject()
        root.put("version", 1)
        val deviceArray = JSONArray()
        for (entry in devices.values) {
            deviceArray.put(
                JSONObject()
                    .put("id", entry.id)
                    .put("label", entry.label)
                    .put("markedAt", entry.markedAtMs)
                    .apply { entry.name?.let { put("name", it) } },
            )
        }
        root.put("devices", deviceArray)
        val snoozeArray = JSONArray()
        for ((id, until) in snoozes) {
            snoozeArray.put(JSONObject().put("id", id).put("until", until))
        }
        root.put("snoozes", snoozeArray)

        val sealed = runCatching {
            MineCrypto.wrap(root.toString().toByteArray(Charsets.UTF_8))
        }.getOrNull() ?: return

        // Temp-and-rename, so a kill mid-write cannot leave a half-sealed file
        // that then fails to open and gets deleted as unreadable.
        val temp = File(file.parentFile, "$FILE_NAME.part")
        runCatching {
            temp.writeBytes(sealed)
            if (!temp.renameTo(file)) {
                temp.copyTo(file, overwrite = true)
                temp.delete()
            }
        }.onFailure { temp.delete() }
    }

    private companion object {
        const val FILE_NAME = "mydevices.enc"
    }
}

// ---------------------------------------------------------------------------
// Compose state
// ---------------------------------------------------------------------------

/**
 * Observable wrapper, so marking a device recomposes the verdict immediately.
 *
 * [revision] is bumped on every change and read by the screens, which is what
 * makes "This one's mine" clear a red banner on the same frame rather than at
 * the next radio tick.
 */
@Stable
class MyDevicesState(private val store: MyDevicesStore) {

    var revision by mutableStateOf(0)
        private set

    var entries by mutableStateOf(store.entries())
        private set

    var snoozes by mutableStateOf(store.activeSnoozes())
        private set

    fun isMine(id: String): Boolean = store.isMine(id)

    fun nameOf(id: String): String? = store.nameOf(id)

    fun rename(id: String, name: String?) {
        store.rename(id, name)
        refresh()
    }

    fun snoozedUntil(id: String): Long? = store.snoozedUntil(id)

    fun isSuppressed(id: String): Boolean = store.isSuppressed(id)

    fun mark(id: String, label: String) {
        store.mark(id, label)
        refresh()
    }

    fun unmark(id: String) {
        store.unmark(id)
        refresh()
    }

    fun snooze(id: String) {
        store.snooze(id)
        refresh()
    }

    fun forgetAll() {
        store.forgetAll()
        refresh()
    }

    /** Drops expired snoozes and republishes. Cheap; safe to call on a tick. */
    fun refresh() {
        entries = store.entries()
        snoozes = store.activeSnoozes()
        revision++
    }
}

@Composable
fun rememberMyDevices(context: Context): MyDevicesState {
    val store = remember(context) { MyDevicesStore(context.applicationContext) }
    return remember(store) { MyDevicesState(store) }
}
