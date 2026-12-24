package com.katydid.app

import android.content.Context
import android.util.Base64
import org.json.JSONObject
import java.io.File
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * The knowledge half of the "Following me" lock: the user's code or safe word,
 * and the envelope that makes it cryptographically necessary.
 *
 * ## The construction, exactly
 *
 * Three keys, two of which are never written down anywhere:
 *
 * ```
 *   DEK   32 random bytes from SecureRandom. Seals every log record.
 *         Exists only in process memory, only while unlocked.
 *
 *   KEK   PBKDF2WithHmacSHA512(secret, salt, FOLLOW_KDF_ITERATIONS) -> 256 bits
 *         Re-derived from what the user types. Never stored, never cached.
 *
 *   WRAP  AES-256-GCM in AndroidKeyStore, hardware-bound, non-exportable.
 *         See FollowMeCrypto. Never leaves the TEE/StrongBox.
 * ```
 *
 * The envelope written to `followme.lock` is, per unlock path:
 *
 * ```
 *   inner  = AES-GCM(KEK,  DEK)     ->  iv(12) || ct(32) || tag(16)
 *   blob   = AES-GCM(WRAP, inner)   ->  iv(12) || ct(60) || tag(16)
 * ```
 *
 * To recover the DEK you must peel both layers, and the two layers are held by
 * different parties: the outer one by this phone's secure hardware, the inner
 * one by the user's memory. Neither alone is sufficient and neither is
 * optional. That is the "genuinely required" part of the ask, and it is an
 * actual cryptographic AND rather than a UI check in front of an unprotected
 * file.
 *
 * ## Why the Keystore layer is on the OUTSIDE
 *
 * This ordering is the single most important decision in the file, and it is
 * what makes a 4-digit code defensible at all.
 *
 * A 4-digit code is ~13.3 bits of entropy: 10,000 candidates, which any
 * attacker grinds through instantly *if they can test them offline*. With the
 * hardware layer outermost there is nothing to test against. An attacker who
 * has pulled `followme.lock` onto a workstation holds a blob they cannot even
 * begin to attack, because the KEK-encrypted material is not visible until the
 * WRAP layer comes off, and that layer only comes off inside this app on this
 * phone. Had the layers been reversed — secret outside, hardware inside — the
 * attacker would see KEK-protected bytes directly and the code would be worth
 * nothing.
 *
 * So guessing is forced on-device and in-process, which is exactly where it can
 * be counted and slowed. See [throttleUntil].
 *
 * ## Why PBKDF2 and not Argon2id
 *
 * Argon2id is the better password hash in general and was the preference. It is
 * not used here, and the reason is specific rather than lazy: Argon2 on Android
 * means a native library (`argon2kt` or a hand-rolled JNI build), which adds
 * .so payloads for four ABIs to an APK that is already 25 MB, and adds an NDK
 * dependency to a build that currently has none.
 *
 * What Argon2id buys over PBKDF2 is *memory hardness* — resistance to an
 * attacker who parallelises guessing across GPUs or ASICs. That attack is an
 * offline attack. The Keystore envelope above has already made offline guessing
 * impossible, so the property Argon2id would add is the one property this
 * construction does not need. PBKDF2WithHmacSHA512 ships in the platform at
 * API 26, costs nothing to carry, and at
 * [Tuning.FOLLOW_KDF_ITERATIONS] iterations it is the on-device cost that
 * matters: roughly a second per attempt on the phone itself.
 *
 * If the hardware layer were ever dropped, this trade would have to be revisited
 * immediately. It is sound *because* of the envelope, not on its own.
 *
 * ## There is no stored verifier
 *
 * Nothing in `followme.lock` can confirm a guess except the GCM tag on the
 * inner layer. A wrong code produces a tag failure and no DEK; that is the
 * whole of the check. The file holds the salt, the iteration count, the
 * algorithm name and the two blobs — no hash of the secret, no truncated
 * digest, nothing that could be checked against a candidate independently.
 *
 * ## No wipe-on-failure, deliberately
 *
 * A wrong-guess limit that destroys the record would be a weapon pointed at the
 * user. Somebody who finds this feature and wants the evidence gone only has to
 * type rubbish into it ten times. Failures cost time, escalating steeply, and
 * never cost data.
 */
