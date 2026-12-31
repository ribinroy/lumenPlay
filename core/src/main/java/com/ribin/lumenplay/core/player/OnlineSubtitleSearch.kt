package com.ribin.lumenplay.core.player

import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.playback.SubtitleTrack
import com.ribin.lumenplay.core.subtitles.OnlineSubtitle
import com.ribin.lumenplay.core.subtitles.SearchLanguages
import com.ribin.lumenplay.core.subtitles.ServerSubtitlesUnavailable
import com.ribin.lumenplay.core.subtitles.SubtitleSearch
import com.ribin.lumenplay.core.subtitles.SubtitleSearchText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import com.ribin.lumenplay.core.net.runSuspendCatching

/**
 * Subtitles → "Search online…": the playing version's own server searches ([SubtitleSearch]:
 * Jellyfin / Emby RemoteSearch, Plex on-demand subtitles) and keeps the file it downloads as an
 * external stream every client sees. The sheet's search and download state lives in [ui]'s
 * [PlayerUi.subSearch]. Results for a title the player has moved on from ([current] no longer
 * matches) are dropped.
 */
class OnlineSubtitleSearch(
    private val scope: CoroutineScope,
    /** The search for a title (null: nothing is playing from a server). */
    private val searchFor: (MediaItem) -> SubtitleSearch?,
    /** Download a result to the server, then its new stream. */
    private val fetch: suspend (MediaItem, OnlineSubtitle) -> SubtitleTrack,
    private val ui: MutableStateFlow<PlayerUi>,
    private val current: () -> MediaItem?,
) {
    private var job: Job? = null

    /** Search [m] in [choice]'s languages. Replaces a search still running (its late answer is dropped). */
    fun open(m: MediaItem, choice: SearchLanguages) {
        val languages = choice.searched
        ui.update { it.copy(subSearch = SubtitleSearchUi(languages = SubtitleSearchText.languages(languages), choice = choice)) }
        job?.cancel()
        job = scope.launch {
            val search = searchFor(m)
            val res = if (search == null) Result.failure(IllegalStateException("Nothing is playing from a server.")) else runSuspendCatching { search.search(languages) }
            ensureActive() // another language was picked, or the sheet closed, meanwhile
            if (current()?.key != m.key) return@launch
            ui.update { cur ->
                val s = cur.subSearch ?: return@update cur
                cur.copy(subSearch = res.fold(
                    { r -> s.copy(loading = false, source = r.label, results = r.results, error = if (r.results.isEmpty()) "Nothing found for this title in ${s.languages}." else null) },
                    { e ->
                        // nothing found / no plugin / no permission: what the server said (SubtitleSearchText)
                        if (e is ServerSubtitlesUnavailable) PlayerLog.i { "subtitle search: ${e.reason}: ${e.message}" } else PlayerLog.w(e) { "subtitle search failed" }
                        s.copy(loading = false, source = search?.label.orEmpty(), error = e.message ?: "Couldn't search for subtitles.")
                    },
                ))
            }
        }
    }

    fun close() {
        job?.cancel()
        ui.update { it.copy(subSearch = null) }
    }

    /** Download [r] for [m]; on success [onAdded] gets the new track (the sheet is still open). */
    fun download(m: MediaItem, r: OnlineSubtitle, onAdded: (SubtitleTrack) -> Unit) {
        val s0 = ui.value.subSearch ?: return
        if (s0.downloading != null) return
        ui.update { it.copy(subSearch = s0.copy(downloading = r.key, downloadError = null)) }
        job = scope.launch {
            val res = runSuspendCatching { fetch(m, r) }
            if (current()?.key != m.key) return@launch
            res.onSuccess(onAdded).onFailure { e ->
                PlayerLog.w(e) { "subtitle download failed" }
                ui.update { cur -> cur.copy(subSearch = cur.subSearch?.copy(downloading = null, downloadError = e.message ?: "Download failed.")) }
            }
        }
    }
}
