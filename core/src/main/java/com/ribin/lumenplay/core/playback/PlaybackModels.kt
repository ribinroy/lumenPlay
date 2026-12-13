package com.ribin.lumenplay.core.playback

import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.Server

/**
 * Backend-neutral playback model (pure Kotlin). Built from Plex `Media/Part/Stream` and
 * Jellyfin `MediaSources/MediaStreams`; consumed by the decision logic and the player UI.
 * Nothing here ever carries a token — paths are server-relative.
 */

/** How the bytes reach the player. */
enum class PlayMethod(val label: String) {
    /** The original file, as-is (HTTP range requests). */
    DIRECT_PLAY("Direct Play"),
    /** Server remuxes (copies video, maybe converts audio) into HLS. */
    DIRECT_STREAM("Direct Stream"),
    /** Server re-encodes the video (resolution / bitrate / HDR tone-map / burned subtitles). */
    TRANSCODE("Transcode"),
}

enum class HdrKind(val label: String?) {
    SDR(null), HDR10("HDR10"), HDR10_PLUS("HDR10+"), HLG("HLG"), DOLBY_VISION("Dolby Vision")
}

data class VideoInfo(
    /** Normalised codec id: "h264", "hevc", "vp9", "av1", "mpeg2video", "mpeg4", "vc1", "vp8". */
    val codec: String,
    val profile: String? = null,
    val bitDepth: Int? = null,
    val width: Int? = null,
    val height: Int? = null,
    val frameRate: Float? = null,
    val bitrateKbps: Int? = null,
    val hdr: HdrKind = HdrKind.SDR,
    /** Dolby Vision profile (5, 7, 8…) when [hdr] is DV. */
    val doviProfile: Int? = null,
    /** DV base-layer compatibility id: 1 = HDR10, 4 = HLG, 2 = SDR, 0/null = none (profile 5). */
    val doviBlCompatId: Int? = null,
    /** True when the stream ALSO carries HDR10 static metadata (DV 8.1, HDR10+ files). */
    val hdr10Fallback: Boolean = false,
)

data class AudioTrack(
    /** Server stream id (Plex Stream.id / Jellyfin stream Index as string). */
    val id: String,
    /** 0-based position among the container's audio streams (maps to the player's audio groups). */
    val ordinal: Int,
    /** Normalised codec: "aac", "ac3", "eac3", "dts", "dtshd", "truehd", "flac", "opus", "mp3", "vorbis", "pcm"… */
    val codec: String,
    val channels: Int? = null,
    /** ISO 639-2/B when known ("eng"), else whatever the server said, else null. */
    val language: String? = null,
    /** Server's language name ("English", "Deutsch") for display when [language] is unknown to us. */
    val languageName: String? = null,
    val title: String? = null,
    /** Server's display title ("English (EAC3 5.1)"). */
    val displayTitle: String? = null,
    val isDefault: Boolean = false,
    /** Plex: the stream the signed-in account selected (server-remembered choice). */
    val isSelected: Boolean = false,
    val atmos: Boolean = false,
    /** Jellyfin: the server-side stream index (used in stream URLs). */
    val serverIndex: Int? = null,
)

enum class SubtitleFormat(val isImage: Boolean, val isStyled: Boolean = false) {
    SRT(false), ASS(false, true), SSA(false, true), VTT(false), TTML(false), MOV_TEXT(false),
    PGS(true), VOBSUB(true), DVB(true), CC(false), OTHER(false);

    companion object {
        fun of(codec: String?): SubtitleFormat = when (codec?.lowercase()?.trim()) {
            "srt", "subrip", "sub" -> SRT
            "ass" -> ASS
            "ssa" -> SSA
            "vtt", "webvtt" -> VTT
            "ttml", "dfxp" -> TTML
            "mov_text", "tx3g" -> MOV_TEXT
            "pgs", "pgssub", "hdmv_pgs_subtitle", "sup" -> PGS
            "vobsub", "dvd_subtitle", "dvdsub", "idx" -> VOBSUB
            "dvb_subtitle", "dvbsub", "dvb_teletext" -> DVB
            "eia_608", "eia_708", "cc_dec" -> CC
            else -> OTHER
        }
    }
}