object FollowMeSecret {

    /** Which kind of secret the user chose. Shown back to them on unlock. */
    enum class Kind { PIN, PHRASE }

    /** What the unlock screen needs to know without opening anything. */
    data class Lock(val kind: Kind, val hasRecovery: Boolean)

    /** The product of a successful setup. */
    data class Created(
        val dek: ByteArray,
        /** Non-null only when the user asked for one. Shown once, never stored. */
        val recoveryCode: String?,
    )

    sealed interface UnlockResult {
        /** The data key, in memory, for this app session. */
        data class Success(val dek: ByteArray) : UnlockResult

        /** Wrong secret. [fails] is the running count, [waitUntilMs] the penalty. */
        data class Wrong(val fails: Int, val waitUntilMs: Long) : UnlockResult

        /** Refused without checking: still inside a penalty window. */
        data class Throttled(val waitUntilMs: Long) : UnlockResult

        /** No lock, no hardware key, or this path was never set up. */
        data object Unavailable : UnlockResult
    }

    private const val LOCK_FILE = "followme.lock"
    private const val TRIES_FILE = "followme.tries"

    private const val KDF_ALGORITHM = "PBKDF2WithHmacSHA512"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128
    private const val GCM_IV_BYTES = 12
    private const val DEK_BYTES = 32
    private const val SALT_BYTES = 16

    /**
     * Crockford's base32 alphabet: no I, L, O or U, so a handwritten recovery
     * code cannot be ruined by a one/ell or zero/oh mix-up, and cannot
     * accidentally spell anything. [normalise] folds the lookalikes back in.
     */
    private const val BASE32 = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"

    /** 20 bytes = 160 bits = exactly 32 alphabet characters, no padding. */
    private const val RECOVERY_BYTES = 20

    private const val PATH_SECRET = "secret"
    private const val PATH_RECOVERY = "recovery"

    private val random = SecureRandom()

    /**
     * In-memory failure count, so a single app session cannot guess faster than
     * the file-backed counter allows even if the file is being deleted between
     * attempts by something outside the app.
     */
    @Volatile
    private var sessionFails = 0

    private fun lockFile(context: Context) = File(context.filesDir, LOCK_FILE)
    private fun triesFile(context: Context) = File(context.filesDir, TRIES_FILE)

    /** True when a lock has been set up. Says nothing about whether it opens. */
    fun hasLock(context: Context): Boolean = lockFile(context).exists()

    /** What kind of secret to ask for, and whether a recovery path exists. */
    fun readLock(context: Context): Lock? = runCatching {
        val json = JSONObject(lockFile(context).readText(Charsets.UTF_8))
        if (json.optInt(FIELD_VERSION) != FORMAT_VERSION) return null
        val paths = json.optJSONObject(FIELD_PATHS) ?: return null
        val secret = paths.optJSONObject(PATH_SECRET) ?: return null
        Lock(
            kind = if (secret.optString(FIELD_KIND) == KIND_PIN) Kind.PIN else Kind.PHRASE,
            hasRecovery = paths.has(PATH_RECOVERY),
        )
    }.getOrNull()

    /**
     * Validates a candidate secret against the rules for its kind.
     *
     * @return null when acceptable, or the reason to show the user.
     */
    fun reject(secret: String, kind: Kind): String? = when (kind) {
        Kind.PIN -> when {
            secret.length != Tuning.FOLLOW_PIN_DIGITS ->
                "Enter ${Tuning.FOLLOW_PIN_DIGITS} digits."
            !secret.all { it.isDigit() } -> "Digits only."
            else -> null
        }
        Kind.PHRASE -> when {
            secret.length < Tuning.FOLLOW_PHRASE_MIN_CHARS ->
                "Use at least ${Tuning.FOLLOW_PHRASE_MIN_CHARS} characters."
            secret.isBlank() -> "Enter a safe word."
            else -> null
        }
    }

