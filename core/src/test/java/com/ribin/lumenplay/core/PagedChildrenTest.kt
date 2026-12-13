package com.ribin.lumenplay.core

import com.ribin.lumenplay.core.jellyfin.JellyfinClient
import com.ribin.lumenplay.core.plex.PlexClient
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Test

/** Children listings come in pages, so a 450-episode season isn't one response over the body cap. */
class PagedChildrenTest {
    private val total = 450

    @Test fun plexChildrenArePaged() = runTest {
        val srv = MockWebServer().apply {
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val start = request.getHeader("X-Plex-Container-Start")!!.toInt()
                    val size = request.getHeader("X-Plex-Container-Size")!!.toInt()
                    val items = (start until minOf(total, start + size)).joinToString(",") {
                        """{"ratingKey":"$it","type":"episode","title":"E$it","parentIndex":1,"index":${it + 1}}"""
                    }
                    return MockResponse().setBody("""{"MediaContainer":{"offset":$start,"totalSize":$total,"Metadata":[$items]}}""")
                }
            }
            start()
        }
        try {
            val got = PlexClient(Fixtures.IDENTITY).children(Fixtures.plexSession(srv.url("/").toString()), "s1").getOrThrow()
            assertEquals(total, got.size)
            assertEquals((0 until total).map { "$it" }, got.map { it.id })
            val reqs = List(srv.requestCount) { srv.takeRequest() }
            assertEquals(listOf("0", "200", "400"), reqs.map { it.getHeader("X-Plex-Container-Start") })
            assertEquals(PlexClient.CHILDREN_PAGE.toString(), reqs.first().getHeader("X-Plex-Container-Size"))
        } finally { srv.shutdown() }
    }

    @Test fun jellyfinChildrenArePaged() = runTest {
        val srv = MockWebServer().apply {
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val url = request.requestUrl!!
                    val start = url.queryParameter("StartIndex")!!.toInt()
                    val size = url.queryParameter("Limit")!!.toInt()
                    val items = (start until minOf(total, start + size)).joinToString(",") {
                        """{"Id":"e$it","Type":"Episode","Name":"E$it","ParentIndexNumber":1,"IndexNumber":${it + 1}}"""
                    }
                    return MockResponse().setBody("""{"Items":[$items],"TotalRecordCount":$total,"StartIndex":$start}""")
                }
            }
            start()
        }
        try {
            val got = JellyfinClient(Fixtures.IDENTITY).children(Fixtures.jellyfinSession(srv.url("/").toString()), "s1").getOrThrow()
            assertEquals(total, got.size)
            val reqs = List(srv.requestCount) { srv.takeRequest().requestUrl!! }
            assertEquals(listOf("0", "200", "400"), reqs.map { it.queryParameter("StartIndex") })
            assertEquals(JellyfinClient.CHILDREN_PAGE.toString(), reqs.first().queryParameter("Limit"))
        } finally { srv.shutdown() }
    }

    @Test fun aServerThatIgnoresPagingIsReadOnce() = runTest {
        val srv = MockWebServer().apply {
            enqueue(MockResponse().setBody("""{"MediaContainer":{"Metadata":[{"ratingKey":"1","type":"episode","title":"A"},{"ratingKey":"2","type":"episode","title":"B"}]}}"""))
            start()
        }
        try {
            assertEquals(2, PlexClient(Fixtures.IDENTITY).children(Fixtures.plexSession(srv.url("/").toString()), "s1").getOrThrow().size)
            assertEquals(1, srv.requestCount)
        } finally { srv.shutdown() }
    }
}
