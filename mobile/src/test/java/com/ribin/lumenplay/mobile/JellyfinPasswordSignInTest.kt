package com.ribin.lumenplay.mobile

import com.ribin.lumenplay.core.ClientIdentity
import com.ribin.lumenplay.core.emby.EmbyAuth
import com.ribin.lumenplay.core.jellyfin.JellyfinAuth
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.mobile.signin.CodeState
import com.ribin.lumenplay.mobile.signin.JellyfinBackend
import com.ribin.lumenplay.mobile.signin.JellyfinSignIn
import com.ribin.lumenplay.mobile.signin.PasswordErrors
import com.ribin.lumenplay.mobile.signin.PasswordState
import com.ribin.lumenplay.mobile.signin.ServerChoice
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JellyfinPasswordSignInTest {
    private val info = Server(ServerKind.JELLYFIN, "srv1", "Home")

    private class Fake(private val info: Server) : JellyfinBackend {
        var pollCancelled = false
        var polling = false
        var passwordResult: Result<JellyfinAuth.Session> = Result.success(JellyfinAuth.Session("tok", "u1", "ribin"))
        val saved = mutableListOf<Pair<String, JellyfinAuth.Session>>()
        var passwordCalls = mutableListOf<Triple<String, String, String>>()

        override suspend fun publicInfo(url: String) = Result.success(info)
        override suspend fun quickConnectEnabled(url: String) = true
        override suspend fun initiate(url: String) = Result.success(JellyfinAuth.QuickConnect("secret", "123456"))
        override suspend fun poll(url: String, secret: String, timeoutMs: Long): Result<JellyfinAuth.Session> {
            polling = true
            try { awaitCancellation() } finally { pollCancelled = true; polling = false }
        }
        override suspend fun passwordSignIn(url: String, user: String, password: String): Result<JellyfinAuth.Session> {
            passwordCalls += Triple(url, user, password)
            return passwordResult
        }
        override suspend fun discover() = emptyList<ServerChoice>()
        override suspend fun save(url: String, info: Server, s: JellyfinAuth.Session): String { saved += url to s; return "Home · progress syncs" }
    }

    @Test fun passwordSuccessStopsQuickConnectPollingAndSavesLikeQuickConnect() {
        val scope = TestScope()
        val fake = Fake(info)
        val flow = JellyfinSignIn(fake, scope)
        flow.start("192.168.0.20")
        scope.runCurrent()
        assertTrue(flow.state.value is CodeState.Code)
        assertTrue(fake.polling)

        flow.signInWithPassword("192.168.0.20", " ribin ", "pw")
        scope.advanceUntilIdle()

        assertTrue(fake.pollCancelled)
        assertEquals(listOf(Triple("http://192.168.0.20:8096", "ribin", "pw")), fake.passwordCalls)
        assertEquals("http://192.168.0.20:8096", fake.saved.single().first)
        assertEquals("tok", fake.saved.single().second.token)
        assertEquals(CodeState.Success(info, "Home · progress syncs"), flow.state.value)
        assertEquals(PasswordState.Idle, flow.password.value)
    }

    @Test fun wrongPasswordKeepsTheCodeAndThePolling() {
        val scope = TestScope()
        val fake = Fake(info).apply { passwordResult = Result.failure(IllegalStateException("Emby didn't accept that user name or password.")) }
        val flow = JellyfinSignIn(fake, scope)
        flow.start("192.168.0.20")
        scope.runCurrent()

        flow.signInWithPassword("192.168.0.20", "ribin", "nope")
        scope.runCurrent()

        assertEquals(PasswordState.Error(PasswordErrors.WRONG), flow.password.value)
        assertTrue(flow.state.value is CodeState.Code)
        assertTrue(fake.polling)
        assertFalse(fake.pollCancelled)
        assertTrue(fake.saved.isEmpty())
        flow.cancel()
        scope.advanceUntilIdle()
    }

    @Test fun passwordWithoutQuickConnectWorksToo() {
        val scope = TestScope()
        val fake = Fake(info)
        val flow = JellyfinSignIn(fake, scope)
        flow.signInWithPassword("https://jf.example.com", "ribin", "pw")
        scope.advanceUntilIdle()
        assertEquals("https://jf.example.com", fake.saved.single().first)
        assertTrue(flow.state.value is CodeState.Success)
    }

    @Test fun formIsCheckedBeforeAnyRequest() {
        val scope = TestScope()
        val fake = Fake(info)
        val flow = JellyfinSignIn(fake, scope)
        flow.signInWithPassword("not an address", "ribin", "pw")
        assertTrue(flow.password.value is PasswordState.Error)
        flow.signInWithPassword("192.168.0.20", "  ", "pw")
        assertEquals(PasswordState.Error("Enter your Jellyfin user name."), flow.password.value)
        scope.advanceUntilIdle()
        assertTrue(fake.passwordCalls.isEmpty())
    }
}

/** The error text, checked against what :core's AuthenticateByName call really fails with. */
class PasswordErrorsTest {
    private fun signInAgainst(response: MockResponse): Throwable = MockWebServer().use { server ->
        server.enqueue(response)
        server.start()
        runBlocking {
            EmbyAuth(ClientIdentity("dev", "1"), OkHttpClient()).signIn(server.url("/").toString(), "ribin", "pw").exceptionOrNull()!!
        }
    }

    @Test fun unauthorizedIsWrongUserNameOrPassword() {
        val e = signInAgainst(MockResponse().setResponseCode(401))
        assertEquals(PasswordErrors.WRONG, PasswordErrors.message(e, "Jellyfin"))
        assertEquals(PasswordErrors.WRONG, PasswordErrors.message(e, "Emby"))
    }

    @Test fun otherHttpFailuresNameTheServerAndStatus() {
        val e = signInAgainst(MockResponse().setResponseCode(500))
        assertEquals("Jellyfin sign-in failed (HTTP 500).", PasswordErrors.message(e, "Jellyfin"))
    }

    @Test fun anythingElseIsGeneric() =
        assertEquals("Jellyfin sign-in failed. Try again.", PasswordErrors.message(java.io.IOException("timeout"), "Jellyfin"))
}