    /**
     * Sets up the lock and returns the fresh data key.
     *
     * Any earlier lock, counter and hardware key are destroyed first, so
     * enabling can never land on leftovers from a previous opt-in — which also
     * means a ciphertext log recovered from an old backup cannot be opened by
     * the new key, whatever secret its owner knows.
     *
     * Runs off the main thread: the KDF is deliberately slow.
     */
    fun create(
        context: Context,
        secret: String,
        kind: Kind,
        withRecovery: Boolean,
    ): Created? = runCatching {
        wipe(context)
        FollowMeCrypto.deleteKey()
        FollowMeCrypto.deleteLegacyKey()

        val dek = ByteArray(DEK_BYTES).also { random.nextBytes(it) }

        val secretSalt = ByteArray(SALT_BYTES).also { random.nextBytes(it) }
        val secretBlob = envelope(dek, secret, secretSalt)

        val recoveryCode = if (withRecovery) generateRecoveryCode() else null
        val recoverySalt = recoveryCode?.let {
            ByteArray(SALT_BYTES).also { salt -> random.nextBytes(salt) }
        }
        val recoveryBlob = recoveryCode?.let { envelope(dek, normalise(it), recoverySalt!!) }

        val paths = JSONObject().put(
            PATH_SECRET,
            JSONObject()
                .put(FIELD_KIND, if (kind == Kind.PIN) KIND_PIN else KIND_PHRASE)
                .put(FIELD_SALT, b64(secretSalt))
                .put(FIELD_BLOB, b64(secretBlob)),
        )
        if (recoveryBlob != null) {
            paths.put(
                PATH_RECOVERY,
                JSONObject()
                    .put(FIELD_SALT, b64(recoverySalt!!))
                    .put(FIELD_BLOB, b64(recoveryBlob)),
            )
        }

        val json = JSONObject()
            .put(FIELD_VERSION, FORMAT_VERSION)
            .put(FIELD_KDF, KDF_ALGORITHM)
            .put(FIELD_ITERATIONS, Tuning.FOLLOW_KDF_ITERATIONS)
            .put(FIELD_PATHS, paths)

        lockFile(context).writeText(json.toString(), Charsets.UTF_8)

        // Written at zero rather than left absent, so that a *missing* counter
        // alongside a present lock is unambiguously tampering and can be
        // penalised as such. See throttleUntil.
        writeTries(context, 0)
        sessionFails = 0

        Created(dek = dek, recoveryCode = recoveryCode)
    }.getOrNull()

    /**
     * Tries to open the envelope.
     *
     * The counter is incremented **before** the attempt and only cleared on
     * success, so killing the app mid-guess costs the attempt rather than
     * refunding it.
     *
     * Runs off the main thread.
     */
    fun unlock(context: Context, entry: String, viaRecovery: Boolean): UnlockResult {
        if (!hasLock(context) || !FollowMeCrypto.hasKey()) return UnlockResult.Unavailable

        val waitUntil = throttleUntil(context)
        if (waitUntil > System.currentTimeMillis()) return UnlockResult.Throttled(waitUntil)

        val json = runCatching { JSONObject(lockFile(context).readText(Charsets.UTF_8)) }
            .getOrNull() ?: return UnlockResult.Unavailable
        val path = json.optJSONObject(FIELD_PATHS)
            ?.optJSONObject(if (viaRecovery) PATH_RECOVERY else PATH_SECRET)
            ?: return UnlockResult.Unavailable

        val salt = runCatching { unb64(path.getString(FIELD_SALT)) }.getOrNull()
            ?: return UnlockResult.Unavailable
        val blob = runCatching { unb64(path.getString(FIELD_BLOB)) }.getOrNull()
            ?: return UnlockResult.Unavailable
        val iterations = json.optInt(FIELD_ITERATIONS, Tuning.FOLLOW_KDF_ITERATIONS)

        val fails = readTries(context) + 1
        sessionFails = maxOf(sessionFails, fails)
        writeTries(context, fails)

        val secret = if (viaRecovery) normalise(entry) else entry
        val dek = open(blob, secret, salt, iterations)

        return if (dek != null) {
            writeTries(context, 0)
            sessionFails = 0
            UnlockResult.Success(dek)
        } else {
            UnlockResult.Wrong(fails = fails, waitUntilMs = penaltyUntil(fails))
        }
    }

