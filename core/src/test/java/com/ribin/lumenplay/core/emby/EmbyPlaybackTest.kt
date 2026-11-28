package com.ribin.lumenplay.core.emby

import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.playback.JellyfinPlaybackParser
import com.ribin.lumenplay.core.playback.Marker
import com.ribin.lumenplay.core.playback.MarkerKind
import com.ribin.lumenplay.core.playback.TrickplayInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EmbyPlaybackTest {
    private val emby = Server(ServerKind.EMBY, "emby-1", "Attic")
    private val jellyfin = Server(ServerKind.JELLYFIN, "jf-1", "Den")
    private val t = 10_000L // ticks per ms

    private fun json(video: Boolean = true) = """
        {"Id":"42","Name":"Pilot","Type":"Episode","RunTimeTicks":${600_000 * t},
         "Chapters":[
           {"Name":"Chapter 1","StartPositionTicks":0,"MarkerType":"Chapter"},
           {"Name":"Intro Start","StartPositionTicks":${30_000 * t},"MarkerType":"IntroStart"},
           {"Name":"Intro End","StartPositionTicks":${95_000 * t},"MarkerType":"IntroEnd"},
           {"Name":"Chapter 2","StartPositionTicks":${200_000 * t},"MarkerType":"Chapter"},
           {"Name":"Credits","StartPositionTicks":${560_000 * t},"MarkerType":"CreditsStart"}
         ],
         "MediaSources":[{"Id":"ms1","Container":"mkv","RunTimeTicks":${600_000 * t},
           "MediaStreams":[${if (video) """{"Type":"Video","Index":0,"Codec":"h264","Width":1280,"Height":720}""" else ""}]}]}
    """.trimIndent()

    @Test fun embyMarkersComeFromChapterMarkerTypes() {
        val p = JellyfinPlaybackParser.item(json(), emby)!!
        assertEquals(
            listOf(Marker(MarkerKind.INTRO, 30_000, 95_000), Marker(MarkerKind.CREDITS, 560_000, 600_000, final = true)),
            p.markers,
        )
        // the markers are not chapters
        assertEquals(listOf("Chapter 1", "Chapter 2"), p.chapters.map { it.title })
    }

    @Test fun embyPreviewsAreTheBifIndex() {
        val p = JellyfinPlaybackParser.item(json(), emby)!!
        assertEquals(TrickplayInfo.Bif("/Videos/42/index.bif?width=320&MediaSourceId=ms1"), p.sources.single().trickplay)
        assertNull(JellyfinPlaybackParser.item(json(video = false), emby)!!.sources.single().trickplay)
    }

    @Test fun jellyfinIgnoresEmbyMarkersAndHasNoBif() {
        val p = JellyfinPlaybackParser.item(json(), jellyfin)!!
        assertTrue(p.markers.isEmpty())
        assertNull(p.sources.single().trickplay)
    }

    @Test fun incompleteMarkersAreDropped() {
        val o = com.ribin.lumenplay.core.util.Js.parseObject(
            """{"Chapters":[{"StartPositionTicks":${95_000 * t},"MarkerType":"IntroEnd"},{"StartPositionTicks":${30_000 * t},"MarkerType":"IntroStart"}]}""",
        )
        // IntroEnd before IntroStart in the list is fine; an intro needs both, credits need a duration
        assertEquals(listOf(Marker(MarkerKind.INTRO, 30_000, 95_000)), JellyfinPlaybackParser.embyMarkers(o, null))
        val onlyStart = com.ribin.lumenplay.core.util.Js.parseObject("""{"Chapters":[{"StartPositionTicks":1,"MarkerType":"IntroStart"}]}""")
        assertTrue(JellyfinPlaybackParser.embyMarkers(onlyStart, 1000).isEmpty())
    }
}
