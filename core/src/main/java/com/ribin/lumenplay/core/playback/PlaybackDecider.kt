package com.ribin.lumenplay.core.playback

import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.prefs.AudioSettings
import com.ribin.lumenplay.core.prefs.BurnInPolicy
import com.ribin.lumenplay.core.prefs.HdrMode
import com.ribin.lumenplay.core.prefs.PassthroughMode
import com.ribin.lumenplay.core.prefs.PlaybackSettings
import com.ribin.lumenplay.core.prefs.SubtitleSettings
import com.ribin.lumenplay.core.prefs.VideoQuality
import java.util.Locale

/** Everything the decision depends on. */
data class DecisionInput(
    val server: ServerKind,
    val source: PlaybackSource,
    val audio: AudioTrack?,
    val subtitle: SubtitleTrack?,
    val caps: DeviceCaps,
    val playback: PlaybackSettings = PlaybackSettings(),
    val audioPrefs: AudioSettings = AudioSettings(),
    val subtitlePrefs: SubtitleSettings = SubtitleSettings(),
    /** The server is on the LAN (quality: "Home network" vs "Remote"). */
    val isLocal: Boolean = true,
    /** Picked in the player (OSD → Quality): a further limit under Settings'. */
    val pick: VideoQuality? = null,
)

/** What to ask the server for when it has to convert (stream / transcode). */
data class TranscodeTarget(
    /** Output video codecs in preference order ("h264", "hevc"). */
    val videoCodecs: List<String>,
    /** Output audio codecs the device takes ("aac", "ac3", "eac3"…). */
    val audioCodecs: List<String>,
    val maxBitrateKbps: Int,
    val maxWidth: Int,
    val maxHeight: Int,
    val maxAudioChannels: Int,
    /** Tone-map HDR → SDR on the server. */
    val toneMap: Boolean,
)

/** One way to play the title: tried in order until one renders. */
data class PlaybackAttempt(
    val method: PlayMethod,
    /** Video is copied (direct play / direct stream). */
    val copyVideo: Boolean,
    /** Audio is copied (false = the server converts the selected audio track). */
    val copyAudio: Boolean,
    /** The server must draw this subtitle into the picture (forces [PlayMethod.TRANSCODE]). */
    val burnSubtitle: SubtitleTrack?,
    /** The device should bitstream the selected audio (HDMI passthrough). */
    val audioPassthrough: Boolean,
    val target: TranscodeTarget,
    /** Why this method was needed (for the stats line / logs). Empty for a clean direct play. */
    val reasons: List<String>,
    /** Last-resort attempt that may not render perfectly (e.g. HDR on an SDR display). */
    val bestEffort: Boolean = false,
)

/**
 * Direct play vs direct stream vs transcode, from device decoder support + preferences.
 * Pure and deterministic (JVM-tested). Mirrors what the official Plex / Jellyfin clients do:
 *  - **Direct play** when the container, video (codec, size, bit depth, HDR) and the selected
 *    audio all work on this device, no subtitle must be burned in, and the quality caps allow
 *    the file's bitrate / resolution.
 *  - **Direct stream** (server remux, video copied) when only the container or the audio is
 *    the problem.
 *  - **Transcode** for video problems, caps, HDR → SDR, or burned-in subtitles.
 * [plan] returns the primary attempt followed by the fallbacks to try if it fails.
 */
object PlaybackDecider {

