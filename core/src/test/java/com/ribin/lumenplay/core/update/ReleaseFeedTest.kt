package com.ribin.lumenplay.core.update

import java.io.IOException
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ReleaseFeedTest {
    private fun ask(code: Int, body: String, tag: String = "v"): List<PublishedRelease> = MockWebServer().run {
        enqueue(MockResponse().setResponseCode(code).setBody(body))
        start()
        try { ReleaseFeed.read(OkHttpClient(), url("/latest").toString(), tag) } finally { shutdown() }
    }

    @Test fun readsTheVersionAndTheFiles() {
        val r = ask(200, """{"tag_name":"v0.6.1","draft":false,"assets":[{"name":"lumenplay-0.6.1.apk","browser_download_url":"https://example.org/a.apk","size":5},{"name":"x"}]}""")
        assertEquals(listOf(PublishedRelease("0.6.1", listOf(ReleaseAsset("lumenplay-0.6.1.apk", "https://example.org/a.apk", 5), ReleaseAsset("x", "", -1)))), r)
    }

    private val none = emptyList<PublishedRelease>()

    @Test fun nothingToOffer() {
        assertEquals(none, ask(404, ""))
        assertEquals(none, ask(200, """{"tag_name":"v1.0.0","prerelease":true,"assets":[]}"""))
        assertEquals(none, ask(200, """{"tag_name":"v1.0.0","draft":true,"assets":[]}"""))
        assertEquals(none, ask(200, """{"message":"?"}"""))
        assertEquals(none, ask(200, "[]"))
    }

    @Test fun noUsableAnswer() {
        assertThrows(IOException::class.java) { ask(403, "rate limit") }
        assertThrows(IOException::class.java) { ask(200, "<html>") }
    }

    /** Two apps release here: each hears of its own only, whether it asks for the latest or the list. */
    @Test fun eachAppSeesItsOwnReleases() {
        fun o(tag: String, more: String = "") = """{"tag_name":"$tag"$more,"assets":[]}"""
        val all = "[${o("lumenmusic-v0.8.0", ""","draft":true""")},${o("lumenmusic-v0.7.1")},${o("v0.7.1")},${o("v0.7.0")},${o("lumenmusic-v0.7.0")}]"
        assertEquals(listOf("0.7.1", "0.7.0"), ask(200, all, "lumenmusic-v").map { it.version })
        assertEquals(listOf("0.7.1", "0.7.0"), ask(200, all).map { it.version })
        assertEquals(none, ask(200, o("lumenmusic-v0.7.0")))
        assertEquals(none, ask(200, o("v0.7.0"), "lumenmusic-v"))
    }
}
