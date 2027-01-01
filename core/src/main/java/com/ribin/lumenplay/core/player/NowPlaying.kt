package com.ribin.lumenplay.core.player

import com.ribin.lumenplay.core.model.ServerSession
import com.ribin.lumenplay.core.playback.AudioTrack
import com.ribin.lumenplay.core.playback.DecisionInput
import com.ribin.lumenplay.core.playback.DeviceCaps
import com.ribin.lumenplay.core.playback.PlaybackItem
import com.ribin.lumenplay.core.playback.PlaybackRepository
import com.ribin.lumenplay.core.playback.PlaybackSource
import com.ribin.lumenplay.core.playback.SubtitleTrack
import com.ribin.lumenplay.core.prefs.AppSettings
import com.ribin.lumenplay.core.prefs.VideoQuality
import okhttp3.OkHttpClient

/**
 * What the player is playing — the server, the title, its chosen version and tracks — shared
 * by [PlayerViewModel] and [StreamOpener] (main thread only).
 */
class NowPlaying {
    var settings: AppSettings = AppSettings.DEFAULT
    var session: ServerSession? = null
    var repo: PlaybackRepository? = null
    var caps = DeviceCaps()
    var client: OkHttpClient? = null
    var item: PlaybackItem? = null
    var source: PlaybackSource? = null
    var audio: AudioTrack? = null
    var subtitle: SubtitleTrack? = null
    /** Picked in the player (OSD → Quality): this title and the show's next episodes; null = as Settings say. */
    var quality: VideoQuality? = null
    /** Trailers have no quality control. */
    var offersQuality = true

    /** The server is on the local network (no remote-quality limits). */
    fun isLocal(): Boolean = session?.let { PlaybackRepository.isLocal(it) } ?: true

    /** The playback decision's input for the current version + tracks (a title must be loaded). */
    fun decisionInput() = DecisionInput(
        session!!.server.kind, source!!, audio, subtitle, caps, settings.playback, settings.audio, settings.subtitles, isLocal(), quality,
    )
}
