package com.ribin.lumenplay.core.playback

import com.ribin.lumenplay.core.Fixtures
import com.ribin.lumenplay.core.util.Js
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackParsersTest {

    @Test fun plexMovieSourceStreamsChaptersAndTrickplay() {
        val p = PlexPlaybackParser.item(Fixtures.read("plex_play_movie.json"), Fixtures.PLEX)!!
        assertEquals("501", p.item.id)
        assertEquals(2277302L, p.item.resumePositionMs)
        val s = p.sources.single()
        assertEquals("9001", s.id)
        assertEquals(0, s.index)
        assertEquals("mp4", s.container)
        assertEquals(27175, s.bitrateKbps)
        assertEquals("/library/parts/9101/1794659173/file.mp4", s.partKey)
        val v = s.video!!
        assertEquals("hevc", v.codec)
        assertEquals(10, v.bitDepth)
        assertEquals(HdrKind.DOLBY_VISION, v.hdr)
        assertEquals(8, v.doviProfile)
        assertEquals(1, v.doviBlCompatId)
        assertTrue(v.hdr10Fallback)
        // audio: ordinals in container order, languages normalised to 639-2/B
        assertEquals(listOf(0, 1), s.audio.map { it.ordinal })
        assertEquals(listOf("eng", "ger"), s.audio.map { it.language })
        assertTrue(s.audio[0].isSelected)
        // subtitles: embedded ordinals, forced flag
        assertEquals(listOf(0, 1, 2), s.subtitles.map { it.ordinal })
        assertTrue(s.subtitles[2].isForced)
        assertEquals(SubtitleFormat.MOV_TEXT, s.subtitles[0].format)
        assertEquals(TrickplayInfo.Bif("/library/parts/9101/indexes/sd"), s.trickplay)
        // chapters
        assertEquals(3, p.chapters.size)
        assertEquals("The Retreat", p.chapters[1].title)
        assertEquals(6000000L, p.chapters[2].endMs)
        assertTrue(p.markers.isEmpty())
    }

    @Test fun plexEpisodeMarkersAndExternalSubtitle() {
        val p = PlexPlaybackParser.item(Fixtures.read("plex_play_episode.json"), Fixtures.PLEX)!!
        assertEquals(listOf(MarkerKind.INTRO, MarkerKind.CREDITS), p.markers.map { it.kind })
        assertEquals(60000L, p.markers[0].startMs)
        assertTrue(p.markers[1].final)
        val subs = p.sources.single().subtitles
        val ext = subs.single { it.external }
        assertEquals(-1, ext.ordinal)
        assertEquals("/library/streams/206", ext.externalPath)
        assertEquals("fre", ext.language)
        assertEquals(listOf(0, 1, 2), subs.filter { !it.external }.map { it.ordinal })
        assertTrue(subs.single { it.id == "205" }.isHearingImpaired)
        assertTrue(subs.single { it.id == "205" }.format.isImage)
        val audio = p.sources.single().audio
        assertEquals("ac3", audio[0].codec)
        assertTrue(audio[0].isDefault)
        assertTrue(audio[1].isSelected)
        assertTrue(p.chapters.isEmpty())
    }

    @Test fun jellyfinItemSourcesSegmentsChaptersTrickplay() {
        val p = JellyfinPlaybackParser.item(Fixtures.read("jf_play_item.json"), Fixtures.JELLYFIN, Fixtures.read("jf_segments.json"))!!
        assertEquals(1872000L, p.item.resumePositionMs)
        val s = p.sources.single()
        assertEquals("ms1", s.id)
        assertEquals(18000, s.bitrateKbps)
        assertEquals("etag1", s.etag)
        assertEquals(HdrKind.HDR10, s.video!!.hdr)
        assertEquals("truehd", s.audio[0].codec)
        assertTrue(s.audio[0].atmos)
        assertEquals(1, s.audio[0].serverIndex)
        assertEquals(listOf(0, 1), s.subtitles.filter { !it.external }.map { it.ordinal })
        val ext = s.subtitles.single { it.external }
        assertEquals(5, ext.serverIndex)
        assertEquals(SubtitleFormat.ASS, ext.format)
        assertEquals(SubtitleFormat.PGS, s.subtitles[1].format)
        assertTrue(s.subtitles[1].isForced)
        // segments: Outro → credits, unknown types dropped
        assertEquals(listOf(MarkerKind.INTRO, MarkerKind.CREDITS), p.markers.map { it.kind })
        assertEquals(30000L, p.markers[0].startMs)
        // chapters fill their ends from the next start / duration
        assertEquals(listOf(0L, 600000L, 1500000L), p.chapters.map { it.startMs })
        assertEquals(2992000L, p.chapters.last().endMs)
        assertEquals("/Items/ep1/Images/Chapter/0", p.chapters[0].thumbPath)
        assertNull(p.chapters[1].thumbPath)
        // trickplay: smallest resolution ≥ 240 px
        val tp = s.trickplay as TrickplayInfo.JellyfinTiles
        assertEquals(320, tp.width)
        assertEquals(100, tp.perSheet)
    }

    @Test fun jellyfinTrickplayWithImpossibleSizesIsNone() {
        fun sheets(interval: Int = 10000, tile: Int = 10, width: Int = 320) = JellyfinPlaybackParser.trickplay(
            Js.parseObject("""{"Trickplay":{"ms1":{"320":{"Width":$width,"Height":180,"TileWidth":$tile,"TileHeight":10,"ThumbnailCount":5,"Interval":$interval}}}}"""),
            "ep1", "ms1",
        )
        assertNotNull(sheets())
        assertNull(sheets(interval = 0))
        assertNull(sheets(tile = 0))
        assertNull(sheets(width = -1))
    }

    @Test fun jellyfinWithoutSegmentsStillParses() {
        val p = JellyfinPlaybackParser.item(Fixtures.read("jf_play_item.json"), Fixtures.JELLYFIN, "not json")
        assertNotNull(p)
        assertTrue(p!!.markers.isEmpty())
    }

    @Test fun codecNormalisation() {
        assertEquals("dtshd", Codecs.audio("dca", "DTS-HD MA"))
        assertEquals("dts", Codecs.audio("dts", null))
        assertEquals("truehd", Codecs.audio("TrueHD"))
        assertEquals("h264", Codecs.video("AVC"))
        assertEquals("hevc", Codecs.video("h265"))
        assertEquals("mkv", Codecs.container("matroska,webm"))
        assertEquals(SubtitleFormat.PGS, SubtitleFormat.of("hdmv_pgs_subtitle"))
        assertEquals(SubtitleFormat.SRT, SubtitleFormat.of("subrip"))
        assertFalse(SubtitleFormat.SRT.isImage)
    }

    @Test fun scrubberSegmentsCoverTheWholeBar() {
        fun segs(d: Long, vararg c: Pair<Long, Long>) = scrubberSegments(c.map { Chapter(null, it.first, it.second) }, d)
        assertEquals(listOf(0f to 1f), segs(1000))
        assertEquals(listOf(0f to .15f, .15f to .3f, .3f to 1f), segs(1000, 150L to 300L, 300L to 500L)) // a late first chapter
        assertEquals(listOf(0f to .4f, .4f to 1f), segs(1000, 0L to 100L, 400L to 600L)) // a hole
        assertEquals(listOf(0f to .25f, .25f to 1f), segs(1000, 250L to 500L, 250L to 600L, 1200L to 1300L))
        assertEquals(listOf(0f to 1f), segs(0, 0L to 5L, 5L to 9L)) // no duration yet
    }

    @Test fun singleChapterIsNoSegmentation() {
        assertTrue(normalizeChapters(listOf(Chapter("x", 0, -1)), 1000L).isEmpty())
    }
}
