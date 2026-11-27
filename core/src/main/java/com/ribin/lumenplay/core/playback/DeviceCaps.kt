package com.ribin.lumenplay.core.playback

/**
 * What this device can decode / output, as plain data (the app probes MediaCodecList, the
 * display's HDR capabilities and the HDMI audio sink; JVM tests build it by hand).
 */
data class VideoDecoder(
    /** Normalised codec id (see [VideoInfo.codec]). */
    val codec: String,
    val maxWidth: Int,
    val maxHeight: Int,
    /** 10-bit decode (HEVC Main10 / VP9 profile 2 / AV1 main 10 / H.264 High10). */
    val tenBit: Boolean = false,
    /** Max frame rate at the max size, if the decoder reports it. */
    val maxFps: Float? = null,
)

data class DeviceCaps(
    val video: Map<String, VideoDecoder> = emptyMap(),
    /** HDR formats the connected display accepts. */
    val displayHdr: Set<HdrKind> = emptySet(),
    /** A Dolby Vision decoder exists, with these profiles (empty = none). */
    val dolbyVisionProfiles: Set<Int> = emptySet(),
    /** Audio codecs the device can decode to PCM (normalised ids). */
    val audioDecoders: Set<String> = DEFAULT_AUDIO,
    /** Encoded formats the audio sink (HDMI) accepts as passthrough ("ac3", "eac3", "dts", "dtshd", "truehd"). */
    val passthrough: Set<String> = emptySet(),
    /** Max channel count of the audio output (PCM). */
    val maxPcmChannels: Int = 2,
    /** Tallest display mode the TV supports (px), if known. */
    val displayMaxHeight: Int? = null,
) {
    fun decoder(codec: String): VideoDecoder? = video[codec]

    companion object {
        /** Media3 software / platform decoders every Android device has. */
        val DEFAULT_AUDIO = setOf("aac", "mp3", "opus", "vorbis", "flac", "pcm", "mp2")

        /** Containers Media3 1.4 extracts natively. */
        val CONTAINERS = setOf("mkv", "matroska", "webm", "mp4", "m4v", "mov", "ts", "mpegts", "flv", "ogg", "avi", "mpeg", "mpg", "ps")
    }
}

/** Codec id normalisation shared by both servers (Plex `codec`, Jellyfin `Codec`). */
object Codecs {
    fun video(raw: String?): String = when (val c = raw?.lowercase()?.trim().orEmpty()) {
        "avc", "avc1", "h264", "x264" -> "h264"
        "hevc", "h265", "x265", "hvc1", "hev1", "dvhe", "dvh1" -> "hevc"
        "vp9" -> "vp9"
        "vp8" -> "vp8"
        "av1", "av01" -> "av1"
        "mpeg2video", "mpeg2", "mpeg-2" -> "mpeg2video"
        "mpeg4", "mp4v", "xvid", "divx" -> "mpeg4"
        "vc1", "wvc1", "wmv3" -> "vc1"
        else -> c
    }

    fun audio(raw: String?, profile: String? = null): String {
        val c = raw?.lowercase()?.trim().orEmpty()
        val p = profile?.lowercase().orEmpty()
        return when {
            c == "dca" || c == "dts" -> if ("ma" in p || "hd" in p || "x" == p) "dtshd" else "dts"
            c == "dtshd" || c == "dts-hd" -> "dtshd"
            c == "truehd" || c == "mlp" -> "truehd"
            c == "eac3" || c == "e-ac-3" || c == "ec-3" -> "eac3"
            c == "ac3" || c == "a52" || c == "ac-3" -> "ac3"
            c == "aac" || c == "mp4a" -> "aac"
            c == "mp3" || c == "mp3float" -> "mp3"
            c == "mp2" -> "mp2"
            c.startsWith("pcm") || c == "lpcm" -> "pcm"
            c == "flac" -> "flac"
            c == "opus" -> "opus"
            c == "vorbis" -> "vorbis"
            c == "alac" -> "alac"
            else -> c
        }
    }

    fun container(raw: String?): String? = raw?.lowercase()?.trim()?.substringBefore(',')?.let {
        when (it) {
            "matroska" -> "mkv"
            "mpegts", "m2ts" -> it
            else -> it
        }
    }
}