    /**
     * When the next attempt is allowed, as epoch millis. Zero means now.
     *
     * ## Rolling the counter back does not help
     *
     * The counter file is sealed under the hardware key, so editing it fails
     * GCM's tag and reads as unreadable. Deleting it is the only move left, and
     * a *missing* counter beside a *present* lock is therefore treated as
     * tampering and penalised at [Tuning.FOLLOW_LOCK_TAMPER_FAILS] rather than
     * reset to zero. An attacker who deletes it before every guess pins the
     * penalty at that tier instead of climbing to the top one — which caps them
     * near one guess an hour, so the full 10,000-candidate space for a 4-digit
     * code still takes well over a year. They cannot get below it.
     *
     * It is capped at that tier rather than the maximum on purpose: a user
     * whose files were restored oddly loses an hour, not a day.
     *
     * ## What this is NOT
     *
     * This delay is enforced by the app, not by the hardware — Keystore has no
     * notion of our secret, and its own lockout primitive
     * (`setUserAuthenticationRequired`) gates on the device lock screen, which
     * the attacker holding an unlocked phone has already passed. What makes the
     * app-enforced delay hold is one level down: the wrapping key belongs to
     * *this installed app's identity*, so a patched Katydid with the delay
     * removed cannot be installed over it — Android refuses an APK signed with
     * a different key — and uninstalling to make room destroys the Keystore
     * entry, and with it the only copy of the outer layer. Bypassing the
     * throttle destroys the thing being attacked.
     */
    fun throttleUntil(context: Context): Long {
        val fails = maxOf(readTries(context), sessionFails)
        return penaltyUntil(fails)
    }

    /** The running failure count, for the screen to show. */
    fun failureCount(context: Context): Int = maxOf(readTries(context), sessionFails)

    /**
     * Deletes the lock and the counter.
     *
     * Called as part of turning the feature off, alongside wiping the log and
     * destroying the hardware key. Does not touch the key itself; the caller
     * owns that ordering.
     */
    fun wipe(context: Context) {
        lockFile(context).delete()
        triesFile(context).delete()
        sessionFails = 0
    }

    // ---- envelope ----

    /** `AES-GCM(WRAP, AES-GCM(KEK, dek))` — hardware on the outside. */
    private fun envelope(dek: ByteArray, secret: String, salt: ByteArray): ByteArray {
        val kek = derive(secret, salt, Tuning.FOLLOW_KDF_ITERATIONS)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        val iv = ByteArray(GCM_IV_BYTES).also { random.nextBytes(it) }
        cipher.init(Cipher.ENCRYPT_MODE, kek, GCMParameterSpec(GCM_TAG_BITS, iv))
        val inner = iv + cipher.doFinal(dek)
        return FollowMeCrypto.wrap(inner)
    }

