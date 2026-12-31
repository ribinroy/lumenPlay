package com.ribin.lumenplay.core.livetv

import com.ribin.lumenplay.core.model.Artwork
import com.ribin.lumenplay.core.model.JellyfinSession
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.playback.AudioTrack
import com.ribin.lumenplay.core.playback.SubtitleTrack

/** One programme in the guide; times are instants (epoch ms), so time zones and DST only matter for labels. */
data class LiveProgram(
    val id: String,
    val channelId: String,
    val title: String,
    val startMs: Long,
    val endMs: Long,
    val episodeTitle: String? = null,
    val overview: String? = null,
)

/** A Live TV channel of a Jellyfin / Emby server. */
data class LiveChannel(
    val server: Server,
    val id: String,
    val name: String,
    /** As the server sends it: "5", "12.1" … */
    val number: String? = null,
    val logo: Artwork? = null,
    val favorite: Boolean = false,
    /** Only where the listing asked for it (Home's "On now" row). */
    val now: LiveProgram? = null,
) {
    /** The same shape as [MediaItem.key]. */
    val key: String get() = "${server.kind}:${server.id}:$id"

    /** Home's card: the programme over the channel's name, its progress as the card's bar. */
    fun toItem(nowMs: Long): MediaItem = MediaItem(
        server = server, id = id, type = MediaType.CHANNEL,
        title = now?.title ?: name,
        seriesTitle = listOfNotNull(number, name).joinToString("  "),
        overview = now?.overview,
        still = logo,
        durationMs = now?.let { it.endMs - it.startMs },
        resumePositionMs = now?.let { (nowMs - it.startMs).coerceIn(0L, it.endMs - it.startMs) } ?: 0L,
    )
}

/** An opened live stream: it holds a tuner until it is released (LiveTvClient.release). */
data class LiveStream(
    val session: JellyfinSession,
    val channel: LiveChannel,
    /** The server's HLS playlist, without a token (it travels in headers). */
    val url: String,
    val mediaSourceId: String,
    val playSessionId: String,
    val liveStreamId: String?,
    val audio: List<AudioTrack> = emptyList(),
    val subtitles: List<SubtitleTrack> = emptyList(),
    /** The picks in [url]; null = the server's own choice / none. */
    val audioIndex: Int? = null,
    val subtitleIndex: Int? = null,
)

/** The server answered, but has no stream for us; [message] is for the screen. */
class LiveTvException(message: String) : IllegalStateException(message)