data class SubtitleTrack(
    val id: String,
    /** 0-based position among the container's EMBEDDED subtitle streams (-1 for external). */
    val ordinal: Int,
    val codec: String,
    val format: SubtitleFormat = SubtitleFormat.of(codec),
    val language: String? = null,
    val languageName: String? = null,
    val title: String? = null,
    val displayTitle: String? = null,
    val isDefault: Boolean = false,
    val isForced: Boolean = false,
    val isHearingImpaired: Boolean = false,
    val isSelected: Boolean = false,
    /** A sidecar file on the server (not inside the container). */
    val external: Boolean = false,
    /** Server-relative path to fetch an external subtitle (Plex `/library/streams/{id}`). */
    val externalPath: String? = null,
    /** Jellyfin: the server-side stream index. */
    val serverIndex: Int? = null,
    /**
     * A file on THIS device (a download earlier versions kept, [SavedSubtitles] in :app): a `file://` URI.
     * Always a sidecar the player renders itself, whatever the play method — never burned in.
     */
    val localUri: String? = null,
) {
    val isLocal: Boolean get() = localUri != null
}

data class Chapter(val title: String?, val startMs: Long, val endMs: Long, val thumbPath: String? = null)

enum class MarkerKind(val skipLabel: String) {
    INTRO("Skip intro"), CREDITS("Skip credits"), RECAP("Skip recap"), PREVIEW("Skip preview"), COMMERCIAL("Skip ad")
}

/** A skippable segment. [final] = Plex's last credits marker (runs to the end). */
data class Marker(val kind: MarkerKind, val startMs: Long, val endMs: Long, val final: Boolean = false)

/** Trick-play preview source. */
sealed interface TrickplayInfo {
    /** A Roku BIF index: Plex `/library/parts/{partId}/indexes/sd`, Emby `/Videos/{id}/index.bif`. */
    data class Bif(val path: String) : TrickplayInfo

    /** Jellyfin tile sheets: `/Videos/{id}/Trickplay/{width}/{n}.jpg`. */
    data class JellyfinTiles(
        val itemId: String,
        val mediaSourceId: String?,
        val width: Int,
        val height: Int,
        val tileWidth: Int,
        val tileHeight: Int,
        val count: Int,
        val intervalMs: Long,
    ) : TrickplayInfo {
        val perSheet: Int get() = (tileWidth * tileHeight).coerceAtLeast(1)
    }
}

/** One playable file (Plex Media+Part / Jellyfin MediaSource). */
data class PlaybackSource(
    /** Plex Media.id / Jellyfin MediaSource.Id. */
    val id: String,
    /** Position among the item's versions (Plex `mediaIndex`). */
    val index: Int,
    val container: String? = null,
    val durationMs: Long? = null,
    val bitrateKbps: Int? = null,
    val sizeBytes: Long? = null,
    val video: VideoInfo? = null,
    val audio: List<AudioTrack> = emptyList(),
    val subtitles: List<SubtitleTrack> = emptyList(),
    /** Plex Part.id / Jellyfin MediaSource.Id. */
    val partId: String? = null,
    /** Plex Part.key (`/library/parts/…/file.mkv`). */
    val partKey: String? = null,
    /** Jellyfin MediaSource.ETag (cache tag for static streams). */
    val etag: String? = null,
    /** Jellyfin flags (Plex: true). */
    val supportsDirectPlay: Boolean = true,
    val supportsDirectStream: Boolean = true,
    val trickplay: TrickplayInfo? = null,
    /** Display name ("4K HDR", file version name). */
    val name: String? = null,
) {
    val height: Int? get() = video?.height
}

/** Everything the player needs about a title, from one GET. */
data class PlaybackItem(
    val item: MediaItem,
    val sources: List<PlaybackSource>,
    val chapters: List<Chapter> = emptyList(),
    val markers: List<Marker> = emptyList(),
) {
    val server: Server get() = item.server
}