    fun plan(input: DecisionInput): List<PlaybackAttempt> {
        val p = input.playback
        val video = videoProblems(input)
        val caps = capProblems(input)
        val containerOk = containerOk(input)
        val audioOk = audioPlayable(input)
        val passthrough = audioOk && passthroughFor(input.audio, input)
        val burnDirect = needsBurn(input, PlayMethod.DIRECT_PLAY)
        val burnStream = needsBurn(input, PlayMethod.DIRECT_STREAM)
        val target = target(input, toneMap = video.hdrProblem)
        val audioReason = if (!audioOk) listOf("${label(input.audio?.codec)} audio not supported") else emptyList()

        val directPlay = if (p.allowDirectPlay && input.source.supportsDirectPlay &&
            video.reasons.isEmpty() && caps.isEmpty() && containerOk && audioOk && !burnDirect
        ) PlaybackAttempt(PlayMethod.DIRECT_PLAY, true, true, null, passthrough, target, emptyList()) else null

        val streamReasons = buildList {
            if (!containerOk) add("${input.source.container?.uppercase() ?: "Container"} needs remux")
            addAll(audioReason)
        }
        val canStream = p.allowDirectStream && input.source.supportsDirectStream &&
            video.reasons.isEmpty() && caps.isEmpty() && !burnStream
        val directStream = if (canStream) PlaybackAttempt(
            PlayMethod.DIRECT_STREAM, copyVideo = true, copyAudio = audioOk, burnSubtitle = null,
            audioPassthrough = passthrough, target = target,
            reasons = streamReasons.ifEmpty { listOf("Remux") },
        ) else null

        val burn = input.subtitle?.takeIf { burnStream || needsBurn(input, PlayMethod.TRANSCODE) }
        val transcodeReasons = buildList {
            addAll(video.reasons); addAll(caps)
            if (burn != null) add("Subtitles burned in")
            if (isEmpty()) { if (!containerOk) add("Container"); addAll(audioReason) }
        }
        val transcode = if (p.allowTranscode) PlaybackAttempt(
            PlayMethod.TRANSCODE, copyVideo = false, copyAudio = audioOk && !passthroughOnlyCodec(input),
            burnSubtitle = burn, audioPassthrough = false, target = target, reasons = transcodeReasons,
        ) else null

        val ordered = listOfNotNull(directPlay, directStream, transcode)
        // Last resort: the original file even though something isn't ideal (e.g. the server
        // can't transcode) — better a picture with caveats than an error. Never when the user
        // disabled direct play.
        val lastResort = if (directPlay == null && p.allowDirectPlay) PlaybackAttempt(
            PlayMethod.DIRECT_PLAY, true, true, null, passthrough, target,
            reasons = (video.reasons + caps + streamReasons).ifEmpty { listOf("Fallback") }, bestEffort = true,
        ) else null
        return (ordered + listOfNotNull(lastResort)).ifEmpty {
            // every method disabled in Settings: still play the file rather than dead-end
            listOf(PlaybackAttempt(PlayMethod.DIRECT_PLAY, true, true, null, passthrough, target, listOf("All methods disabled"), bestEffort = true))
        }
    }

    // ── video ─────────────────────────────────────────────────────────────────────────

    data class VideoCheck(val reasons: List<String>, val hdrProblem: Boolean)

    fun videoProblems(input: DecisionInput): VideoCheck {
        val v = input.source.video ?: return VideoCheck(emptyList(), false)
        val reasons = mutableListOf<String>()
        val dec = input.caps.decoder(v.codec)
        if (dec == null) {
            reasons += "${label(v.codec)} video not supported"
        } else {
            val w = v.width ?: 0
            val h = v.height ?: 0
            if (w > dec.maxWidth || h > dec.maxHeight) reasons += "${MediaLabels.resolution(h, w)} ${label(v.codec)} too large for this device"
            if ((v.bitDepth ?: 8) > 8 && !dec.tenBit) reasons += "${v.bitDepth}-bit ${label(v.codec)} not supported"
            val fps = v.frameRate
            if (fps != null && dec.maxFps != null && fps > dec.maxFps + 0.5f) reasons += "${fps.toInt()} fps too fast"
        }
        val hdr = hdrProblem(v, input)
        if (hdr != null) reasons += hdr
        return VideoCheck(reasons, hdr != null)
    }

    /** Null when the HDR (or SDR) picture can be shown as the user wants; else the reason. */
    fun hdrProblem(v: VideoInfo, input: DecisionInput): String? {
        if (v.hdr == HdrKind.SDR) return null
        // DV with an SDR-compatible base layer plays as SDR everywhere
        if (v.hdr == HdrKind.DOLBY_VISION && v.doviBlCompatId == 2) return null
        if (input.playback.hdr == HdrMode.ALWAYS_SDR) return "SDR requested (tone-map)"
        val display = input.caps.displayHdr
        val ok = when (v.hdr) {
            HdrKind.SDR -> true
            HdrKind.HDR10 -> HdrKind.HDR10 in display
            HdrKind.HDR10_PLUS -> HdrKind.HDR10_PLUS in display || HdrKind.HDR10 in display
            HdrKind.HLG -> HdrKind.HLG in display
            HdrKind.DOLBY_VISION -> {
                val profile = v.doviProfile
                val native = profile != null && profile in input.caps.dolbyVisionProfiles && HdrKind.DOLBY_VISION in display
                native || when (v.doviBlCompatId) {
                    1 -> HdrKind.HDR10 in display
                    4 -> HdrKind.HLG in display
                    else -> v.hdr10Fallback && HdrKind.HDR10 in display
                }
            }
        }
        return if (ok) null else "${v.hdr.label} not supported by the display (tone-map)"
    }

