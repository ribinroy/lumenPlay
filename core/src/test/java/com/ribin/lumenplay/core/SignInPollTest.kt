package com.ribin.lumenplay.core

import com.ribin.lumenplay.core.jellyfin.JellyfinAuth
import com.ribin.lumenplay.core.net.CodeExpiredException
import com.ribin.lumenplay.core.net.HttpStatusException
import com.ribin.lumenplay.core.net.SignInPoll
import com.ribin.lumenplay.core.plex.PlexAuth
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException

/** Sign-in polls ride out a Wi-Fi blip / server restart, and stop at once when the code is gone or refused. */
class SignInPollTest {
    private lateinit var server: MockWebServer
    private val base get() = server.url("/").toString().trimEnd('/')

    @Before fun setUp() { server = MockWebServer().apply { start() } }
    @After fun tearDown() { server.shutdown() }

    private fun pending() = MockResponse().setBody("""{"id":1,"code":"ABCD","authToken":null}""")
    private fun fail(code: Int) = MockResponse().setResponseCode(code)
    private fun drop() = MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)

    @Test fun verdicts() {
        assertEquals(SignInPoll.Verdict.TRANSIENT, SignInPoll.verdict(IOException("reset")))
        assertEquals(SignInPoll.Verdict.TRANSIENT, SignInPoll.verdict(HttpStatusException(503, "x")))
        assertEquals(SignInPoll.Verdict.TRANSIENT, SignInPoll.verdict(HttpStatusException(429, "x")))
        assertEquals(SignInPoll.Verdict.EXPIRED, SignInPoll.verdict(HttpStatusException(404, "x")))
        assertEquals(SignInPoll.Verdict.FATAL, SignInPoll.verdict(HttpStatusException(401, "x")))
        assertEquals(SignInPoll.Verdict.FATAL, SignInPoll.verdict(IllegalStateException("garbled")))
    }

    @Test fun plexRidesOutTransientFailures() = runTest {
        listOf(pending(), fail(503), drop(), fail(502), pending()).forEach(server::enqueue)
        server.enqueue(MockResponse().setBody("""{"id":1,"code":"ABCD","authToken":"tok"}"""))
        val t = PlexAuth(Fixtures.IDENTITY, plexTv = base).pollToken(1).getOrThrow()
        assertEquals("tok", t)
        assertEquals(6, server.requestCount)
    }

    @Test fun plexGivesUpAfterTooManyFailuresInARow() = runTest {
        repeat(SignInPoll.MAX_FAILURES + 1) { server.enqueue(fail(503)) }
        val r = PlexAuth(Fixtures.IDENTITY, plexTv = base).pollToken(1)
        assertTrue(r.exceptionOrNull() is HttpStatusException)
        assertEquals(SignInPoll.MAX_FAILURES + 1, server.requestCount)
    }

    @Test fun plexStopsAtOnceWhenThePinIsGoneOrRefused() = runTest {
        server.enqueue(fail(404))
        assertTrue(PlexAuth(Fixtures.IDENTITY, plexTv = base).pollToken(1).exceptionOrNull() is CodeExpiredException)
        assertEquals(1, server.requestCount)
        server.enqueue(fail(401))
        val r = PlexAuth(Fixtures.IDENTITY, plexTv = base).pollToken(1).exceptionOrNull()
        assertTrue(r is HttpStatusException && r.code == 401)
        assertEquals(2, server.requestCount)
    }

    @Test fun plexDeadlineIsAnExpiredCode() = runTest {
        server.enqueue(pending())
        assertTrue(PlexAuth(Fixtures.IDENTITY, plexTv = base).pollToken(1, timeoutMs = 0).exceptionOrNull() is CodeExpiredException)
    }

    @Test fun jellyfinRidesOutTransientFailuresThenSignsIn() = runTest {
        server.enqueue(MockResponse().setBody("""{"Authenticated":false}"""))
        server.enqueue(fail(500))
        server.enqueue(drop())
        server.enqueue(MockResponse().setBody("""{"Authenticated":true}"""))
        server.enqueue(MockResponse().setBody("""{"AccessToken":"tok","User":{"Id":"u1","Name":"Ann"}}"""))
        val s = JellyfinAuth(Fixtures.IDENTITY).poll(base, "sec").getOrThrow()
        assertEquals("tok", s.token)
        assertEquals("u1", s.userId)
    }

    @Test fun jellyfinUnknownCodeIsExpiredAndForbiddenIsFatal() = runTest {
        server.enqueue(fail(404))
        assertTrue(JellyfinAuth(Fixtures.IDENTITY).poll(base, "sec").exceptionOrNull() is CodeExpiredException)
        server.enqueue(fail(403))
        val r = JellyfinAuth(Fixtures.IDENTITY).poll(base, "sec").exceptionOrNull()
        assertTrue(r is HttpStatusException && r.code == 403)
        assertEquals(2, server.requestCount)
    }
}
