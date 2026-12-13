package com.ribin.lumenplay.core.security

import com.ribin.lumenplay.core.kv.KeyValueStore
import com.ribin.lumenplay.core.kv.KvKey
import com.ribin.lumenplay.core.kv.KvSnapshot
import com.ribin.lumenplay.core.kv.MutableKvSnapshot
import com.ribin.lumenplay.core.util.CoreLog
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * Secrets stored as plaintext (no `enc1:` prefix: written before encryption existed, or
 * copied over from an old backup) still read fine ([Secrets.decrypt] returns them as-is),
 * but they'd stay plaintext on disk for good. The stores call [sealOnce] before their first
 * read, which re-saves every such value through [Secrets.encrypt].
 * [plaintext] / [seal] are pure (the cipher is injected): JVM-tested with a fake one.
 */
internal object LegacySecrets {
    /** The keys among [keys] whose value in [p] is non-empty plaintext. */
    fun plaintext(p: KvSnapshot, keys: Collection<KvKey<String>>, isEncrypted: (String) -> Boolean): List<KvKey<String>> =
        keys.filter { k -> p[k]?.let { it.isNotEmpty() && !isEncrypted(it) } == true }

    /** Replaces each plaintext value among [keys] in [p] with [encrypt]'s result; how many it sealed. */
    fun seal(p: MutableKvSnapshot, keys: Collection<KvKey<String>>, isEncrypted: (String) -> Boolean, encrypt: (String) -> String): Int {
        val found = plaintext(p, keys, isEncrypted)
        found.forEach { k -> p[k] = encrypt(p[k]!!) }
        return found.size
    }

    /**
     * Once per [done] flag (i.e. per store and process): seals the plaintext secrets among
     * [keys] (a function, for keys that depend on what is stored, such as per-profile ones).
     * Keystore work runs on [Dispatchers.IO]. A failure is logged and the read goes on: the
     * value still works as plaintext, and the next launch tries again.
     */
    suspend fun sealOnce(done: AtomicBoolean, store: KeyValueStore, secrets: Secrets, keys: (KvSnapshot) -> Collection<KvKey<String>>) {
        if (!done.compareAndSet(false, true)) return
        try {
            withContext(Dispatchers.IO) {
                val now = store.data.first()
                if (plaintext(now, keys(now), secrets::isEncrypted).isEmpty()) return@withContext
                store.edit { p -> seal(p, keys(p), secrets::isEncrypted, secrets::encrypt) }
            }
        } catch (e: CancellationException) {
            done.set(false)
            throw e
        } catch (e: Exception) {
            CoreLog.w("SecretBox", "couldn't encrypt a legacy plaintext secret", e)
        }
    }
}
