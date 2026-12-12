package com.ribin.lumenplay.ui.player

import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.ServerSession
import com.ribin.lumenplay.core.playback.AudioTrack
import com.ribin.lumenplay.core.playback.DecisionInput
import com.ribin.lumenplay.core.playback.DeviceCaps
import com.ribin.lumenplay.core.playback.PlayMethod
import com.ribin.lumenplay.core.playback.PlaybackDecider
import com.ribin.lumenplay.core.playback.PlaybackItem
import com.ribin.lumenplay.core.playback.PlaybackRepository
import com.ribin.lumenplay.core.playback.PlaybackSource
import com.ribin.lumenplay.core.playback.SubtitleTrack
import com.ribin.lumenplay.core.playback.TrackPicker
import com.ribin.lumenplay.core.prefs.AppSettings
import com.ribin.lumenplay.core.resume.CrossResume
import com.ribin.lumenplay.core.resume.WatchedAnywhere
import com.ribin.lumenplay.data.AppGraph
import com.ribin.lumenplay.data.TitleIndex
import com.ribin.lumenplay.ui.nav.Routes
import java.util.Locale

/** A loaded title with its version and tracks picked. */
class Resolved(val loaded: PlaybackItem, val src: PlaybackSource, val audio: AudioTrack?, val subtitle: SubtitleTrack?)

/**
 * Turns a title loaded from its server into what to play: the newest resume point (local
 * memory, the other server's copy, "watched anywhere"), the best version for this device
 * (plus subtitles downloaded earlier) and the audio / subtitle tracks (the subtitle saved for the
 * title first, then Settings). Touches no player state.
 */
class TitleResolver(private val graph: AppGraph) {
    suspend fun resolve(s: ServerSession, id: String, fromServer: PlaybackItem, settings: AppSettings, caps: DeviceCaps): Resolved? {
        // local resume memory wins when it is newer than the server's last-played time
        // (a server only learns positions from LumenPlay while "Sync progress & watched" is on)
        val book = graph.resume.book.value
        val local = book.apply(fromServer.item)
        // cross-server resume: the other server's copy (or LumenPlay's memory of it) may be newer
        val key = "${Routes.serverKey(s.server)}:$id"
        val others = (graph.snapshot.value?.find(key) ?: TitleIndex.find(key))?.versions.orEmpty().map(book::apply)
        val crossed = CrossResume.apply(local, others)
        // "Watched on any server counts as watched": a copy watched anywhere starts from the top
        val watchedSomewhere = graph.settings.state.value.home.watchedAnywhere &&
            (listOf(local) + others).any { WatchedAnywhere.watched(it, book) }
        val loaded = fromServer.copy(item = if (watchedSomewhere) crossed.copy(played = true, resumePositionMs = 0L) else crossed)
        val src = pickSource(s, loaded, settings, caps)?.let { withDownloaded(it, loaded.item) } ?: return null
        val a = TrackPicker.audio(src.audio, settings.audio, Locale.getDefault().language)
        // the subtitle picked for this title last time (off included) wins over Settings
        val saved = graph.subtitleChoices.find(loaded.item.key, src.id)
        val sub = TrackPicker.initialSubtitle(src.subtitles, a, settings.subtitles, Locale.getDefault().language, saved)
        return Resolved(loaded, src, a, sub)
    }

    /** [src] plus the subtitles downloaded earlier for this title (files on this device). */
    private fun withDownloaded(src: PlaybackSource, m: MediaItem): PlaybackSource {
        val saved = runCatching { graph.onlineSubtitles.saved(m) }.getOrNull().orEmpty()
        return if (saved.isEmpty()) src else src.copy(subtitles = src.subtitles + saved.filter { s -> src.subtitles.none { it.id == s.id } })
    }

    companion object {
        /** Best version for this device: one that direct-plays, then the tallest picture. */
        fun pickSource(s: ServerSession, p: PlaybackItem, settings: AppSettings, caps: DeviceCaps): PlaybackSource? {
            val local = PlaybackRepository.isLocal(s)
            return p.sources.maxWithOrNull(
                compareBy<PlaybackSource>(
                    { src ->
                        val a = TrackPicker.audio(src.audio, settings.audio, Locale.getDefault().language)
                        val first = PlaybackDecider.plan(DecisionInput(s.server.kind, src, a, null, caps, settings.playback, settings.audio, settings.subtitles, local)).first()
                        when { first.bestEffort -> 0; first.method == PlayMethod.DIRECT_PLAY -> 3; first.method == PlayMethod.DIRECT_STREAM -> 2; else -> 1 }
                    },
                    { it.height ?: 0 },
                    { -it.index },
                ),
            )
        }
    }
}