    /** Quality / resolution caps from Settings. */
    fun capProblems(input: DecisionInput): List<String> {
        val out = mutableListOf<String>()
        val maxKbps = maxBitrateKbps(input)
        val br = input.source.bitrateKbps
        if (maxKbps != null && br != null && br > maxKbps) out += "Over ${mbps(maxKbps)} limit"
        val maxH = maxHeight(input)
        val h = input.source.video?.height
        if (maxH != null && h != null && h > maxH + 8) out += "Over ${maxH}p limit"
        return out
    }

    fun maxBitrateKbps(input: DecisionInput): Int? {
        val q = if (input.isLocal) input.playback.qualityLocal else input.playback.qualityRemote
        return listOfNotNull(q.maxBitrateKbps, input.pick?.maxBitrateKbps).minOrNull()
    }

    fun maxHeight(input: DecisionInput): Int? {
        val q = if (input.isLocal) input.playback.qualityLocal else input.playback.qualityRemote
        return listOfNotNull(q.maxHeight, input.pick?.maxHeight, input.playback.maxResolution.maxHeight).minOrNull()
    }

    // ── container ─────────────────────────────────────────────────────────────────────

    fun containerOk(input: DecisionInput): Boolean {
        val c = Codecs.container(input.source.container) ?: return true // unknown: let the player try
        return c in DeviceCaps.CONTAINERS
    }

    // ── audio ─────────────────────────────────────────────────────────────────────────

    fun audioPlayable(input: DecisionInput): Boolean {
        val a = input.audio ?: return true
        return passthroughFor(a, input) || a.codec in input.caps.audioDecoders
    }

    /** True when [a] would be bitstreamed to the HDMI sink (allowed in Settings + supported). */
    fun passthroughFor(a: AudioTrack?, input: DecisionInput): Boolean {
        a ?: return false
        val prefs = input.audioPrefs
        if (prefs.passthrough != PassthroughMode.AUTO) return false
        if (prefs.needsPcm) return false // night mode / boost only work on decoded audio
        val max = prefs.channels.max
        if (max != null && max <= 2) return false // stereo downmix requested: decode to PCM
        val enabled = when (a.codec) {
            "ac3" -> prefs.passthroughAc3
            "eac3" -> prefs.passthroughEac3
            "dts" -> prefs.passthroughDts
            "dtshd" -> prefs.passthroughDtsHd
            "truehd" -> prefs.passthroughTrueHd
            else -> false
        }
        return enabled && a.codec in input.caps.passthrough
    }

    /** Selected audio only works as passthrough, which an HLS transcode can't carry reliably. */
    private fun passthroughOnlyCodec(input: DecisionInput): Boolean {
        val a = input.audio ?: return false
        return a.codec !in input.caps.audioDecoders && a.codec in setOf("dts", "dtshd", "truehd")
    }

    // ── subtitles ─────────────────────────────────────────────────────────────────────

    /** Whether the selected subtitle must be burned into the video for [method]. */
    fun needsBurn(input: DecisionInput, method: PlayMethod): Boolean {
        val s = input.subtitle ?: return false
        if (s.isLocal) return false // the server has never seen this file
        val byPolicy = when (input.subtitlePrefs.burnIn) {
            BurnInPolicy.ALWAYS -> true
            BurnInPolicy.COMPLEX -> s.format.isImage || s.format.isStyled
            BurnInPolicy.IMAGE -> s.format.isImage
            BurnInPolicy.AUTO -> false
        }
        if (byPolicy) return true
        return !canRenderLocally(s, input, method)
    }

