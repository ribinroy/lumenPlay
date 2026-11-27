package com.ribin.lumenplay.ui.search

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.result.ActivityResult
import com.ribin.lumenplay.core.library.VoiceQuery
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow

/**
 * Voice search plumbing shared by the remote's mic / search key (MainActivity) and the
 * Search screen's mic key. The platform recogniser (on the waipu stick: Google TV's
 * Katniss `VoiceInputActivity`) does the listening; the app never records audio itself.
 * No recogniser → the key just opens Search (graceful degradation).
 */
object VoiceSearch {
    /** "Open Search" requests from the remote key: null = just open it, else run this query. */
    private val _open = MutableSharedFlow<String?>(extraBufferCapacity = 4, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val openRequests: SharedFlow<String?> = _open

    /** A recognised query waiting for the Search screen to pick it up (consumed once). */
    val pendingQuery = MutableStateFlow<String?>(null)

    /** Set by the nav graph: the remote key is ignored during playback / onboarding. */
    @Volatile var keyEnabled = false

    fun intent(): Intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        .putExtra(RecognizerIntent.EXTRA_PROMPT, "Search movies, shows and people")
        .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)

    fun available(ctx: Context): Boolean =
        runCatching { intent().resolveActivity(ctx.packageManager) != null }.getOrDefault(false)

    /** The cleaned query from a recogniser result, or null (cancelled / nothing heard). */
    fun queryOf(res: ActivityResult): String? {
        if (res.resultCode != Activity.RESULT_OK) return null
        val data = res.data ?: return null
        val results = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
        val scores = data.getFloatArrayExtra(RecognizerIntent.EXTRA_CONFIDENCE_SCORES)?.toList()
        return VoiceQuery.pick(results, scores)
    }

    /** Remote key result: open Search and (if something was heard) run [query]. */
    fun openSearch(query: String?) {
        if (query != null) pendingQuery.value = query
        _open.tryEmit(query)
    }
}
