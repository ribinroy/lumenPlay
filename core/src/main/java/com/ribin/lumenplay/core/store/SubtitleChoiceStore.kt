package com.ribin.lumenplay.core.store

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.ribin.lumenplay.core.playback.SavedSubtitle
import com.ribin.lumenplay.core.playback.SubtitleChoice
import com.ribin.lumenplay.core.playback.SubtitleChoiceBook
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import com.ribin.lumenplay.core.net.runSuspendCatching

/**
 * The subtitle picked for each title ([SubtitleChoiceBook]), in the "lumenplay_subtitles"
 * DataStore (plain JSON — nothing secret). Device-wide, like the subtitle files kept on this
 * device. Read when a title opens, written when the user picks a
 * subtitle (or turns them off) in the player.
 */
class SubtitleChoiceStore(context: Context) {
    private val appContext = context.applicationContext
    private val store get() = appContext.subtitleDataStore

    val book: Flow<SubtitleChoiceBook> =
        store.data.map { SubtitleChoiceBook.decode(it[CHOICES]) }.flowOn(Dispatchers.IO)

    suspend fun find(itemKey: String, sourceId: String?): SavedSubtitle? =
        runSuspendCatching { book.first().find(itemKey, sourceId) }.getOrNull()

    suspend fun remember(itemKey: String, sourceId: String?, choice: SubtitleChoice) {
        store.edit { it[CHOICES] = SubtitleChoiceBook.decode(it[CHOICES]).with(itemKey, sourceId, choice).encode() }
    }

    /**
     * Older versions kept an OpenSubtitles.com API key / sign-in here (encrypted): subtitle search
     * goes through the servers now, so it is deleted (once; a no-op afterwards).
     */
    suspend fun forgetOpenSubtitlesAccount() {
        runCatching { if (store.data.first().contains(OPENSUBTITLES_ACCOUNT)) store.edit { it.remove(OPENSUBTITLES_ACCOUNT) } }
    }

    private companion object {
        val CHOICES = stringPreferencesKey("choices")
        /** The removed OpenSubtitles account (see [forgetOpenSubtitlesAccount]). */
        val OPENSUBTITLES_ACCOUNT = stringPreferencesKey("opensubtitles")
    }
}

/** Device-wide subtitle data: the per-title choices ([SubtitleChoiceStore]). */
internal val Context.subtitleDataStore by preferencesDataStore(name = "lumenplay_subtitles")
