package com.ribin.lumenplay.core.update

import java.io.IOException
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class ReleaseFeedTest {
    private fun ask(code: Int, body: String): PublishedRelease? = MockWebServer().run {
        enqueue(MockResponse().setResponseCode(code).setBody(body))
        start()
        try { ReleaseFeed.latest(OkHttpClient(), url("/latest").toString()) } finally { shutdown() }
    }

    @Test fun readsTheVersionAndTheFiles() {
        val r = ask(200, """{"tag_name":"v0.6.1","draft":false,"assets":[{"name":"lumenplay-0.6.1.apk","browser_download_url":"https://example.org/a.apk","size":5},{"name":"x"}]}""")
        assertEquals(PublishedRelease("0.6.1", listOf(ReleaseAsset("lumenplay-0.6.1.apk", "https://example.org/a.apk", 5), ReleaseAsset("x", "", -1))), r)
    }

    @Test fun nothingToOffer() {
        assertNull(ask(404, ""))
        assertNull(ask(200, """{"tag_name":"v1.0.0","prerelease":true,"assets":[]}"""))
        assertNull(ask(200, """{"tag_name":"v1.0.0","draft":true,"assets":[]}"""))
        assertNull(ask(200, """{"message":"?"}"""))
    }

    @Test fun noUsableAnswer() {
        assertThrows(IOException::class.java) { ask(403, "rate limit") }
        assertThrows(IOException::class.java) { ask(200, "<html>") }
        assertThrows(IOException::class.java) { ask(200, "[]") }
    }
}
