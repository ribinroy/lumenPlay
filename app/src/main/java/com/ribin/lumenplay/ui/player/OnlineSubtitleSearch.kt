package com.ribin.lumenplay.ui.player

import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.playback.SubtitleTrack
import com.ribin.lumenplay.core.prefs.Languages
import com.ribin.lumenplay.core.subtitles.OnlineSubtitle
import com.ribin.lumenplay.core.subtitles.OpenSubtitlesException
import com.ribin.lumenplay.data.OnlineSubtitles
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Subtitles → "Search online…" (OpenSubtitles; files stay on this device): the sheet's
 * search and download state in [ui]'s [PlayerUi.subSearch]. Results for a title the player
 * has moved on from ([current] no longer matches) are dropped.
 */
class OnlineSubtitleSearch(
    private val scope: CoroutineScope,
    private val subtitles: () -> OnlineSubtitles,
    private val ui: MutableStateFlow<PlayerUi>,
    private val current: () -> MediaItem?,
) {
    private var job: Job? = null

    /** Search [m] in [languages] (ISO 639-2 codes, in order). */
    fun open(m: MediaItem, languages: List<String>) {
        ui.update { it.copy(subSearch = SubtitleSearchUi(languages = languages.joinToString(" · ") { l -> Languages.name(l) })) }
        job?.cancel()
        job = scope.launch {
            val res = runCatching { subtitles().search(m, languages) }
            if (current()?.key != m.key) return@launch
            ui.update { cur ->
                val s = cur.subSearch ?: return@update cur
                cur.copy(subSearch = res.fold(
                    { found -> s.copy(loading = false, results = found, error = if (found.isEmpty()) "Nothing found for this title in ${s.languages}." else null) },
                    { e ->
                        PlayerLog.w(e) { "subtitle search failed" }
                        val noKey = (e as? OpenSubtitlesException)?.kind == OpenSubtitlesException.Kind.NO_KEY
                        s.copy(loading = false, needsKey = noKey, error = e.message ?: "Couldn't search for subtitles.")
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
        ui.update { it.copy(subSearch = s0.copy(downloading = r.fileId, downloadError = null)) }
        job = scope.launch {
            val res = runCatching { subtitles().download(m, r) }
            if (current()?.key != m.key) return@launch
            res.onSuccess(onAdded).onFailure { e ->
                PlayerLog.w(e) { "subtitle download failed" }
                ui.update { cur -> cur.copy(subSearch = cur.subSearch?.copy(downloading = null, downloadError = e.message ?: "Download failed.")) }
            }
        }
    }
}
