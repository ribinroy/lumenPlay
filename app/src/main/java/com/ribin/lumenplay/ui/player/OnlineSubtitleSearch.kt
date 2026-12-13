package com.ribin.lumenplay.ui.player

import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.playback.SubtitleTrack
import com.ribin.lumenplay.core.prefs.Languages
import com.ribin.lumenplay.core.subtitles.OnlineSubtitle
import com.ribin.lumenplay.core.subtitles.OpenSubtitlesException
import com.ribin.lumenplay.core.subtitles.SubtitleSearch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import com.ribin.lumenplay.core.net.runSuspendCatching

/**
 * Subtitles → "Search online…": the title's server first (Jellyfin / Emby keep the file as an
 * external stream every client sees), OpenSubtitles otherwise (the file stays on this device) —
 * [SubtitleSearch] decides. The sheet's search and download state lives in [ui]'s
 * [PlayerUi.subSearch]. Results for a title the player has moved on from ([current] no longer
 * matches) are dropped.
 */
class OnlineSubtitleSearch(
    private val scope: CoroutineScope,
    /** The search for a title (server first, OpenSubtitles as the fallback). */
    private val searchFor: (MediaItem) -> SubtitleSearch,
    /** Download a result: to the server (then its new stream) or to this device (a local track). */
    private val fetch: suspend (MediaItem, OnlineSubtitle) -> SubtitleTrack,
    private val ui: MutableStateFlow<PlayerUi>,
    private val current: () -> MediaItem?,
) {
    private var job: Job? = null

    /** Search [m] in [languages] (ISO 639-2 codes, in order). */
    fun open(m: MediaItem, languages: List<String>) {
        ui.update { it.copy(subSearch = SubtitleSearchUi(languages = languages.joinToString(" · ") { l -> Languages.name(l) })) }
        job?.cancel()
        job = scope.launch {
            val search = searchFor(m)
            val res = runSuspendCatching { search.search(languages) }
            if (current()?.key != m.key) return@launch
            search.serverSkipped?.let { PlayerLog.i { "server subtitle search not used (${it.reason}): ${it.message}" } }
            ui.update { cur ->
                val s = cur.subSearch ?: return@update cur
                cur.copy(subSearch = res.fold(
                    { r -> s.copy(loading = false, source = r.label, results = r.results, error = if (r.results.isEmpty()) "Nothing found for this title in ${s.languages}." else null) },
                    { e ->
                        PlayerLog.w(e) { "subtitle search failed" }
                        val noKey = (e as? OpenSubtitlesException)?.kind == OpenSubtitlesException.Kind.NO_KEY
                        s.copy(loading = false, source = SubtitleSearch.OPENSUBTITLES, needsKey = noKey, error = e.message ?: "Couldn't search for subtitles.")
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
