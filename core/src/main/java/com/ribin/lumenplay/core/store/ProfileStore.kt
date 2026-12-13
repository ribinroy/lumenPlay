package com.ribin.lumenplay.core.store

import java.util.concurrent.atomic.AtomicBoolean
import com.ribin.lumenplay.core.security.LegacySecrets
import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.ribin.lumenplay.core.profiles.Profile
import com.ribin.lumenplay.core.profiles.ProfileJson
import com.ribin.lumenplay.core.profiles.ProfileScope
import com.ribin.lumenplay.core.security.SecretBox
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
class ProfileStore(context: Context) {
    private val appContext = context.applicationContext
    private val store get() = appContext.profileDataStore

    suspend fun activeId(): String = store.data.first()[ACTIVE] ?: Profile.OWNER

    suspend fun setActive(id: String) { store.edit { it[ACTIVE] = id } }

    suspend fun cachedProfiles(): List<Profile> = ProfileJson.decode(store.data.first()[PROFILES])

    suspend fun saveProfiles(profiles: List<Profile>) { store.edit { it[PROFILES] = ProfileJson.encode(profiles) } }

    /** Keystore work (decrypt, and sealing old plaintext once) runs on [Dispatchers.IO]. */
    suspend fun secrets(profileId: String): ProfileSecrets? = withContext(Dispatchers.IO) {
        LegacySecrets.sealOnce(legacySealed, store, ::secretKeys)
        store.data.first()[secretKey(profileId)]?.let { ProfileSecrets.decode(SecretBox.decrypt(it)) }
    }

    suspend fun saveSecrets(profileId: String, secrets: ProfileSecrets) {
        val enc = withContext(Dispatchers.IO) { SecretBox.encrypt(secrets.encode()) }
        store.edit { it[secretKey(profileId)] = enc }
    }


    private fun secretKey(id: String): Preferences.Key<String> = stringPreferencesKey(ProfileScope.key(SECRET, id))

    private val legacySealed = AtomicBoolean(false)

    internal companion object {
        /** Every profile's sign-ins key present in [p] ("secret", "secret@<id>"). */
        fun secretKeys(p: Preferences): List<Preferences.Key<String>> =
            p.asMap().keys.map { it.name }.filter { it == SECRET || it.startsWith("$SECRET@") }.map { stringPreferencesKey(it) }

        private const val SECRET = "secret"
        private val ACTIVE = stringPreferencesKey("active_profile")
        private val PROFILES = stringPreferencesKey("profiles")
    }
}

private val Context.profileDataStore by preferencesDataStore(name = "lumenplay_profiles")
