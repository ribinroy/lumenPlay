package com.ribin.lumenplay.core.cast

import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.playback.AudioTrack
import com.ribin.lumenplay.core.playback.HdrKind
import com.ribin.lumenplay.core.playback.PlaybackSource
import com.ribin.lumenplay.core.playback.SubtitleTrack
import com.ribin.lumenplay.core.playback.VideoInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CastPlanTest {
    private fun input(
        server: ServerKind = ServerKind.JELLYFIN, container: String? = "mp4", video: String? = "h264", height: Int? = 1080,
        audio: String? = "aac", sub: CastSubtitleKind = CastSubtitleKind.NONE, tenBit: Boolean = false, hdr: Boolean = false,
    ) = CastInput(server, container, video, if (height != null) height * 16 / 9 else null, height, tenBit, hdr, audio, sub)

    @Test fun castSafeFileIsDirect() {
        val d = CastPlan.decide(input())
        assertEquals(CastMethod.DIRECT, d.method)
        assertEquals(CastSubtitle.NONE, d.subtitle)
        assertFalse(d.hls)
    }

    @Test fun mkvWithH264IsRemuxed() {
        assertEquals(CastMethod.REMUX, CastPlan.decide(input(container = "matroska")).method)
    }

    @Test fun dtsAudioIsRemuxedWithAudioConverted() {
        val d = CastPlan.decide(input(audio = "dca"))
        assertEquals(CastMethod.REMUX, d.method)
        assertFalse(d.copyAudio)
    }

    @Test fun hevcFourKAndHdrAreTranscoded() {
        assertEquals(CastMethod.TRANSCODE, CastPlan.decide(input(video = "hevc")).method)
        assertEquals(CastMethod.TRANSCODE, CastPlan.decide(input(height = 2160)).method)
        assertEquals(CastMethod.TRANSCODE, CastPlan.decide(input(hdr = true)).method)
        assertEquals(CastMethod.TRANSCODE, CastPlan.decide(input(tenBit = true)).method)
    }

    @Test fun jellyfinTextSubtitleIsAWebVttSidecar() {
        val d = CastPlan.decide(input(sub = CastSubtitleKind.TEXT))
        assertEquals(CastMethod.DIRECT, d.method)
        assertEquals(CastSubtitle.SIDECAR, d.subtitle)
    }

    @Test fun pictureSubtitlesAndPlexSubtitlesAreBurnedIn() {
        val img = CastPlan.decide(input(sub = CastSubtitleKind.IMAGE))
        assertEquals(CastMethod.TRANSCODE, img.method)
        assertEquals(CastSubtitle.BURN, img.subtitle)
        val plex = CastPlan.decide(input(server = ServerKind.PLEX, sub = CastSubtitleKind.TEXT))
        assertEquals(CastMethod.TRANSCODE, plex.method)
        assertEquals(CastSubtitle.BURN, plex.subtitle)
    }

    @Test fun inputFromASourceDropsSubtitlesOnThePhone() {
        val src = PlaybackSource(
            "s", 0, container = "mkv", video = VideoInfo("hevc", bitDepth = 10, width = 3840, height = 2160, hdr = HdrKind.HDR10),
        )
        val audio = AudioTrack("1", 0, "eac3")
        val local = SubtitleTrack("x", -1, "srt", localUri = "file:///sdcard/x.srt")
        val i = CastPlan.input(ServerKind.EMBY, src, audio, local)
        assertTrue(i.tenBit)
        assertTrue(i.hdr)
        assertEquals(CastSubtitleKind.NONE, i.subtitle)
        val pgs = CastPlan.input(ServerKind.EMBY, src, audio, SubtitleTrack("p", 0, "pgssub"))
        assertEquals(CastSubtitleKind.IMAGE, pgs.subtitle)
    }
}
