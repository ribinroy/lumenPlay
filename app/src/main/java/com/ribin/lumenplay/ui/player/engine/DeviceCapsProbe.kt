package com.ribin.lumenplay.ui.player.engine

import android.content.Context
import android.hardware.display.DisplayManager
import android.media.MediaCodecInfo
import android.media.MediaCodecInfo.CodecProfileLevel
import android.media.MediaCodecList
import android.os.Build
import android.view.Display
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioCapabilities
import com.ribin.lumenplay.core.playback.DeviceCaps
import com.ribin.lumenplay.core.playback.HdrKind
import com.ribin.lumenplay.core.playback.VideoDecoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Probes what this device can decode and output: hardware video decoders (codec, max size,
 * 10-bit), Dolby Vision profiles, the display's HDR types and modes, PCM audio decoders and
 * the HDMI sink's passthrough formats. Computed once per process (MediaCodecList is slow),
 * refreshed only when the audio route (HDMI) or display changes the answer — callers ask
 * again per playback, which re-reads the cheap parts (display HDR, audio sink).
 */
object DeviceCapsProbe {
    private val lock = Mutex()
    @Volatile private var codecs: CodecScan? = null

    private data class CodecScan(
        val video: Map<String, VideoDecoder>,
        val dvProfiles: Set<Int>,
        val audio: Set<String>,
    )

    @OptIn(UnstableApi::class)
    suspend fun get(context: Context): DeviceCaps = withContext(Dispatchers.Default) {
        val scan = codecs ?: lock.withLock { codecs ?: scanCodecs().also { codecs = it } }
        val app = context.applicationContext
        val display = (app.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager).getDisplay(Display.DEFAULT_DISPLAY)
        val hdr = display?.let(::displayHdr).orEmpty()
        val maxH = display?.let { d -> d.supportedModes.maxOfOrNull { maxOf(it.physicalHeight, minOf(it.physicalWidth, it.physicalHeight)) } }
        val sink = runCatching { AudioCapabilities.getCapabilities(app) }.getOrNull()
        val passthrough = buildSet {
            if (sink == null) return@buildSet
            if (sink.supportsEncoding(C.ENCODING_AC3)) add("ac3")
            if (sink.supportsEncoding(C.ENCODING_E_AC3) || sink.supportsEncoding(C.ENCODING_E_AC3_JOC)) add("eac3")
            if (sink.supportsEncoding(C.ENCODING_DTS)) add("dts")
            if (sink.supportsEncoding(C.ENCODING_DTS_HD)) add("dtshd")
            if (sink.supportsEncoding(C.ENCODING_DOLBY_TRUEHD)) add("truehd")
        }
        DeviceCaps(
            video = scan.video,
            displayHdr = hdr,
            dolbyVisionProfiles = scan.dvProfiles,
            audioDecoders = DeviceCaps.DEFAULT_AUDIO + scan.audio,
            passthrough = passthrough,
            maxPcmChannels = sink?.maxChannelCount?.coerceIn(2, 8) ?: 2,
            displayMaxHeight = maxH,
        )
    }

    private fun displayHdr(d: Display): Set<HdrKind> {
        @Suppress("DEPRECATION")
        val types = d.hdrCapabilities?.supportedHdrTypes ?: return emptySet()
        return types.toList().mapNotNull {
            when (it) {
                Display.HdrCapabilities.HDR_TYPE_HDR10 -> HdrKind.HDR10
                Display.HdrCapabilities.HDR_TYPE_HLG -> HdrKind.HLG
                Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION -> HdrKind.DOLBY_VISION
                4 /* HDR_TYPE_HDR10_PLUS (API 29) */ -> HdrKind.HDR10_PLUS
                else -> null
            }
        }.toSet()
    }