    /** Media3 renders the subtitle itself (embedded in the file, or as a sidecar we fetch). */
    fun canRenderLocally(s: SubtitleTrack, input: DecisionInput, method: PlayMethod): Boolean {
        val f = s.format
        if (f == SubtitleFormat.OTHER) return false
        if (s.external) return !f.isImage // .srt/.ass/.vtt sidecars yes; .sup / .idx no
        return when (method) {
            PlayMethod.DIRECT_PLAY -> when (f) {
                SubtitleFormat.PGS, SubtitleFormat.VOBSUB -> Codecs.container(input.source.container) in setOf("mkv", "webm")
                SubtitleFormat.DVB -> Codecs.container(input.source.container) in setOf("ts", "mpegts")
                else -> true
            }
            // Through the server's HLS: Jellyfin extracts embedded TEXT subtitles as sidecars;
            // Plex (no sidecar extraction we can rely on read-only) burns them.
            PlayMethod.DIRECT_STREAM, PlayMethod.TRANSCODE -> input.server.jellyfinApi && !f.isImage
        }
    }

    // ── transcode target ──────────────────────────────────────────────────────────────

    /** The tallest converted picture this device decodes (in the codec asked for). */
    fun convertedMaxHeight(input: DecisionInput): Int {
        val hevc = input.caps.decoder("hevc")?.takeIf { input.playback.preferHevc }
        return (hevc ?: input.caps.decoder("h264"))?.maxHeight ?: 1080
    }

    fun target(input: DecisionInput, toneMap: Boolean): TranscodeTarget {
        val caps = input.caps
        val hevc = caps.decoder("hevc")
        val decoderMaxH = convertedMaxHeight(input)
        val videoCodecs = buildList {
            if (input.playback.preferHevc && hevc != null) add("hevc")
            add("h264")
        }
        val srcH = input.source.video?.height ?: 1080
        val capH = listOfNotNull(maxHeight(input), decoderMaxH, srcH.coerceAtLeast(480)).min()
        val maxH = capH.coerceAtLeast(360)
        val maxW = (maxH * 16 + 8) / 9
        val srcKbps = input.source.bitrateKbps
        val capKbps = maxBitrateKbps(input)
        val kbps = listOfNotNull(capKbps, srcKbps?.let { (it * 1.1).toInt() }, DEFAULT_TRANSCODE_KBPS.takeIf { capKbps == null && srcKbps == null })
            .minOrNull() ?: DEFAULT_TRANSCODE_KBPS
        val audioCodecs = buildList {
            add("aac")
            for (c in listOf("eac3", "ac3")) if (c in caps.audioDecoders || passthroughFor(AudioTrack("", 0, c, 6), input)) add(c)
            add("mp3")
        }.distinct()
        val maxCh = listOfNotNull(input.audioPrefs.channels.max, if (audioCodecs.any { it == "ac3" || it == "eac3" }) 6 else caps.maxPcmChannels)
            .min().coerceIn(2, 8)
        return TranscodeTarget(videoCodecs, audioCodecs, kbps.coerceAtLeast(720), maxW, maxH, maxCh, toneMap)
    }

    const val DEFAULT_TRANSCODE_KBPS = 20_000

    private fun mbps(kbps: Int) = if (kbps % 1000 == 0) "${kbps / 1000} Mbps" else "${"%.1f".format(Locale.US, kbps / 1000f)} Mbps"

    fun label(codec: String?): String = when (codec) {
        null -> "This"
        "h264" -> "H.264"
        "hevc" -> "HEVC"
        "mpeg2video" -> "MPEG-2"
        "mpeg4" -> "MPEG-4"
        "eac3" -> "E-AC3"
        "dtshd" -> "DTS-HD"
        "truehd" -> "TrueHD"
        else -> codec.uppercase()
    }
}

/** Short labels for the tech line ("4K", "1080p"). */
object MediaLabels {
    fun resolution(height: Int?, width: Int? = null): String {
        val h = height ?: 0
        val w = width ?: 0
        return when {
            w >= 3200 || h >= 1600 -> "4K"
            w >= 1800 || h >= 800 -> "1080p"
            w >= 1200 || h >= 600 -> "720p"
            h > 0 || w > 0 -> "SD"
            else -> ""
        }
    }
}
