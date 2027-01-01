package com.ribin.lumenplay.core.player

import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.playback.AudioTrack
import com.ribin.lumenplay.core.playback.Chapter
import com.ribin.lumenplay.core.playback.Marker
import com.ribin.lumenplay.core.playback.PlayerQuality
import com.ribin.lumenplay.core.playback.SleepOption
import com.ribin.lumenplay.core.playback.SubtitleTrack
import com.ribin.lumenplay.core.playback.TechLine
import com.ribin.lumenplay.core.subtitles.OnlineSubtitle
import com.ribin.lumenplay.core.subtitles.SearchLanguages

/** [STILL_WATCHING]: paused between two episodes, asking ([PlayerUi.stillNext] plays on Continue). */
enum class PlayerPhase { LOADING, ASK_RESUME, PLAYING, STILL_WATCHING, ERROR, ENDED }

data class UpNextUi(val item: MediaItem, val totalMs: Long, val remainingMs: Long, val counting: Boolean)

/** Subtitles → "Search online…" sheet: the playing version's server (Plex, Jellyfin, Emby). */
data class SubtitleSearchUi(
    /** "English · German" — the languages searched. */
    val languages: String,
    /** Where the results come from ("Plex", "Jellyfin", "Emby"); "" while searching. */
    val source: String = "",
    val loading: Boolean = true,
    val results: List<OnlineSubtitle> = emptyList(),
    /** Search failed / found nothing (results stay empty): what the server said, with a hint. */
    val error: String? = null,
    /** A download that failed (the results stay up). */
    val downloadError: String? = null,
    /** Result being downloaded ([OnlineSubtitle.key]; its row shows progress, other picks wait). */
    val downloading: String? = null,
    /** The sheet's language control: what is searched and the list to pick another from. */
    val choice: SearchLanguages = SearchLanguages(emptyList()),
)

data class PlayerUi(
    val phase: PlayerPhase = PlayerPhase.LOADING,
    val item: MediaItem? = null,
    val title: String = "",
    val subtitle: String? = null,
    val tech: TechLine? = null,
    val audioTracks: List<AudioTrack> = emptyList(),
    val subtitleTracks: List<SubtitleTrack> = emptyList(),
    val audio: AudioTrack? = null,
    val subtitleTrack: SubtitleTrack? = null,
    /** The subtitle shown is shifted by this much (ms, + = later). */
    val subtitleOffsetMs: Int = 0,
    /** The open stream carries the subtitle in the picture (burned in by the server). */
    val subtitleBurned: Boolean = false,
    val chapters: List<Chapter> = emptyList(),
    val durationMs: Long = 0L,
    val resumeAskMs: Long? = null,
    /** Skip button (intro / credits…) the OSD may show, and whether it is in its own show window. */
    val skip: Marker? = null,
    val skipInWindow: Boolean = false,
    val upNext: UpNextUi? = null,
    /** "Still watching?": the episode Continue starts. */
    val stillNext: MediaItem? = null,
    val error: String? = null,
    /** Transient one-line message (auto-skip, fallback switch). [noticeId] changes per message. */
    val notice: String? = null,
    val noticeId: Int = 0,
    val firstFrame: Boolean = false,
    /** Settings → Playback stats: one technical line (method, why, streams, bitrate). */
    val stats: String? = null,
    /** A stream (re)load is in progress (spinner). */
    val buffering: Boolean = true,
    /** The network / server dropped out: retrying (buffered video keeps playing). */
    val reconnecting: Boolean = false,
    /** Sleep timer (OSD → Sleep) and the time it has left (null = off / unknown). */
    val sleep: SleepOption = SleepOption.OFF,
    val sleepLeftMs: Long? = null,
    /** The sleep timer ran out: playback paused, the screen goes back to Home. */
    val sleepExpired: Boolean = false,
    /** Playback speed now (OSD → Speed); [speedOffered] false = no such control (trailers). */
    val speed: Float = 1f,
    val speedOffered: Boolean = true,
    /** Why the speed can't change with the audio playing (null = it can). */
    val speedBlocked: String? = null,
    /** OSD → Quality: the picks and what plays now (null = no control: trailers, conversion off). */
    val quality: PlayerQuality.Ui? = null,
    /** Open "Search online" subtitle sheet (null = closed). */
    val subSearch: SubtitleSearchUi? = null,
    /** Who "Search online…" asks: the playing version's server ("Plex", "Jellyfin", "Emby"). */
    val subSearchVia: String = "",
)
