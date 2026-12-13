package com.ribin.lumenplay.core.library

import com.ribin.lumenplay.core.Fixtures
import com.ribin.lumenplay.core.jellyfin.JellyfinClient
import com.ribin.lumenplay.core.jellyfin.JellyfinParser
import com.ribin.lumenplay.core.library.RemoteTrailer.Entry
import com.ribin.lumenplay.core.model.JellyfinSession
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Details' YouTube trailer fallback: Jellyfin / Emby `RemoteTrailers` → one YouTube id
 * (URL forms, the name ranking) — parsers and MockWebServer only, never a real server.
 */
class RemoteTrailerTest {
    private val id = "dQw4w9WgXcQ"

    @Test fun acceptedUrlForms() {
        listOf(
            "https://www.youtube.com/watch?v=$id",
            "http://youtube.com/watch?v=$id",
            "https://m.youtube.com/watch?v=$id",
            "https://music.youtube.com/watch?v=$id",
            "https://www.youtube.com/watch?feature=share&v=$id&t=10",
            "https://www.youtube.com/watch?v=$id#t=5",
            "https://WWW.YouTube.com/watch?v=$id",
            "www.youtube.com/watch?v=$id",
            "https://youtu.be/$id",
            "https://youtu.be/$id?t=3",
            "https://www.youtube.com/embed/$id",
            "  https://youtu.be/$id  ",
        ).forEach { assertEquals(it, id, RemoteTrailer.youtubeId(it)) }
        assertEquals("a-b_C123456", RemoteTrailer.youtubeId("https://youtu.be/a-b_C123456"))
    }

    @Test fun rejectedUrls() {
        listOf(
            null, "", "   ",
            "https://www.youtube.com/watch?v=short",
            "https://www.youtube.com/watch?v=${id}X", // 12 chars
            "https://www.youtube.com/watch?v=dQw4w9WgX.Q", // bad char
            "https://www.youtube.com/watch",
            "https://www.youtube.com/watch?vv=$id",
            "https://www.youtube.com/channel/$id",
            "https://www.youtube.com/shorts/$id",
            "https://youtu.be/",
            "https://notyoutube.com/watch?v=$id",
            "https://youtube.com.evil.example/watch?v=$id",
            "https://vimeo.com/123456789",
            "https://www.imdb.com/video/vi123456789",
            "https://youtu.be.example/$id",
        ).forEach { assertNull("$it", RemoteTrailer.youtubeId(it)) }
    }

    @Test fun ranking() {
        fun yt(n: Int) = "https://www.youtube.com/watch?v=${"abcdefghij"}$n"
        // official beats final beats plain trailer beats teaser beats anything
        val all = listOf(
            Entry("Clip", yt(0)), Entry("Teaser", yt(1)), Entry("Trailer 2", yt(2)),
            Entry("Final Trailer", yt(3)), Entry("OFFICIAL TRAILER", yt(4)), Entry("Official Trailer 2", yt(5)),
        )
        assertEquals("abcdefghij4", RemoteTrailer.pick(all))
        assertEquals("abcdefghij3", RemoteTrailer.pick(all.take(4)))
        assertEquals("abcdefghij2", RemoteTrailer.pick(all.take(3)))
        assertEquals("abcdefghij1", RemoteTrailer.pick(all.take(2)))
        assertEquals("abcdefghij0", RemoteTrailer.pick(all.take(1)))
        // "Teaser Trailer" is a teaser (rank 4), not rank 3
        assertEquals("abcdefghij1", RemoteTrailer.pick(listOf(Entry("Teaser Trailer", yt(0)), Entry("Trailer", yt(1)))))
        assertEquals("abcdefghij0", RemoteTrailer.pick(listOf(Entry("Teaser Trailer", yt(0)), Entry("Featurette", yt(1)))))
        // ties keep list order; a null name is "otherwise"
        assertEquals("abcdefghij1", RemoteTrailer.pick(listOf(Entry(null, yt(0)), Entry("trailer", yt(1)), Entry("Trailer", yt(2)))))
        assertEquals("abcdefghij0", RemoteTrailer.pick(listOf(Entry(null, yt(0)), Entry("Promo", yt(1)))))
        // a better name on a non-YouTube URL isn't a candidate
        assertEquals("abcdefghij1", RemoteTrailer.pick(listOf(Entry("Official Trailer", "https://vimeo.com/1"), Entry("Promo", yt(1)))))
    }

    @Test fun promoHeavyListPicksTheFinalTrailer() {
        val list = listOf(
            Entry("Buy It on Digital Now!", "https://www.youtube.com/watch?v=AAAAAAAAAA1"),
            Entry("Tickets on sale now!", "https://www.youtube.com/watch?v=AAAAAAAAAA2"),
            Entry("In Theaters May 2", "https://www.youtube.com/watch?v=AAAAAAAAAA3"),
            Entry("Teaser Trailer", "https://www.youtube.com/watch?v=AAAAAAAAAA4"),
            Entry("Final Trailer", "https://www.youtube.com/watch?v=AAAAAAAAAA5"),
            Entry("Now Playing", "https://www.youtube.com/watch?v=AAAAAAAAAA6"),
        )
        assertEquals("AAAAAAAAAA5", RemoteTrailer.pick(list))
    }

