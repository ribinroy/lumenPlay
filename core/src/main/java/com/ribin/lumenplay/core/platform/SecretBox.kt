package com.ribin.lumenplay.core.platform

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.ribin.lumenplay.core.security.Secrets
import com.ribin.lumenplay.core.util.CoreLog
import java.security.KeyStore
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypts small secrets (Plex / Jellyfin tokens) at rest with an AES-256-GCM key held
 * in the Android Keystore — the key never leaves the keystore, so a copy of the app's
 * DataStore file alone doesn't reveal the tokens. Copied from LumenTV.
 *
 * Stored format: "enc1:" + base64(iv || ciphertext+tag). Values without the prefix are
 * treated as plaintext and returned as-is.
 */
object SecretBox : Secrets {
    private const val TAG = "SecretBox"
    private const val PREFIX = "enc1:"
    private const val ALIAS = "lumenplay_tokens_v1"
    private const val IV_LEN = 12

    // Keystore ops cost a few ms each on the stick; tokens are read on every refresh.
    private val decrypted = ConcurrentHashMap<String, String>()

    override fun isEncrypted(value: String) = value.startsWith(PREFIX)

    override fun encrypt(plain: String): String {
        if (plain.isEmpty()) return plain
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val out = cipher.iv + cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val stored = PREFIX + Base64.encodeToString(out, Base64.NO_WRAP)
        decrypted[stored] = plain
        return stored
    }

    /** Plaintext for a stored value; "" if it can't be decrypted (e.g. key lost). */
    override fun decrypt(stored: String): String {
        if (!isEncrypted(stored)) return stored
        decrypted[stored]?.let { return it }
        return runCatching {
            val raw = Base64.decode(stored.removePrefix(PREFIX), Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, raw, 0, IV_LEN))
            String(cipher.doFinal(raw, IV_LEN, raw.size - IV_LEN), Charsets.UTF_8)
        }.onSuccess { decrypted[stored] = it }
            .onFailure { CoreLog.w(TAG, "decrypt failed — sign in again", it) }
            .getOrDefault("")
    }

    @Synchronized
    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }
}
