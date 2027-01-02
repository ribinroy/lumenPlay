package com.ribin.lumenplay.core.store

import com.ribin.lumenplay.core.kv.KvKey
import com.ribin.lumenplay.core.kv.KvSnapshot
import com.ribin.lumenplay.core.kv.stringKey
import java.util.concurrent.atomic.AtomicBoolean
import com.ribin.lumenplay.core.security.LegacySecrets
import com.ribin.lumenplay.core.profiles.Profile
import com.ribin.lumenplay.core.profiles.ProfileJson
import com.ribin.lumenplay.core.profiles.ProfileScope
import com.ribin.lumenplay.core.kv.KeyValueStore
import com.ribin.lumenplay.core.security.Secrets
import com.ribin.lumenplay.core.util.Js
import com.ribin.lumenplay.core.util.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * A non-owner profile's own sign-ins, kept so picking it again needs no new switch / Quick
 * Connect. A PIN-protected Plex user's token is never stored (the PIN is asked every time).
 */
data class ProfileSecrets(
    val plexServerToken: String? = null,
    val plexAccountToken: String? = null,
    val jellyfinToken: String? = null,
    val jellyfinUserId: String? = null,
) {
    fun encode(): String = buildJsonObject {
        plexServerToken?.let { put("pS", it) }
        plexAccountToken?.let { put("pA", it) }
        jellyfinToken?.let { put("jT", it) }
        jellyfinUserId?.let { put("jU", it) }
    }.toString()

    override fun toString() = "ProfileSecrets(plex=${plexServerToken != null}, jellyfin=${jellyfinToken != null}, jellyfinUserId=$jellyfinUserId)"

    companion object {
        fun decode(text: String?): ProfileSecrets? {
            if (text.isNullOrBlank()) return null
            val o = runCatching { Js.parseObject(text) }.getOrNull() ?: return null
            return ProfileSecrets(o.str("pS"), o.str("pA"), o.str("jT"), o.str("jU"))
        }
    }
}

/**
 * Profiles state on disk: the last active profile, the last known profile list (so the
 * launch picker can show at once) and per-profile sign-ins (Keystore-encrypted, like the
 * servers' tokens).
 */
class ProfileStore(private val store: KeyValueStore, private val secretBox: Secrets) {

    suspend fun activeId(): String = store.data.first()[ACTIVE] ?: Profile.OWNER

    suspend fun setActive(id: String) { store.edit { it[ACTIVE] = id } }

    suspend fun cachedProfiles(): List<Profile> = ProfileJson.decode(store.data.first()[PROFILES])

    suspend fun saveProfiles(profiles: List<Profile>) { store.edit { it[PROFILES] = ProfileJson.encode(profiles) } }

    /** Keystore work (decrypt, and sealing old plaintext once) runs on [Dispatchers.IO]. */
    suspend fun secrets(profileId: String): ProfileSecrets? = withContext(Dispatchers.IO) {
        LegacySecrets.sealOnce(legacySealed, store, secretBox, ::secretKeys)
        store.data.first()[secretKey(profileId)]?.let { ProfileSecrets.decode(secretBox.decrypt(it)) }
    }

    suspend fun saveSecrets(profileId: String, secrets: ProfileSecrets) {
        val enc = withContext(Dispatchers.IO) { secretBox.encrypt(secrets.encode()) }
        store.edit { it[secretKey(profileId)] = enc }
    }

    /** Every profile's own sign-ins gone ("Forgot PIN?" signs out everyone). */
    suspend fun clearSecrets() { store.edit { p -> secretKeys(p).forEach { p.remove(it) } } }

    private fun secretKey(id: String): KvKey<String> = stringKey(ProfileScope.key(SECRET, id))

    private val legacySealed = AtomicBoolean(false)

    internal companion object {
        /** Every profile's sign-ins key present in [p] ("secret", "secret@<id>"). */
        fun secretKeys(p: KvSnapshot): List<KvKey<String>> =
            p.asMap().keys.map { it.name }.filter { it == SECRET || it.startsWith("$SECRET@") }.map { stringKey(it) }

        private const val SECRET = "secret"
        private val ACTIVE = stringKey("active_profile")
        private val PROFILES = stringKey("profiles")
    }
}