    @Test fun rankedListsBestFirstThenListOrderDeduplicated() {
        fun yt(c: Char) = "https://www.youtube.com/watch?v=AAAAAAAAAA$c"
        val list = listOf(
            Entry("Buy It on Digital Now!", yt('1')),
            Entry("Tickets on sale now!", "https://youtu.be/AAAAAAAAAA2"),
            Entry("Official Trailer", "https://vimeo.com/1"), // not a candidate
            Entry("Teaser Trailer", yt('4')),
            Entry("Tickets (repost)", "https://m.youtube.com/watch?v=AAAAAAAAAA2"), // same video as #2
            Entry("Final Trailer", yt('5')),
            Entry("Final Trailer (embed)", "https://www.youtube.com/embed/AAAAAAAAAA5"), // the pick again
            Entry("Now Playing", yt('6')),
        )
        assertEquals(listOf("AAAAAAAAAA5", "AAAAAAAAAA1", "AAAAAAAAAA2", "AAAAAAAAAA4", "AAAAAAAAAA6"), RemoteTrailer.ranked(list))
        assertEquals(RemoteTrailer.ranked(list).first(), RemoteTrailer.pick(list))
        // no ranked name: the first candidate leads, the rest keep their order
        assertEquals(listOf("AAAAAAAAAA1", "AAAAAAAAAA2"), RemoteTrailer.ranked(listOf(Entry("Promo", yt('1')), Entry("Promo", yt('2')), Entry("Promo", yt('1')))))
        assertEquals(emptyList<String>(), RemoteTrailer.ranked(emptyList()))
        assertEquals(emptyList<String>(), RemoteTrailer.ranked(listOf(Entry("Trailer", "https://vimeo.com/1"))))
    }

    @Test fun emptyOrNoCandidates() {
        assertNull(RemoteTrailer.pick(emptyList()))
        assertNull(RemoteTrailer.pick(listOf(Entry("Official Trailer", "https://vimeo.com/1"), Entry("Trailer", null))))
    }

    @Test fun parserReadsRemoteTrailers() {
        val m = JellyfinParser.itemDetails(DETAILS, Fixtures.JELLYFIN)!!
        assertEquals("AAAAAAAAAA5", m.remoteTrailerYoutubeId)
        assertEquals(listOf("AAAAAAAAAA5", "AAAAAAAAAA1", "AAAAAAAAAA2", "AAAAAAAAAA4"), m.remoteTrailerYoutubeIds)
        assertNull(JellyfinParser.itemDetails("""{"Id":"m1","Name":"X","Type":"Movie"}""", Fixtures.JELLYFIN)!!.remoteTrailerYoutubeId)
        assertNull(JellyfinParser.itemDetails("""{"Id":"m1","Name":"X","Type":"Movie","RemoteTrailers":[]}""", Fixtures.JELLYFIN)!!.remoteTrailerYoutubeId)
    }

    @Test fun detailCallAsksForRemoteTrailersOnJellyfinAndEmby() = runBlocking {
        for (kind in listOf(ServerKind.JELLYFIN, ServerKind.EMBY)) {
            val server = MockWebServer()
            server.enqueue(MockResponse().setBody(DETAILS))
            server.start()
            try {
                val s = JellyfinSession(Server(kind, "s1", "Den"), server.url("/").toString(), Fixtures.TOKEN, "user-1")
                val item = JellyfinClient(Fixtures.IDENTITY).item(s, "m1").getOrThrow()
                assertEquals("AAAAAAAAAA5", item.remoteTrailerYoutubeId)
                val fields = server.takeRequest().requestUrl!!.queryParameter("Fields")!!.split(',')
                assertTrue("$kind: $fields", "RemoteTrailers" in fields)
            } finally {
                server.shutdown()
            }
        }
    }

    private companion object {
        val DETAILS = """{"Id":"m1","Name":"Example Movie","Type":"Movie","RemoteTrailers":[
            {"Url":"https://www.youtube.com/watch?v=AAAAAAAAAA1","Name":"Buy It on Digital Now!"},
            {"Url":"https://www.youtube.com/watch?v=AAAAAAAAAA2","Name":"Tickets on sale now!"},
            {"Url":"https://www.youtube.com/watch?v=AAAAAAAAAA4","Name":"Teaser Trailer"},
            {"Url":"https://www.youtube.com/watch?v=AAAAAAAAAA5","Name":"Final Trailer"}
        ]}"""
    }
}
