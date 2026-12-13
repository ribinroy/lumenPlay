package com.ribin.lumenplay.core.cast

import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.playback.AudioTrack
import com.ribin.lumenplay.core.playback.Codecs
import com.ribin.lumenplay.core.playback.HdrKind
import com.ribin.lumenplay.core.playback.PlaybackSource
import com.ribin.lumenplay.core.playback.SubtitleTrack

/**
 * What the Google Cast **Default Media Receiver** plays reliably on every Chromecast generation
 * (Google's "Supported media for Google Cast", the conservative subset): MP4 / WebM files with
 * H.264 up to 1080p SDR 8-bit and AAC / MP3 / Opus / Vorbis / FLAC audio, HLS (MPEG-TS
 * segments) with H.264 + AAC, and WebVTT side subtitles. MKV, HEVC (only some models), HDR,
 * DTS / TrueHD and picture subtitles (PGS / VobSub) are not cast-safe: the server converts them.
 */
object CastFormats {
    val CONTAINERS = setOf("mp4", "m4v", "mov", "webm")
    val VIDEO = setOf("h264")
    val AUDIO = setOf("aac", "mp3", "opus", "vorbis", "flac")
    /** Audio an HLS conversion may copy as-is into its MPEG-TS segments. */
    val HLS_AUDIO = setOf("aac", "mp3")
    const val MAX_WIDTH = 1920
    const val MAX_HEIGHT = 1080
    /** What the server is asked to encode to (H.264 + stereo AAC, 1080p). */
    const val LAN_BITRATE_KBPS = 20_000
    const val REMOTE_BITRATE_KBPS = 8_000
    const val AUDIO_CHANNELS = 2
}

/** How the receiver gets the title. */
enum class CastMethod(val wire: String) {
    /** The file itself (cast-safe container + codecs). */
    DIRECT("direct"),
    /** The server's HLS, video copied (only the container / audio needed changing). */
    REMUX("remux"),
    /** The server's HLS, video re-encoded to H.264 (codec, size, HDR, burned-in subtitles). */
    TRANSCODE("transcode"),
}

/** What happens to the chosen subtitle. */
enum class CastSubtitle(val wire: String) {
    NONE("none"),
    /** A WebVTT file next to the stream (Jellyfin / Emby convert text subtitles to WebVTT). */
    SIDECAR("sidecar"),
    /** Drawn into the picture by the server (forces [CastMethod.TRANSCODE]). */
    BURN("burn"),
}

/** The chosen subtitle as cast sees it. */
enum class CastSubtitleKind { NONE, TEXT, IMAGE }

/** Everything the cast decision depends on (normalised codec ids, see [Codecs]). */
data class CastInput(
    val server: ServerKind,
    val container: String?,
    val videoCodec: String?,
    val width: Int?,
    val height: Int?,
    val tenBit: Boolean = false,
    val hdr: Boolean = false,
    val audioCodec: String?,
    val subtitle: CastSubtitleKind = CastSubtitleKind.NONE,
)

data class CastDecision(
    val method: CastMethod,
    val subtitle: CastSubtitle,
    /** An HLS conversion copies the selected audio (else it encodes stereo AAC). */
    val copyAudio: Boolean,
) {
    val hls: Boolean get() = method != CastMethod.DIRECT
}

/**
 * Direct play vs the server's HLS for a Cast receiver — pure, shared with the web app
 * (`spec/cases/cast-stream.json`). The phone's own decoders don't matter: the receiver plays it.
 *  - **Subtitles:** a text subtitle on Jellyfin / Emby goes along as WebVTT (the server converts
 *    it); Plex has no reliable WebVTT route for subtitles inside a file, so on Plex any subtitle —
 *    and picture subtitles everywhere — is burned in by the server.
 *  - **Direct** when container, video and audio are cast-safe and nothing is burned in.
 *  - **Remux** (HLS, video copied) when only the container / audio is the problem.
 *  - **Transcode** (HLS, H.264 1080p SDR) otherwise.
 */
object CastPlan {
    fun decide(i: CastInput): CastDecision {
        val subtitle = when (i.subtitle) {
            CastSubtitleKind.NONE -> CastSubtitle.NONE
            CastSubtitleKind.IMAGE -> CastSubtitle.BURN
            CastSubtitleKind.TEXT -> if (i.server == ServerKind.PLEX) CastSubtitle.BURN else CastSubtitle.SIDECAR
        }
        val burn = subtitle == CastSubtitle.BURN
        val video = Codecs.video(i.videoCodec)
        val videoOk = video in CastFormats.VIDEO && !i.tenBit && !i.hdr &&
            (i.height ?: 0) <= CastFormats.MAX_HEIGHT && (i.width ?: 0) <= CastFormats.MAX_WIDTH
        val audio = i.audioCodec?.let { Codecs.audio(it) }
        val audioOk = audio == null || audio in CastFormats.AUDIO
        val containerOk = Codecs.container(i.container) in CastFormats.CONTAINERS
        val copyAudio = audio == null || audio in CastFormats.HLS_AUDIO
        val method = when {
            burn -> CastMethod.TRANSCODE
            videoOk && audioOk && containerOk -> CastMethod.DIRECT
            videoOk -> CastMethod.REMUX
            else -> CastMethod.TRANSCODE
        }
        return CastDecision(method, subtitle, copyAudio)
    }

    /** The input for a server's version [source] with the chosen [audio] / [subtitle]. */
    fun input(server: ServerKind, source: PlaybackSource, audio: AudioTrack?, subtitle: SubtitleTrack?): CastInput {
        val v = source.video
        return CastInput(
            server = server,
            container = source.container,
            videoCodec = v?.codec,
            width = v?.width,
            height = v?.height,
            tenBit = (v?.bitDepth ?: 8) > 8,
            hdr = v != null && v.hdr != HdrKind.SDR,
            audioCodec = audio?.codec,
            subtitle = when {
                // a file on the phone (an earlier download): the receiver can't reach it
                subtitle == null || subtitle.isLocal -> CastSubtitleKind.NONE
                subtitle.format.isImage -> CastSubtitleKind.IMAGE
                else -> CastSubtitleKind.TEXT
            },
        )
    }
}
