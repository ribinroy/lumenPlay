package com.ribin.lumenplay.core

import com.ribin.lumenplay.core.Fixtures.TOKEN
import com.ribin.lumenplay.core.jellyfin.JellyfinAuth
import com.ribin.lumenplay.core.jellyfin.QuickConnectApproval.Outcome
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetAddress

/** Approving another device's Quick Connect code (POST /QuickConnect/Authorize) against a MockWebServer. */
class JellyfinQuickConnectApproveTest {
    private lateinit var server: MockWebServer
    private val session get() = Fixtures.jellyfinSession(server.url("/").toString())
    private val auth = JellyfinAuth(Fixtures.IDENTITY)

    @Before fun setUp() { server = MockWebServer().apply { start() } }
    @After fun tearDown() { server.shutdown() }

    @Test fun approvesWithTheUsersTokenAndTheCleanedCode() = runTest {
        server.enqueue(MockResponse().setBody("true"))
        val r = auth.approveQuickConnect(session, " 482 913\n")
        assertEquals(Outcome.APPROVED, r.outcome)
        assertTrue(r.approved)
        assertNull(r.message)
        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/QuickConnect/Authorize", req.requestUrl!!.encodedPath)
        assertEquals("482913", req.requestUrl!!.queryParameter("code"))
        // the token's own user approves: no userId sent
        assertNull(req.requestUrl!!.queryParameter("userId"))
        assertTrue(req.getHeader("Authorization")!!.contains("Token=\"$TOKEN\""))
        assertTrue(req.getHeader("X-Emby-Authorization")!!.contains("Token=\"$TOKEN\""))
        assertEquals(1, server.requestCount)
    }

    @Test fun unknownOrExpiredCode() = runTest {
        server.enqueue(MockResponse().setResponseCode(404))
        val r = auth.approveQuickConnect(session, "000000")
        assertEquals(Outcome.UNKNOWN_CODE, r.outcome)
        assertEquals("That code isn't valid or has expired. Check it, or get a new one on the other device.", r.message)
        // a 200 that isn't `true` is not an approval either
        server.enqueue(MockResponse().setBody("false"))
        assertEquals(Outcome.UNKNOWN_CODE, auth.approveQuickConnect(session, "000000").outcome)
    }

    @Test fun quickConnectDisabledIsToldApartFromASignOut() = runTest {
        server.enqueue(MockResponse().setResponseCode(401).setBody("Quick connect is disabled"))
        server.enqueue(MockResponse().setBody("false")) // GET /QuickConnect/Enabled
        assertEquals(Outcome.DISABLED, auth.approveQuickConnect(session, "123456").outcome)
        server.takeRequest()
        assertEquals("/QuickConnect/Enabled", server.takeRequest().requestUrl!!.encodedPath)

        server.enqueue(MockResponse().setResponseCode(401))
        server.enqueue(MockResponse().setBody("true"))
        assertEquals(Outcome.SIGNED_OUT, auth.approveQuickConnect(session, "123456").outcome)
    }

    @Test fun forbiddenServerErrorAndEmpty() = runTest {
        server.enqueue(MockResponse().setResponseCode(403))
        assertEquals(Outcome.NOT_ALLOWED, auth.approveQuickConnect(session, "123456").outcome)
        server.enqueue(MockResponse().setResponseCode(500))
        val failed = auth.approveQuickConnect(session, "123456")
        assertEquals(Outcome.FAILED, failed.outcome)
        assertEquals(500, failed.status)
        assertTrue(failed.message!!.contains("(HTTP 500)"))
        val before = server.requestCount
        assertEquals(Outcome.EMPTY, auth.approveQuickConnect(session, "  - ").outcome)
        assertEquals("nothing sent for an empty code", before, server.requestCount)
    }

    @Test fun noAnswerIsANetworkError() = runTest {
        val url = server.url("/").toString()
        server.shutdown()
        val r = auth.approveQuickConnect(Fixtures.jellyfinSession(url), "123456")
        assertEquals(Outcome.NETWORK, r.outcome)
        assertEquals("Couldn't reach the Jellyfin server.", r.message)
    }

    @Test fun theTokenNeverFollowsARedirectToAnotherHost() = runTest {
        val other = MockWebServer().apply { start() }
        try {
            // the configured server is "localhost"; the redirect goes to 127.0.0.1 (another host)
            other.enqueue(MockResponse().setBody("true"))
            val elsewhere = other.url("/QuickConnect/Authorize?code=123456").newBuilder()
                .host(InetAddress.getByName("localhost").hostAddress).build()
            server.enqueue(MockResponse().setResponseCode(307).setHeader("Location", elsewhere.toString()))
            val local = server.url("/").newBuilder().host("localhost").build().toString()
            auth.approveQuickConnect(Fixtures.jellyfinSession(local), "123456")
            val hop = other.takeRequest()
            assertNull(hop.getHeader("Authorization"))
            assertNull(hop.getHeader("X-Emby-Token"))
            assertFalse(hop.getHeader("X-Emby-Authorization").orEmpty().contains(TOKEN))
        } finally {
            other.shutdown()
        }
    }
}
