package com.ribin.lumenplay.ui.player

import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.ServerSession
import com.ribin.lumenplay.core.playback.Codecs
import com.ribin.lumenplay.core.playback.DecisionInput
import com.ribin.lumenplay.core.playback.DeviceCaps
import com.ribin.lumenplay.core.playback.HdrKind
import com.ribin.lumenplay.core.playback.LanguagePick
import com.ribin.lumenplay.core.playback.PlayMethod
import com.ribin.lumenplay.core.playback.PlayableFiles
import com.ribin.lumenplay.core.playback.PlaybackDecider
import com.ribin.lumenplay.core.playback.PlaybackItem
import com.ribin.lumenplay.core.playback.PlaybackRepository
import com.ribin.lumenplay.core.playback.PlaybackSource
import com.ribin.lumenplay.core.playback.TrackPicker
import com.ribin.lumenplay.core.playback.VideoInfo
import com.ribin.lumenplay.core.prefs.AppSettings
import com.ribin.lumenplay.core.resume.CrossResume
import com.ribin.lumenplay.core.resume.WatchedAnywhere
import com.ribin.lumenplay.core.player.Resolved
import com.ribin.lumenplay.data.AppGraph
import com.ribin.lumenplay.data.TitleIndex
import com.ribin.lumenplay.ui.nav.Routes
import java.util.Locale

/**
 * Turns a title loaded from its server into what to play: the newest resume point (local
 * memory, the other server's copy, "watched anywhere"), the best version for this device
 * (plus subtitles downloaded earlier) and the audio / subtitle tracks (the subtitle saved for the
 * title first, then the language picked for its show, then Settings). Touches no player state.
 */
class TitleResolver(private val graph: AppGraph) {
    /** [fileId] = the file chosen on Details (null, or no longer there: the remembered choice, else the best one). */
    suspend fun resolve(s: ServerSession, id: String, fromServer: PlaybackItem, settings: AppSettings, caps: DeviceCaps, fileId: String? = null): Resolved? {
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
        val title = fromServer.copy(item = if (watchedSomewhere) crossed.copy(played = true, resumePositionMs = 0L) else crossed)
        // the language picked while watching this show (or movie), on any server
        val picked = graph.showLanguages.find(title.item)
        val file = title.sources.firstOrNull { it.id == fileId } ?: pickSource(s, title, settings, caps, picked?.audio, graph.versionChoices::pick) ?: return null
        val loaded = graph.playback().forSource(s, title, file)
        val src = withDownloaded(file, loaded.item)
        val a = TrackPicker.audio(src.audio, settings.audio, Locale.getDefault().language, picked?.audio)
        // the subtitle picked for this title last time (off included) wins over its show's language and Settings
        val saved = graph.subtitleChoices.find(loaded.item.key, src.id)
        val sub = TrackPicker.initialSubtitle(src.subtitles, a, settings.subtitles, Locale.getDefault().language, saved, picked?.subtitle)
        return Resolved(loaded, src, a, sub, saved?.takeIf { it.sameSource }?.choice?.offsets.orEmpty())
    }

    /** [src] plus the subtitles downloaded earlier for this title (files on this device). */
    private fun withDownloaded(src: PlaybackSource, m: MediaItem): PlaybackSource {
        val saved = runCatching { graph.savedSubtitles.saved(m) }.getOrNull().orEmpty()
        return if (saved.isEmpty()) src else src.copy(subtitles = src.subtitles + saved.filter { s -> src.subtitles.none { it.id == s.id } })
    }

    companion object {
        /**
         * The file to play when none was asked for: the one remembered for the title or its show,
         * else the best-ranked ([PlayableFiles.pick]) of those this device plays most directly
         * (direct play, else direct stream, else converted; the quality caps count).
         */
        fun pickSource(
            s: ServerSession, p: PlaybackItem, settings: AppSettings, caps: DeviceCaps, language: LanguagePick? = null,
            pick: (List<MediaItem>, (MediaItem) -> Boolean) -> Int = { e, fits -> PlayableFiles.pick(e, null, null, fits) },
        ): PlaybackSource? {
            if (p.sources.size < 2) return p.sources.firstOrNull()
            val local = PlaybackRepository.isLocal(s)
            val levels = p.sources.associate { src ->
                val a = TrackPicker.audio(src.audio, settings.audio, Locale.getDefault().language, language)
                val first = PlaybackDecider.plan(DecisionInput(s.server.kind, src, a, null, caps, settings.playback, settings.audio, settings.subtitles, local)).first()
                src.id to when { first.bestEffort -> 0; first.method == PlayMethod.DIRECT_PLAY -> 3; first.method == PlayMethod.DIRECT_STREAM -> 2; else -> 1 }
            }
            val best = levels.values.max()
            val entries = PlayableFiles.expand(listOf(p.item))
            if (entries.size < 2) return p.sources.maxWithOrNull(compareBy({ levels[it.id] }, { it.height ?: 0 }, { -it.index }))
            val id = entries[pick(entries) { levels[it.fileId] == best }].fileId
            return p.sources.firstOrNull { it.id == id } ?: p.sources.first()
        }

        /**
         * Whether this device likely plays a file as it is, from what a listing says of it (Details'
         * default pick and the next episode's, before the title itself is loaded).
         */
        fun fits(s: ServerSession, settings: AppSettings, caps: DeviceCaps): (MediaItem) -> Boolean = { e ->
            val v = e.versions.firstOrNull()
            val src = PlaybackSource(
                id = v?.id.orEmpty(), index = 0, container = v?.container, bitrateKbps = v?.bitrateKbps,
                video = v?.videoCodec?.let { c ->
                    // (Dolby Vision without its profile: judged by the HDR10 layer most files carry)
                    VideoInfo(codec = Codecs.video(c), height = v.height, width = v.height?.let { it * 16 / 9 },
                        hdr = when (v.hdr) { null -> HdrKind.SDR; "HLG" -> HdrKind.HLG; else -> HdrKind.HDR10 })
                },
            )
            v == null || PlaybackDecider.plan(DecisionInput(s.server.kind, src, null, null, caps, settings.playback, settings.audio, settings.subtitles, PlaybackRepository.isLocal(s)))
                .first().let { it.method == PlayMethod.DIRECT_PLAY && !it.bestEffort }
        }
    }
}
