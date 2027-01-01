package com.ribin.lumenplay.core.store

import com.ribin.lumenplay.core.kv.KeyValueStore
import com.ribin.lumenplay.core.kv.stringKey
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.net.runSuspendCatching
import com.ribin.lumenplay.core.playback.LanguagePick
import com.ribin.lumenplay.core.playback.ShowLanguage
import com.ribin.lumenplay.core.playback.ShowLanguageBook
import com.ribin.lumenplay.core.playback.TitleLanguages
import com.ribin.lumenplay.core.profiles.Profile
import com.ribin.lumenplay.core.profiles.ProfileScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first

/**
 * The audio / subtitle language picked per show and movie ([ShowLanguageBook]), on this device
 * only. Each profile ([profile] = who's watching, Kids too) has its own. Written when the user
 * picks a track in the player, read when a title opens.
 */
class ShowLanguageStore(
    private val store: KeyValueStore,
    private val profile: StateFlow<String> = MutableStateFlow(Profile.OWNER),
    private val now: () -> Long = System::currentTimeMillis,
) {
    private fun key() = stringKey(ProfileScope.key("show_languages", profile.value))

    suspend fun find(item: MediaItem): TitleLanguages? =
        runSuspendCatching { ShowLanguageBook.decode(store.data.first()[key()]).find(ShowLanguage.key(item)) }.getOrNull()

    suspend fun rememberAudio(item: MediaItem, pick: LanguagePick) = change(item) { k, at -> withAudio(k, pick, at) }

    suspend fun rememberSubtitle(item: MediaItem, pick: LanguagePick) = change(item) { k, at -> withSubtitle(k, pick, at) }

    private suspend fun change(item: MediaItem, edit: ShowLanguageBook.(String, Long) -> ShowLanguageBook) {
        val k = ShowLanguage.key(item) ?: return
        val stored = key()
        val at = now()
        store.edit { it[stored] = ShowLanguageBook.decode(it[stored]).edit(k, at).encode() }
    }
}