    /**
     * Peels both layers, or returns null.
     *
     * Hardware first — if that fails there is no point deriving anything, and
     * on a phone that is not this phone it always fails. Every failure returns
     * null for the same reason it does in [FollowMeCrypto.unwrap]: a wrong
     * secret, a wrong phone and an edited file all call for the same answer.
     */
    private fun open(
        blob: ByteArray,
        secret: String,
        salt: ByteArray,
        iterations: Int,
    ): ByteArray? {
        val inner = FollowMeCrypto.unwrap(blob) ?: return null
        if (inner.size <= GCM_IV_BYTES) return null
        return runCatching {
            val kek = derive(secret, salt, iterations)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                kek,
                GCMParameterSpec(GCM_TAG_BITS, inner, 0, GCM_IV_BYTES),
            )
            cipher.doFinal(inner, GCM_IV_BYTES, inner.size - GCM_IV_BYTES)
        }.getOrNull()
    }

    /**
     * PBKDF2-HMAC-SHA512 over the typed secret.
     *
     * The char array is cleared afterwards. That is hygiene rather than a
     * guarantee — the `String` the UI handed over is immutable and sits in the
     * heap until GC — but it costs one line and shortens the window.
     */
    private fun derive(secret: String, salt: ByteArray, iterations: Int): SecretKeySpec {
        val chars = secret.toCharArray()
        val spec = PBEKeySpec(chars, salt, iterations, DEK_BYTES * 8)
        try {
            val bytes = SecretKeyFactory.getInstance(KDF_ALGORITHM)
                .generateSecret(spec).encoded
            return SecretKeySpec(bytes, "AES")
        } finally {
            spec.clearPassword()
            chars.fill('\u0000')
        }
    }

    // ---- attempt counter ----

    private fun penaltyUntil(fails: Int): Long {
        val tier = Tuning.FOLLOW_LOCK_TIERS.lastOrNull { fails >= it.first } ?: return 0L
        return lastFailAt + tier.second
    }

    @Volatile
    private var lastFailAt = 0L

    private fun readTries(context: Context): Int {
        val file = triesFile(context)
        if (!file.exists()) {
            // Missing counter beside a present lock: tampering, not a fresh
            // start. See throttleUntil.
            return if (hasLock(context)) Tuning.FOLLOW_LOCK_TAMPER_FAILS else 0
        }
        val plain = runCatching { FollowMeCrypto.unwrap(file.readBytes()) }.getOrNull()
            ?: return Tuning.FOLLOW_LOCK_TAMPER_FAILS
        return runCatching {
            val json = JSONObject(String(plain, Charsets.UTF_8))
            lastFailAt = maxOf(lastFailAt, json.optLong(FIELD_AT))
            json.optInt(FIELD_FAILS)
        }.getOrDefault(Tuning.FOLLOW_LOCK_TAMPER_FAILS)
    }

    private fun writeTries(context: Context, fails: Int) {
        val now = System.currentTimeMillis()
        if (fails > 0) lastFailAt = now else lastFailAt = 0L
        runCatching {
            val json = JSONObject().put(FIELD_FAILS, fails).put(FIELD_AT, now)
            triesFile(context).writeBytes(
                FollowMeCrypto.wrap(json.toString().toByteArray(Charsets.UTF_8)),
            )
        }
    }

    // ---- recovery code ----

    /**
     * 160 bits, rendered as eight groups of four Crockford base32 characters.
     *
     * Groups because this is written on paper by hand, and `7H3K-QM2V-...` is
     * transcribed correctly far more often than a 32-character run. The string
     * itself — normalised — is what feeds the KDF; there is no decode step, so
     * a code with a stray space or a lowercase letter still opens the envelope.
     */
    private fun generateRecoveryCode(): String {
        val bytes = ByteArray(RECOVERY_BYTES).also { random.nextBytes(it) }
        val chars = StringBuilder(RECOVERY_BYTES * 8 / 5)
        var buffer = 0
        var bits = 0
        for (byte in bytes) {
            buffer = (buffer shl 8) or (byte.toInt() and 0xFF)
            bits += 8
            while (bits >= 5) {
                chars.append(BASE32[(buffer shr (bits - 5)) and 0x1F])
                bits -= 5
            }
        }
        return chars.chunked(4).joinToString("-")
    }

    /**
     * Folds a typed recovery code back to its canonical form.
     *
     * Uppercases, drops anything that is not an alphabet character, and maps
     * the lookalikes Crockford excluded precisely so they could be mapped: I
     * and L to 1, O to 0.
     */
    fun normalise(code: String): String = buildString {
        for (raw in code.uppercase()) {
            val c = when (raw) {
                'I', 'L' -> '1'
                'O' -> '0'
                else -> raw
            }
            if (c in BASE32) append(c)
        }
    }

    private fun b64(bytes: ByteArray): String = Base64.encodeToString(bytes, Base64.NO_WRAP)
    private fun unb64(text: String): ByteArray = Base64.decode(text, Base64.NO_WRAP)

    private const val FORMAT_VERSION = 2
    private const val FIELD_VERSION = "v"
    private const val FIELD_KDF = "kdf"
    private const val FIELD_ITERATIONS = "iter"
    private const val FIELD_PATHS = "paths"
    private const val FIELD_KIND = "kind"
    private const val FIELD_SALT = "salt"
    private const val FIELD_BLOB = "blob"
    private const val FIELD_FAILS = "f"
    private const val FIELD_AT = "at"
    private const val KIND_PIN = "pin"
    private const val KIND_PHRASE = "phrase"
}
