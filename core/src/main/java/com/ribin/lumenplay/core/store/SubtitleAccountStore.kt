package com.ribin.lumenplay.core.store

import kotlinx.coroutines.flow.onStart
import java.util.concurrent.atomic.AtomicBoolean
import com.ribin.lumenplay.core.security.LegacySecrets
import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.ribin.lumenplay.core.security.SecretBox
import com.ribin.lumenplay.core.subtitles.OpenSubtitlesAccount
import com.ribin.lumenplay.core.util.Js
import com.ribin.lumenplay.core.util.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The OpenSubtitles.com API key and optional sign-in, AES-GCM encrypted with the Keystore
 * key ([SecretBox]) like the server tokens. Device-wide (not per profile).
 */
class SubtitleAccountStore(context: Context) {
    private val appContext = context.applicationContext
    private val store get() = appContext.subtitleAccountDataStore
    private val legacySealed = AtomicBoolean(false)

    val account: Flow<OpenSubtitlesAccount> =
        store.data
            .onStart { LegacySecrets.sealOnce(legacySealed, store) { listOf(ACCOUNT) } }
            .map { decode(it[ACCOUNT]?.let(SecretBox::decrypt)) }.flowOn(Dispatchers.IO)

    suspend fun read(): OpenSubtitlesAccount = account.first()

    suspend fun save(account: OpenSubtitlesAccount) {
        val json = buildJsonObject {
            put("k", account.apiKey.trim())
            account.username?.trim()?.takeIf { it.isNotEmpty() }?.let { put("u", it) }
            account.password?.takeIf { it.isNotEmpty() }?.let { put("p", it) }
        }.toString()
        val enc = withContext(Dispatchers.IO) { SecretBox.encrypt(json) }
        store.edit { it[ACCOUNT] = enc }
    }

    suspend fun clear() { store.edit { it.remove(ACCOUNT) } }

    private fun decode(text: String?): OpenSubtitlesAccount {
        if (text.isNullOrBlank()) return OpenSubtitlesAccount("")
        val o = runCatching { Js.parseObject(text) }.getOrNull() ?: return OpenSubtitlesAccount("")
        return OpenSubtitlesAccount(o.str("k").orEmpty(), o.str("u"), o.str("p"))
    }

    private companion object {
        val ACCOUNT = stringPreferencesKey("opensubtitles")
    }
}

/** Device-wide subtitle data: the OpenSubtitles account and the per-title choices ([SubtitleChoiceStore]). */
internal val Context.subtitleAccountDataStore by preferencesDataStore(name = "lumenplay_subtitles")
