package com.ribin.lumenplay.core.playback

import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.prefs.AudioChannels
import com.ribin.lumenplay.core.prefs.AudioSettings
import com.ribin.lumenplay.core.prefs.BurnInPolicy
import com.ribin.lumenplay.core.prefs.HdrMode
import com.ribin.lumenplay.core.prefs.MaxResolution
import com.ribin.lumenplay.core.prefs.PassthroughMode
import com.ribin.lumenplay.core.prefs.PlaybackSettings
import com.ribin.lumenplay.core.prefs.SubtitleSettings
import com.ribin.lumenplay.core.prefs.VideoQuality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackDeciderTest {
    /** A typical 4K HDR stick: HEVC Main10 / H.264 / VP9 hardware, HDR10 + HLG TV, AC3/E-AC3 passthrough. */
    private val stick = DeviceCaps(
        video = mapOf(
            "h264" to VideoDecoder("h264", 4096, 2304),
            "hevc" to VideoDecoder("hevc", 4096, 2304, tenBit = true),
            "vp9" to VideoDecoder("vp9", 4096, 2304, tenBit = true),
        ),
        displayHdr = setOf(HdrKind.HDR10, HdrKind.HLG),
        audioDecoders = DeviceCaps.DEFAULT_AUDIO + setOf("ac3", "eac3"),
        passthrough = setOf("ac3", "eac3"),
        maxPcmChannels = 8,
    )

    private fun hevc4k(hdr: HdrKind = HdrKind.SDR, dvCompat: Int? = null, dvProfile: Int? = null) = VideoInfo(
        codec = "hevc", bitDepth = 10, width = 3840, height = 2160, hdr = hdr,
        doviProfile = dvProfile, doviBlCompatId = dvCompat, hdr10Fallback = dvCompat == 1,
    )

    private fun source(
        video: VideoInfo = VideoInfo("h264", bitDepth = 8, width = 1920, height = 1080),
        container: String = "mkv",
        audio: List<AudioTrack> = listOf(AudioTrack("1", 0, "eac3", 6, "eng")),
        subs: List<SubtitleTrack> = emptyList(),
        kbps: Int = 8000,
    ) = PlaybackSource("m1", 0, container = container, bitrateKbps = kbps, video = video, audio = audio, subtitles = subs, partKey = "/library/parts/1/2/file.$container")

    private fun input(
        src: PlaybackSource = source(),
        caps: DeviceCaps = stick,
        playback: PlaybackSettings = PlaybackSettings(),
        audioPrefs: AudioSettings = AudioSettings(),
        subPrefs: SubtitleSettings = SubtitleSettings(),
        sub: SubtitleTrack? = null,
        server: ServerKind = ServerKind.PLEX,
        local: Boolean = true,
    ) = DecisionInput(server, src, src.audio.firstOrNull(), sub, caps, playback, audioPrefs, subPrefs, local)

    @Test fun plainH264MkvDirectPlaysWithFallbacks() {
        val plan = PlaybackDecider.plan(input())
        assertEquals(listOf(PlayMethod.DIRECT_PLAY, PlayMethod.DIRECT_STREAM, PlayMethod.TRANSCODE), plan.map { it.method })
        assertTrue(plan[0].reasons.isEmpty())
        assertTrue(plan[0].audioPassthrough)
        assertFalse(plan.any { it.bestEffort })
    }

    @Test fun hdr10OnHdrDisplayDirectPlays() {
        val plan = PlaybackDecider.plan(input(source(video = hevc4k(HdrKind.HDR10))))
        assertEquals(PlayMethod.DIRECT_PLAY, plan.first().method)
    }

    @Test fun dolbyVision81PlaysAsHdr10WithoutDvDecoder() {
        val plan = PlaybackDecider.plan(input(source(video = hevc4k(HdrKind.DOLBY_VISION, dvCompat = 1, dvProfile = 8), container = "mp4")))
        assertEquals(PlayMethod.DIRECT_PLAY, plan.first().method)
    }

    @Test fun dolbyVisionProfile5NeedsToneMapTranscode() {
        val plan = PlaybackDecider.plan(input(source(video = hevc4k(HdrKind.DOLBY_VISION, dvCompat = 0, dvProfile = 5))))
        assertEquals(PlayMethod.TRANSCODE, plan.first().method)
        assertTrue(plan.first().target.toneMap)
        // the server may refuse: the original file is the best-effort last resort
        assertEquals(PlayMethod.DIRECT_PLAY, plan.last().method)
        assertTrue(plan.last().bestEffort)
    }

    @Test fun hdrOnSdrDisplayTranscodesThenFallsBack() {
        val sdrTv = stick.copy(displayHdr = emptySet())
        val plan = PlaybackDecider.plan(input(source(video = hevc4k(HdrKind.HDR10)), caps = sdrTv))
        assertEquals(PlayMethod.TRANSCODE, plan.first().method)
        assertTrue(plan.first().target.toneMap)
        assertEquals(listOf("h264"), plan.first().target.videoCodecs)
    }

    @Test fun alwaysSdrPreferenceForcesToneMap() {
        val plan = PlaybackDecider.plan(input(source(video = hevc4k(HdrKind.HDR10)), playback = PlaybackSettings(hdr = HdrMode.ALWAYS_SDR)))
        assertEquals(PlayMethod.TRANSCODE, plan.first().method)
        assertTrue(plan.first().target.toneMap)
    }

    @Test fun tenBitWithoutMain10DecoderTranscodes() {
        val caps = stick.copy(video = stick.video + ("hevc" to VideoDecoder("hevc", 4096, 2304, tenBit = false)))
        val plan = PlaybackDecider.plan(input(source(video = hevc4k()), caps = caps))
        assertEquals(PlayMethod.TRANSCODE, plan.first().method)
        assertTrue(plan.first().reasons.any { "10-bit" in it })
    }

    @Test fun unsupportedCodecTranscodes() {
        val plan = PlaybackDecider.plan(input(source(video = VideoInfo("vc1", width = 1920, height = 1080))))
        assertEquals(PlayMethod.TRANSCODE, plan.first().method)
    }

    @Test fun unsupportedContainerDirectStreams() {
        val plan = PlaybackDecider.plan(input(source(container = "m2ts")))
        assertEquals(PlayMethod.DIRECT_STREAM, plan.first().method)
        assertTrue(plan.first().copyVideo)
        assertTrue(plan.first().copyAudio)
    }

    @Test fun trueHdWithoutPassthroughDirectStreamsWithAudioConversion() {
        val src = source(audio = listOf(AudioTrack("1", 0, "truehd", 8, "eng")))
        val plan = PlaybackDecider.plan(input(src))
        assertEquals(PlayMethod.DIRECT_STREAM, plan.first().method)
        assertFalse(plan.first().copyAudio)
    }

    @Test fun trueHdWithPassthroughEnabledDirectPlays() {
        val caps = stick.copy(passthrough = stick.passthrough + "truehd")
        val src = source(audio = listOf(AudioTrack("1", 0, "truehd", 8, "eng")))
        val plan = PlaybackDecider.plan(input(src, caps = caps, audioPrefs = AudioSettings(passthroughTrueHd = true)))
        assertEquals(PlayMethod.DIRECT_PLAY, plan.first().method)
        assertTrue(plan.first().audioPassthrough)
    }

    @Test fun passthroughOffDecodesAc3Locally() {
        val plan = PlaybackDecider.plan(input(audioPrefs = AudioSettings(passthrough = PassthroughMode.OFF)))
        assertEquals(PlayMethod.DIRECT_PLAY, plan.first().method)
        assertFalse(plan.first().audioPassthrough)
    }

    @Test fun nightModeAndBoostDecodeInsteadOfBitstreaming() {
        assertTrue(PlaybackDecider.plan(input()).first().audioPassthrough) // baseline: AC-3 bitstreams
        val night = PlaybackDecider.plan(input(audioPrefs = AudioSettings(nightMode = true)))
        assertEquals(PlayMethod.DIRECT_PLAY, night.first().method)
        assertFalse(night.first().audioPassthrough)
        val boost = PlaybackDecider.plan(input(audioPrefs = AudioSettings(boost = com.ribin.lumenplay.core.prefs.AudioBoost.SMALL)))
        assertFalse(boost.first().audioPassthrough)
    }

    @Test fun stereoDownmixDisablesPassthrough() {
        val plan = PlaybackDecider.plan(input(audioPrefs = AudioSettings(channels = AudioChannels.STEREO)))
        assertFalse(plan.first().audioPassthrough)
        assertEquals(2, plan.first().target.maxAudioChannels)
    }

    @Test fun qualityCapsTranscode() {
        val p = PlaybackSettings(qualityLocal = VideoQuality.FHD_8)
        val plan = PlaybackDecider.plan(input(source(kbps = 12000), playback = p))
        assertEquals(PlayMethod.TRANSCODE, plan.first().method)
        assertEquals(8000, plan.first().target.maxBitrateKbps)
        assertEquals(1080, plan.first().target.maxHeight)
    }

    @Test fun remoteUsesRemoteQuality() {
        val p = PlaybackSettings(qualityLocal = VideoQuality.ORIGINAL, qualityRemote = VideoQuality.HD_4)
        assertEquals(PlayMethod.DIRECT_PLAY, PlaybackDecider.plan(input(playback = p, local = true)).first().method)
        assertEquals(PlayMethod.TRANSCODE, PlaybackDecider.plan(input(playback = p, local = false)).first().method)
    }

    @Test fun maxResolutionCapsTranscode() {
        val plan = PlaybackDecider.plan(input(source(video = hevc4k()), playback = PlaybackSettings(maxResolution = MaxResolution.FHD)))
        assertEquals(PlayMethod.TRANSCODE, plan.first().method)
        assertEquals(1080, plan.first().target.maxHeight)
        assertEquals(1920, plan.first().target.maxWidth)
    }

    @Test fun disabledMethodsAreSkipped() {
        val p = PlaybackSettings(allowDirectStream = false, allowTranscode = false)
        assertEquals(listOf(PlayMethod.DIRECT_PLAY), PlaybackDecider.plan(input(playback = p)).map { it.method })
        // nothing allowed at all → still the file (never a dead end)
        val none = PlaybackSettings(allowDirectPlay = false, allowDirectStream = false, allowTranscode = false)
        val plan = PlaybackDecider.plan(input(playback = none))
        assertEquals(1, plan.size)
        assertTrue(plan.single().bestEffort)
    }

    @Test fun pgsInMkvRendersLocallyButBurnPolicyForcesTranscode() {
        val pgs = SubtitleTrack("9", 0, "pgs", language = "eng")
        val src = source(subs = listOf(pgs))
        assertEquals(PlayMethod.DIRECT_PLAY, PlaybackDecider.plan(input(src, sub = pgs)).first().method)
        val burn = PlaybackDecider.plan(input(src, sub = pgs, subPrefs = SubtitleSettings(burnIn = BurnInPolicy.IMAGE)))
        assertEquals(PlayMethod.TRANSCODE, burn.first().method)
        assertEquals(pgs, burn.first().burnSubtitle)
    }

    @Test fun externalImageSubtitleMustBurn() {
        val sup = SubtitleTrack("9", -1, "pgs", language = "eng", external = true, externalPath = "/library/streams/9")
        val plan = PlaybackDecider.plan(input(source(subs = listOf(sup)), sub = sup))
        assertEquals(PlayMethod.TRANSCODE, plan.first().method)
        assertEquals(sup, plan.first().burnSubtitle)
    }

    @Test fun externalSrtIsASidecarNotABurn() {
        val srt = SubtitleTrack("9", -1, "srt", language = "eng", external = true, externalPath = "/library/streams/9")
        val plan = PlaybackDecider.plan(input(source(subs = listOf(srt)), sub = srt))
        assertEquals(PlayMethod.DIRECT_PLAY, plan.first().method)
        assertNull(plan.first().burnSubtitle)
    }

    @Test fun plexDirectStreamBurnsEmbeddedTextButJellyfinExtracts() {
        val srt = SubtitleTrack("4", 0, "srt", language = "eng", serverIndex = 4)
        val src = source(container = "m2ts", subs = listOf(srt))
        assertEquals(PlayMethod.TRANSCODE, PlaybackDecider.plan(input(src, sub = srt, server = ServerKind.PLEX)).first().method)
        assertEquals(PlayMethod.DIRECT_STREAM, PlaybackDecider.plan(input(src, sub = srt, server = ServerKind.JELLYFIN)).first().method)
    }

    @Test fun jellyfinSourceFlagsRespected() {
        val src = source().copy(supportsDirectPlay = false)
        assertEquals(PlayMethod.DIRECT_STREAM, PlaybackDecider.plan(input(src, server = ServerKind.JELLYFIN)).first().method)
    }

    @Test fun techLineMatchesMock() {
        val src = source(video = hevc4k(HdrKind.HDR10))
        val attempt = PlaybackDecider.plan(input(src)).first()
        assertEquals("Playing from Plex · Direct Play · 4K HEVC · HDR10", TechLines.describe(ServerKind.PLEX, src, attempt, stick).toString())
        val dv = source(video = hevc4k(HdrKind.DOLBY_VISION, dvCompat = 1, dvProfile = 8))
        val dvAttempt = PlaybackDecider.plan(input(dv)).first()
        assertEquals("HDR10", TechLines.describe(ServerKind.JELLYFIN, dv, dvAttempt, stick).hdr)
    }
}
