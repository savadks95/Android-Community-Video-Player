package app.tgplayer.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypts small secrets (sign-in tokens, drive passwords) at rest with an AES-256-GCM key kept in the
 * AndroidKeyStore. The key is hardware-backed (TEE/StrongBox) on most phones and can't be exported even by
 * root, so a stored value is useless if the prefs file is lifted off the device (a dumped backup, raw flash).
 *
 * What it does NOT stop: root using the key at runtime while the device is unlocked, or an update signed with
 * the same key reading the data as the same app — those are the signing-key / root risks in wiki/security.md,
 * not something storage encryption can close. Scope ladder: platform crypto only, no dependency.
 */
object SecretBox {
    private const val KEYSTORE = "AndroidKeyStore"
    private const val ALIAS = "tgplayer_secret_v1"
    private const val PREFIX = "enc1:" // marks a value this wrote; anything else is legacy plaintext
    private const val IV_LEN = 12
    private const val TAG_BITS = 128

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).apply {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build(),
            )
        }.generateKey()
    }

    /** `enc1:` + base64(iv‖ciphertext). The cipher picks a fresh random IV per call (GCM must never reuse one). */
    @Synchronized
    fun encrypt(plaintext: String): String =
        try {
            val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
            val ct = c.doFinal(plaintext.toByteArray(Charsets.UTF_8))
            PREFIX + Base64.encodeToString(c.iv + ct, Base64.NO_WRAP)
        } catch (e: Exception) {
            // tails: rare broken-Keystore device states → fall back to plaintext so sign-in still works (today's
            // behaviour). Ceiling: at-rest protection only when Keystore is healthy. Upgrade: warn the user once.
            plaintext
        }

    /** Reverses [encrypt]; a value without the [PREFIX] marker is pre-encryption plaintext, returned as is. */
    @Synchronized
    fun decrypt(stored: String): String {
        if (!stored.startsWith(PREFIX)) return stored
        return try {
            val blob = Base64.decode(stored.removePrefix(PREFIX), Base64.NO_WRAP)
            val c = Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, blob, 0, IV_LEN))
            }
            String(c.doFinal(blob, IV_LEN, blob.size - IV_LEN), Charsets.UTF_8)
        } catch (e: Exception) {
            // Key invalidated (e.g. all biometrics removed) or data corrupt: treat as absent — the user signs in
            // again — rather than crash every read.
            ""
        }
    }
}