    private fun scanCodecs(): CodecScan {
        val video = HashMap<String, VideoDecoder>()
        val dv = HashSet<Int>()
        val audio = HashSet<String>()
        val infos = runCatching { MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos }.getOrDefault(emptyArray())
        for (info in infos) {
            if (info.isEncoder) continue
            val software = isSoftware(info)
            for (mime in info.supportedTypes) {
                val m = mime.lowercase()
                val caps = runCatching { info.getCapabilitiesForType(mime) }.getOrNull() ?: continue
                if (m.startsWith("audio/")) {
                    audioCodec(m)?.let(audio::add)
                    continue
                }
                if (m == "video/dolby-vision") {
                    if (!software) caps.profileLevels.forEach { pl -> dvProfile(pl.profile)?.let(dv::add) }
                    continue
                }
                val codec = videoCodec(m) ?: continue
                // software decoders can't do real-time 4K / 10-bit on a stick: only count them
                // when no hardware decoder exists for the codec (then capped at 1080p)
                val vc = caps.videoCapabilities ?: continue
                var w = vc.supportedWidths.upper
                var h = vc.supportedHeights.upper
                if (software) { w = minOf(w, 1920); h = minOf(h, 1088) }
                val tenBit = !software && caps.profileLevels.any { tenBitProfile(codec, it.profile) }
                val fps = runCatching { vc.getSupportedFrameRatesFor(minOf(w, 3840), minOf(h, 2160)).upper.toFloat() }.getOrNull()
                val cand = VideoDecoder(codec, w, h, tenBit, fps)
                val prev = video[codec]
                if (prev == null || better(cand, prev)) video[codec] = cand
            }
        }
        return CodecScan(video, dv, audio)
    }

    private fun better(a: VideoDecoder, b: VideoDecoder): Boolean =
        (a.maxWidth.toLong() * a.maxHeight) > (b.maxWidth.toLong() * b.maxHeight) || (a.tenBit && !b.tenBit)

    private fun isSoftware(info: MediaCodecInfo): Boolean {
        if (Build.VERSION.SDK_INT >= 29) return info.isSoftwareOnly
        val n = info.name.lowercase()
        return n.startsWith("omx.google.") || n.startsWith("c2.android.") || n.startsWith("omx.ffmpeg.")
    }

    private fun videoCodec(mime: String): String? = when (mime) {
        "video/avc" -> "h264"
        "video/hevc" -> "hevc"
        "video/x-vnd.on2.vp9" -> "vp9"
        "video/x-vnd.on2.vp8" -> "vp8"
        "video/av01" -> "av1"
        "video/mpeg2" -> "mpeg2video"
        "video/mp4v-es" -> "mpeg4"
        "video/wvc1", "video/x-ms-wmv" -> "vc1"
        else -> null
    }

    private fun audioCodec(mime: String): String? = when (mime) {
        "audio/mp4a-latm" -> "aac"
        "audio/ac3" -> "ac3"
        "audio/eac3", "audio/eac3-joc" -> "eac3"
        "audio/vnd.dts" -> "dts"
        "audio/vnd.dts.hd" -> "dtshd"
        "audio/true-hd" -> "truehd"
        "audio/mpeg" -> "mp3"
        "audio/opus" -> "opus"
        "audio/vorbis" -> "vorbis"
        "audio/flac" -> "flac"
        "audio/raw" -> "pcm"
        "audio/alac" -> "alac"
        else -> null
    }

    private fun tenBitProfile(codec: String, profile: Int): Boolean = when (codec) {
        "hevc" -> profile == CodecProfileLevel.HEVCProfileMain10 || profile == CodecProfileLevel.HEVCProfileMain10HDR10 ||
            profile == CodecProfileLevel.HEVCProfileMain10HDR10Plus
        "vp9" -> profile == CodecProfileLevel.VP9Profile2 || profile == CodecProfileLevel.VP9Profile2HDR ||
            profile == CodecProfileLevel.VP9Profile2HDR10Plus
        "av1" -> profile == CodecProfileLevel.AV1ProfileMain10 || profile == CodecProfileLevel.AV1ProfileMain10HDR10 ||
            profile == CodecProfileLevel.AV1ProfileMain10HDR10Plus
        "h264" -> profile == CodecProfileLevel.AVCProfileHigh10
        else -> false
    }

    private fun dvProfile(p: Int): Int? = when (p) {
        CodecProfileLevel.DolbyVisionProfileDvheDtr -> 4
        CodecProfileLevel.DolbyVisionProfileDvheStn -> 5
        CodecProfileLevel.DolbyVisionProfileDvheDth -> 6
        CodecProfileLevel.DolbyVisionProfileDvheDtb -> 7
        CodecProfileLevel.DolbyVisionProfileDvheSt -> 8
        CodecProfileLevel.DolbyVisionProfileDvavSe -> 9
        else -> null
    }
}
