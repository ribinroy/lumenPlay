package com.ribin.lumenplay.ui.player

import androidx.media3.common.PlaybackException
import androidx.media3.datasource.HttpDataSource
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.playback.AudioTrack
import com.ribin.lumenplay.core.playback.NetworkRetry
import com.ribin.lumenplay.core.playback.PlaybackAttempt
import com.ribin.lumenplay.core.playback.PlaybackDecider
import com.ribin.lumenplay.core.playback.PlaybackSource
import com.ribin.lumenplay.core.playback.ServerRefusedException
import java.util.Locale

/** The player's on-screen wording: OSD title lines, the stats line and error messages. Pure. */
object PlayerText {
    /** OSD title: the show for an episode, else the title. */
    fun title(m: MediaItem): String = if (m.type == MediaType.EPISODE) m.seriesTitle ?: m.title else m.title

    /** OSD second line: "S1 · E2 · Pilot" for an episode, "2019 · PG-13" otherwise. */
    fun subtitle(m: MediaItem): String? = when (m.type) {
        MediaType.EPISODE -> listOfNotNull(
            m.seasonNumber?.let { s -> "S$s" }, m.episodeNumber?.let { e -> "E$e" }, m.title.takeIf { t -> t.isNotBlank() },
        ).joinToString(" · ").ifBlank { null }
        else -> listOfNotNull(m.year?.toString(), m.contentRating).joinToString(" · ").ifBlank { null }
    }

    /** Settings → Playback stats: method, container, video, audio, bitrate, reasons. */
    fun stats(src: PlaybackSource, a: PlaybackAttempt, audio: AudioTrack?): String {
        val v = src.video
        val video = v?.let { "${it.width}×${it.height} ${PlaybackDecider.label(it.codec)}${it.bitDepth?.let { b -> " ${b}-bit" } ?: ""}" }
        val au = audio?.let { "${PlaybackDecider.label(it.codec)} ${it.channels ?: "?"}ch${if (a.audioPassthrough) " passthrough" else ""}" }
        val br = src.bitrateKbps?.let { "%.1f Mbps".format(Locale.US, it / 1000f) }
        return listOfNotNull(a.method.label, src.container?.uppercase(), video, au, br, a.reasons.joinToString(", ").ifBlank { null }).joinToString(" · ")
    }

    /** A player error the loader could not ride out that a re-resolve may fix (connection lost, 5xx…). */
    fun isNetwork(error: PlaybackException): Boolean {
        val status = (error.cause as? HttpDataSource.InvalidResponseCodeException)?.responseCode
        return error.errorCode in PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED..PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ||
            error.errorCode == PlaybackException.ERROR_CODE_IO_UNSPECIFIED ||
            (error.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS && NetworkRetry.isTransient(status, null))
    }

    /** One plain sentence for a failed attempt / player error. */
    fun friendly(t: Throwable): String = when {
        t is ServerRefusedException -> "The server can't convert this video: ${t.message}"
        t is PlaybackException -> when (t.errorCode) {
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
            PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED -> "This device can't decode this video."
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
            PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED -> "The file's format isn't supported."
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> when ((t.cause as? HttpDataSource.InvalidResponseCodeException)?.responseCode) {
                401, 403 -> "The server refused access. Sign in again in Settings."
                404 -> "The file is missing on the server."
                else -> "The server returned an error."
            }
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> "Lost the connection to the server."
            PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
            PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED -> "The audio format isn't supported by this device."
            else -> "Playback failed (${t.errorCodeName.removePrefix("ERROR_CODE_").lowercase().replace('_', ' ')})."
        }
        else -> t.message ?: "Playback failed."
    }
}
