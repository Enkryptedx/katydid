package com.katydid.app

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec

/**
 * The hardware half of the "Following me" lock.
 *
 * ## What changed in Stage B, and why
 *
 * In Stage A this object held the key that sealed each log record directly.
 * That gave a real guarantee against a copied file, but not against the threat
 * that actually matters here: somebody holding the *unlocked phone*. The key
 * was bound to the app, so the app could read its own log whenever it ran —
 * and so could anyone who had the phone open in their hand.
 *
 * Stage B demotes this key to a **wrapper**. It no longer touches a record.
 * What it encrypts is one short blob — the already-secret-encrypted data key —
 * and that is the whole point: see [FollowMeSecret] for the envelope. The
 * record key itself now exists only in memory, only after the user has entered
 * something only they know.
 *
 * ## The property this key contributes
 *
 * A 256-bit AES key is generated *inside* the `AndroidKeyStore` provider and
 * never leaves it. [wrapKey] hands back a handle, not key material: the bytes
 * live in the TEE, or in StrongBox where the phone has one, and every operation
 * is performed by that hardware on the app's behalf. `getEncoded()` returns
 * null for such a key, which is exactly the property wanted.
 *
 * That makes it the **device-binding** factor. A 4-digit code has about 13 bits
 * of entropy and would fall to a wordlist in milliseconds — *if* an attacker
 * could guess against it offline. Because the secret-encrypted blob is itself
 * sealed under this key, an attacker holding a copy of app-private storage
 * cannot even begin guessing: there is nothing to guess *against* until the
 * outer layer comes off, and the outer layer only comes off on this phone, in
 * this app. Guessing is forced on-device and in-process, where it is slow,
 * visible and rate-limited.
 *
 * It is also **app-identity bound**, which is the part that makes the app's own
 * rate limiting more than decoration. Keystore keys belong to the installed
 * app's UID. A patched Katydid with the delay loop removed cannot be installed
 * over this one — Android refuses an APK signed with a different key — and
 * uninstalling to make room destroys the Keystore entry with it. The attacker's
 * own tampering is what takes the key away.
 *
 * ## What this still does NOT defend against
 *
 * Said plainly, because a security claim that overreaches is worse than none:
 *
 * - **A live root exploit attached to the running process, while unlocked.**
 *   Once the user has entered their secret, the data key is in this process's
 *   memory. Anything with that process can read it. The lock raises the floor
 *   from "pull the file" to "be inside the app during an unlocked session".
 * - **Shoulder-surfing, coercion, or a secret the user told someone.** No
 *   cipher helps here, which is why the setup screens say to choose something
 *   the person they are worried about would not guess.
 * - **Malware installed as another app.** It cannot use this key — key access
 *   is scoped to the owning app — but app-private storage already blocks it on
 *   a non-rooted device, so the encryption is not what stops it.
 *
 * ## Why not Jetpack Security
 *
 * `androidx.security:security-crypto` would wrap some of this and is the
 * conventional answer. It is also deprecated as of `1.1.0-alpha06` with no
 * replacement, and it has no concept of a user-supplied secret in the envelope
 * at all, which is the entire feature. `KeyGenParameterSpec` and `Cipher` do
 * what is needed on every API level this app supports, with no dependency.
 */
object FollowMeCrypto {

    private const val PROVIDER = "AndroidKeyStore"

    /**
     * The Stage B wrapping key.
     *
     * A new alias rather than a reuse of the Stage A one, because the key's
     * *role* changed: a reader finding `log.v1` still in the store should not
     * have to wonder whether it is a record key or a wrapper. [deleteLegacyKey]
     * clears the old alias on enable.
     */
    const val KEY_ALIAS = "katydid.followme.wrap.v2"

    /** Stage A's record key. Only ever deleted now, never used. */
    private const val LEGACY_KEY_ALIAS = "katydid.followme.log.v1"

    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128
    private const val GCM_IV_BYTES = 12
    private const val KEY_BITS = 256

    /**
     * Where the key actually ended up, for the UI to report honestly.
     *
     * The app asks for StrongBox and accepts the TEE; it never asserts which
     * one it got. [describe] renders this, so the screen says what is true of
     * *this* phone rather than repeating a marketing claim.
     */
    enum class Backing { STRONGBOX, TRUSTED_ENVIRONMENT, SOFTWARE, UNKNOWN }

    /**
     * Fetches the wrapping key, generating it on first use.
     *
     * Generation is idempotent by alias: a key already in the store is reused,
     * so this is safe to call on every wrap and unwrap.
     */
    fun wrapKey(): SecretKey {
        val store = KeyStore.getInstance(PROVIDER).apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        return generate()
    }

    /**
     * Destroys the wrapping key.
     *
     * This is the most complete half of wiping the feature. Deleting the log
     * removes the records; deleting this key removes any possibility of ever
     * unwrapping the data key again — so a copy of `followme.enc` and
     * `followme.lock` that somebody already took becomes permanently
     * unreadable, with or without the user's secret. After this, the records
     * are gone for everyone, including the user.
     */
    fun deleteKey() {
        runCatching {
            KeyStore.getInstance(PROVIDER).apply { load(null) }.deleteEntry(KEY_ALIAS)
        }
    }

