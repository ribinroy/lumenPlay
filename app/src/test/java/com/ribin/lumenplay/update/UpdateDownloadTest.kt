package com.ribin.lumenplay.update

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.File
import java.util.concurrent.TimeUnit

class UpdateDownloadTest {
    private lateinit var server: MockWebServer
    private val client = OkHttpClient.Builder().readTimeout(60, TimeUnit.SECONDS).build()
    private lateinit var out: File

    @Before fun setUp() {
        server = MockWebServer().apply { start() }
        out = File.createTempFile("update", ".apk").apply { delete() }
    }

    @After fun tearDown() {
        server.shutdown()
        out.delete()
    }

    private fun req() = Request.Builder().url(server.url("/a.apk")).build()

    @Test fun downloadsBodyAndReportsProgress() = runBlocking {
        val bytes = ByteArray(300_000) { it.toByte() }
        server.enqueue(MockResponse().setBody(Buffer().write(bytes)))
        val seen = mutableListOf<Float>()
        downloadTo(client, req(), out, maxBytes = 1_000_000) { seen += it }
        assertArrayEquals(bytes, out.readBytes())
        assertEquals(1f, seen.last())
    }

    @Test fun capOnArrivedBytesDeletesPartialFile() = runBlocking {
        server.enqueue(MockResponse().setChunkedBody(Buffer().write(ByteArray(200_000)), 8192))
        try {
            downloadTo(client, req(), out, maxBytes = 100_000)
            fail("expected the cap to stop it")
        } catch (e: IllegalStateException) {
            assertEquals("APK too large", e.message)
        }
        assertFalse(out.exists())
    }

    @Test fun httpErrorThrows() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(404))
        try {
            downloadTo(client, req(), out, maxBytes = 1_000)
            fail("expected an HTTP error")
        } catch (e: IllegalStateException) {
            assertEquals("HTTP 404", e.message)
        }
        assertFalse(out.exists())
    }

    /** A cancel must abort the blocking body read at once (the socket is closed), not wait out the read timeout. */
    @Test fun cancelAbortsStalledReadAndDeletesFile() = runBlocking {
        // 1 MB announced, 64 KB a second: the read blocks long after the cancel
        server.enqueue(MockResponse().setBody(Buffer().write(ByteArray(1_000_000))).throttleBody(64 * 1024, 1, TimeUnit.SECONDS))
        val job = async(Dispatchers.Default) { downloadTo(client, req(), out, maxBytes = 2_000_000) }
        delay(300)
        val started = System.nanoTime()
        job.cancel()
        withTimeout(3_000) {
            try {
                job.await()
                fail("expected a cancel")
            } catch (_: CancellationException) {
            }
        }
        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started) < 3_000)
        assertFalse(out.exists())
    }

    @Test fun staleApk() {
        assertTrue(isStaleUpdateApk(null, 500))
        assertTrue(isStaleUpdateApk(500, 500))
        assertTrue(isStaleUpdateApk(499, 500))
        assertFalse(isStaleUpdateApk(501, 500))
    }
}
