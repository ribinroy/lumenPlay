package com.ribin.lumenplay.core

import com.ribin.lumenplay.core.jellyfin.JellyfinAuth
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Jellyfin user name + password sign-in (POST /Users/AuthenticateByName) against a MockWebServer. */
class JellyfinPasswordSignInTest {
    private lateinit var server: MockWebServer
    private val base get() = server.url("/").toString()

    @Before fun setUp() { server = MockWebServer().apply { start() } }
    @After fun tearDown() { server.shutdown() }

    @Test fun requestBodyAndHeaders() = runTest {
        server.enqueue(MockResponse().setBody("""{"AccessToken":"tok","User":{"Id":"u1","Name":"Anna"}}"""))
        JellyfinAuth(Fixtures.IDENTITY).signIn(base, "anna", "p\"w d").getOrThrow()
        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/Users/AuthenticateByName", req.requestUrl!!.encodedPath)
        assertTrue(req.getHeader("Content-Type")!!.startsWith("application/json"))
        assertEquals("application/json", req.getHeader("Accept"))
        val auth = req.getHeader("X-Emby-Authorization")!!
        assertTrue(auth.contains("DeviceId=\"lumenplay-test-device\""))
        assertFalse(auth.contains("Token="))
        val body = Json.parseToJsonElement(req.body.readUtf8()).jsonObject
        assertEquals("anna", body["Username"]!!.jsonPrimitive.content)
        assertEquals("p\"w d", body["Pw"]!!.jsonPrimitive.content)
        // the password never goes into the URL
        assertFalse(req.path!!.contains("p%22w"))
    }

    @Test fun successParse() = runTest {
        server.enqueue(MockResponse().setBody("""{"AccessToken":"tok-9","ServerId":"srv","User":{"Id":"u9","Name":"Ben"}}"""))
        val s = JellyfinAuth(Fixtures.IDENTITY).signIn(base, "ben", "secret").getOrThrow()
        assertEquals("tok-9", s.token)
        assertEquals("u9", s.userId)
        assertEquals("Ben", s.userName)
        // a session never prints its token
        assertFalse(s.toString().contains("tok-9"))
    }

    @Test fun unauthorizedIsWrongCredentials() = runTest {
        server.enqueue(MockResponse().setResponseCode(401))
        val r = JellyfinAuth(Fixtures.IDENTITY).signIn(base, "ben", "nope")
        assertTrue(r.isFailure)
        assertEquals("Wrong user name or password.", r.exceptionOrNull()!!.message)
        assertEquals(JellyfinAuth.WRONG_CREDENTIALS, r.exceptionOrNull()!!.message)
    }

    @Test fun otherHttpErrorAndBadAnswer() = runTest {
        server.enqueue(MockResponse().setResponseCode(500))
        assertEquals("Jellyfin sign-in failed (HTTP 500).", JellyfinAuth(Fixtures.IDENTITY).signIn(base, "a", "b").exceptionOrNull()!!.message)
        server.enqueue(MockResponse().setBody("""{"User":{"Id":"u1"}}"""))
        assertEquals("Jellyfin sign-in: unexpected answer.", JellyfinAuth(Fixtures.IDENTITY).signIn(base, "a", "b").exceptionOrNull()!!.message)
    }

    @Test fun errorsNeverContainThePassword() = runTest {
        server.enqueue(MockResponse().setResponseCode(401))
        val r = JellyfinAuth(Fixtures.IDENTITY).signIn(base, "a", "hunter2")
        assertFalse(r.exceptionOrNull()!!.toString().contains("hunter2"))
    }
}
