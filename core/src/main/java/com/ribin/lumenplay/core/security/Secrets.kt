package com.ribin.lumenplay.core.security

/**
 * Encrypts small secrets (server tokens, profile sign-ins) at rest. Android: the Keystore-backed
 * core.platform.SecretBox. Stored values carry a prefix; values without it are plaintext (old
 * builds) and [decrypt] returns them as-is.
 */
interface Secrets {
    fun isEncrypted(value: String): Boolean
    fun encrypt(plain: String): String

    /** Plaintext for a stored value; "" if it can't be decrypted (e.g. key lost). */
    fun decrypt(stored: String): String
}
