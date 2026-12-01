package com.ribin.lumenplay.core.net

import com.ribin.lumenplay.core.Fixtures
import com.ribin.lumenplay.core.plex.PlexClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.util.concurrent.TimeUnit

class TransportTest {
    private lateinit var server: MockWebServer

    @Before fun setUp() { server = MockWebServer().apply { start() } }
    @After fun tearDown() { server.shutdown() }

    /** Records OkHttp's own "call canceled" event — proof the socket was released, not just abandoned. */
    private class CancelSpy : EventListener() {
        val canceled = CompletableDeferred<Unit>()
        override fun canceled(call: Call) { canceled.complete(Unit) }
    }

    // reads the request, never answers: only a cancel (or the 15 s call timeout) ends the call
    private fun slowResponse() = MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE)

    @Test fun cancellingTheCoroutineCancelsTheCall() = runBlocking {
        server.enqueue(slowResponse())
        val spy = CancelSpy()
        val client = Http.client.newBuilder().eventListener(spy).build()
        val job = async(Dispatchers.Default) { client.exchange(Request.Builder().url(server.url("/slow")).build()) }
        server.takeRequest(5, TimeUnit.SECONDS) // the request is on the wire
        job.cancel()
        withTimeout(5_000) { spy.canceled.await() }
        assertTrue(job.isCancelled)
    }

    @Test fun clientCallPropagatesCancellationInsteadOfReturningAFailure() = runBlocking {
        server.enqueue(slowResponse())
        val spy = CancelSpy()
        val client = PlexClient(Fixtures.IDENTITY, Http.client.newBuilder().eventListener(spy).build())
        var result: Result<*>? = null
        val job = async(Dispatchers.Default) { result = client.libraries(Fixtures.plexSession(server.url("/").toString())) }
        server.takeRequest(5, TimeUnit.SECONDS)
        job.cancel()
        withTimeout(5_000) { spy.canceled.await() }
        job.join()
        // before: runCatching turned the cancel into Result.failure and the caller carried on
        assertEquals(null, result)
    }

    @Test fun nonSuccessIsAnHttpStatusException() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(404).setBody("nope"))
        try {
            Http.client.fetch(Request.Builder().url(server.url("/missing")).build()) { it }
            fail("expected HttpStatusException")
        } catch (e: HttpStatusException) {
            assertEquals(404, e.code)
            assertTrue(e.message.orEmpty().contains("GET /missing failed: HTTP 404"))
        }
    }

    @Test fun fetchParsesTheBody() = runBlocking {
        server.enqueue(MockResponse().setBody("42"))
        assertEquals(42, Http.client.fetch(Request.Builder().url(server.url("/n")).build()) { it.toInt() })
    }

    @Test fun runSuspendCatchingRethrowsCancellation() = runBlocking {
        try {
            runSuspendCatching<Unit> { throw CancellationException("stop") }
            fail("cancellation must propagate")
        } catch (e: CancellationException) {
            assertEquals("stop", e.message)
        }
    }

    @Test fun runSuspendCatchingWrapsOrdinaryFailures() = runBlocking {
        val r = runSuspendCatching<Unit> { throw IOException("down") }
        assertTrue(r.exceptionOrNull() is IOException)
        assertEquals(3, runSuspendCatching { 3 }.getOrThrow())
    }

    @Test fun runSuspendCatchingInACancelledCoroutineReportsTheCancellation() = runBlocking {
        val job = async {
            kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]!!.cancel()
            // the IOException a cancelled OkHttp call throws must not look like a server failure
            runSuspendCatching<Unit> { throw IOException("Canceled") }
        }
        job.join()
        assertTrue(job.isCancelled)
    }
}