    /** Clears Stage A's record key, which Stage B has no use for. */
    fun deleteLegacyKey() {
        runCatching {
            KeyStore.getInstance(PROVIDER).apply { load(null) }.deleteEntry(LEGACY_KEY_ALIAS)
        }
    }

    /** True when a wrapping key exists. Does not create one. */
    fun hasKey(): Boolean = runCatching {
        KeyStore.getInstance(PROVIDER).apply { load(null) }.containsAlias(KEY_ALIAS)
    }.getOrDefault(false)

    /**
     * Seals a blob under the hardware key, returning `IV || ciphertext || tag`.
     *
     * The IV comes back out of the cipher because Keystore chose it.
     * `AndroidKeyStore` sets `setRandomizedEncryptionRequired` by default and
     * will **reject** an application-supplied IV for GCM encryption — which is
     * the platform keeping the app away from this mode's catastrophic failure,
     * an IV reused under one key. Take the refusal rather than working around
     * it.
     */
    fun wrap(plaintext: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, wrapKey())
        val iv = cipher.iv
        require(iv.size == GCM_IV_BYTES) { "unexpected GCM IV length ${iv.size}" }
        return iv + cipher.doFinal(plaintext)
    }

    /**
     * Unseals a blob, or returns null.
     *
     * Null covers every failure the same way on purpose: a missing key, a
     * truncated blob, a flipped bit and a deliberately edited blob are all
     * simply unreadable, and the caller's correct response to each is
     * identical. GCM's tag is what makes tampering detectable rather than
     * silently successful — which is load-bearing for the attempt counter,
     * where an attacker's motive to edit the file is obvious.
     */
    fun unwrap(sealed: ByteArray): ByteArray? {
        if (sealed.size <= GCM_IV_BYTES) return null
        return runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                wrapKey(),
                GCMParameterSpec(GCM_TAG_BITS, sealed, 0, GCM_IV_BYTES),
            )
            cipher.doFinal(sealed, GCM_IV_BYTES, sealed.size - GCM_IV_BYTES)
        }.getOrNull()
    }

    /**
     * Where the existing key lives, asked of the key itself.
     *
     * Read from `KeyInfo` rather than inferred from what was requested, because
     * [generate] falls back when StrongBox is unavailable and the fallback must
     * not be reported as the thing it fell back from.
     */
    fun backing(): Backing = runCatching {
        val key = wrapKey()
        val factory = SecretKeyFactory.getInstance(key.algorithm, PROVIDER)
        val info = factory.getKeySpec(key, KeyInfo::class.java) as KeyInfo
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            when (info.securityLevel) {
                KeyProperties.SECURITY_LEVEL_STRONGBOX -> Backing.STRONGBOX
                KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT -> Backing.TRUSTED_ENVIRONMENT
                KeyProperties.SECURITY_LEVEL_SOFTWARE -> Backing.SOFTWARE
                else -> Backing.UNKNOWN
            }
        } else {
            // Pre-31 the platform only distinguishes secure hardware from not,
            // with no way to ask which kind. Reporting TEE for "yes" is the
            // honest reading: it is at least the TEE, possibly better.
            @Suppress("DEPRECATION")
            if (info.isInsideSecureHardware) Backing.TRUSTED_ENVIRONMENT else Backing.SOFTWARE
        }
    }.getOrDefault(Backing.UNKNOWN)

    /** One plain-language line for the screen. No jargon, no overclaim. */
    fun describe(backing: Backing): String = when (backing) {
        Backing.STRONGBOX ->
            "Your code is checked by this phone's security chip, so it cannot be " +
                "guessed at on another machine."
        Backing.TRUSTED_ENVIRONMENT ->
            "Your code is checked by this phone's secure hardware, so it cannot be " +
                "guessed at on another machine."
        Backing.SOFTWARE ->
            "This phone has no secure hardware for the key, so the system protects " +
                "it instead. The record is still encrypted and still needs your code."
        Backing.UNKNOWN ->
            "The record is encrypted with a key this app cannot read or export, and " +
                "needs your code to open."
    }

    /**
     * Creates the wrapping key, preferring StrongBox and accepting the TEE.
     *
     * StrongBox is a discrete chip and exists from API 28 on the devices that
     * ship one; asking for it where there is none throws at *generation* time,
     * so the fallback has to be a catch rather than a capability check. There
     * is no `hasStrongBox` that can be trusted ahead of the attempt — the
     * feature flag exists but has historically been wrong on some devices, and
     * a key that fails to generate would take the whole feature down with it.
     *
     * Deliberately NOT set: `setUserAuthenticationRequired`. It is the obvious
     * reach for rate limiting, and it is the wrong tool twice over. It gates on
     * the *device* lock screen — a fingerprint or the phone's own PIN — which
     * is precisely what Charlie ruled out: the person holding an unlocked phone
     * has already passed it, and a fingerprint can be taken from someone who is
     * being coerced. It would also put a biometric prompt in front of a screen
     * the user opens because they feel unsafe. The rate limiting this feature
     * needs is against *our* secret, which Keystore has no notion of, so it is
     * built in [FollowMeSecret] against a counter this key seals.
     */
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
