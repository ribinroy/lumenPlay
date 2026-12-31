package com.ribin.lumenplay.data

import com.ribin.lumenplay.core.kv.InMemoryKeyValueStore
import com.ribin.lumenplay.core.library.HomeRowKeys
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.RequestState
import com.ribin.lumenplay.core.requests.MyRequest
import com.ribin.lumenplay.core.requests.RequestAuth
import com.ribin.lumenplay.core.requests.RequestBackend
import com.ribin.lumenplay.core.requests.RequestConnection
import com.ribin.lumenplay.core.requests.RequestException
import com.ribin.lumenplay.core.requests.RequestMediaServer
import com.ribin.lumenplay.core.requests.RequestQuotas
import com.ribin.lumenplay.core.requests.RequestRef
import com.ribin.lumenplay.core.requests.RequestRules
import com.ribin.lumenplay.core.requests.RequestServerInfo
import com.ribin.lumenplay.core.requests.RequestStore
import com.ribin.lumenplay.core.requests.RequestTitle
import com.ribin.lumenplay.core.requests.RequestUser
import com.ribin.lumenplay.core.requests.Requests
import com.ribin.lumenplay.core.security.Secrets
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RequestsHubTest {
    private object PlainSecrets : Secrets {
        override fun isEncrypted(value: String) = true
        override fun encrypt(plain: String) = plain
        override fun decrypt(stored: String) = stored
    }

    private val scope = CoroutineScope(Dispatchers.Default)
    @After fun stop() = scope.cancel()

    private val item = MediaItem(Requests.SERVER, "movie:603", MediaType.MOVIE, "Night Signal")
    private val title = RequestTitle(item, RequestRef(MediaType.MOVIE, 603), RequestState.NONE)

    /** Answers a request only when [gate] opens. */
    private inner class Fake : RequestBackend {
        val gate = CompletableDeferred<Result<Unit>>()
        var sent = 0
        var refuse: RequestException? = null
        override val connection = RequestConnection(RequestServerInfo("http://nas:5055", "R", "3", RequestMediaServer.PLEX), RequestUser(7, "A", 32), RequestAuth.Session("c"))
        override suspend fun search(query: String) = refuse?.let { Result.failure(it) } ?: Result.success(listOf(item))
        override suspend fun trending() = Result.success(listOf(item))
        override suspend fun details(ref: RequestRef) = Result.success(title)
        override suspend fun mine() = Result.success(listOf(1, 2).map { MyRequest(it, item, RequestState.REQUESTED, it == 2, emptyList(), true) })
        override suspend fun quotas() = Result.success(RequestQuotas())
        override suspend fun request(title: RequestTitle, seasons: List<Int>, is4k: Boolean): Result<Unit> { sent++; return gate.await() }
        override suspend fun cancel(requestId: Int) = Result.success(Unit)
        override suspend fun refreshed() = Result.success(connection)
        override suspend fun signOut() = Unit
    }

    private fun hub(backend: RequestBackend?) = RequestsHub(RequestStore(InMemoryKeyValueStore(), PlainSecrets), scope).also { if (backend != null) it.useDemo(backend) }

    @Test fun nothingConnectedAsksNothing() = runBlocking {
        val hub = hub(null)
        hub.awaitLoaded()
        assertFalse(hub.connected)
        assertTrue(hub.search("x").isFailure)
        assertNull(hub.row(HomeRowKeys.REQUESTS_TRENDING).getOrNull())
    }

    @Test fun aSecondPressWhileTheFirstIsOnItsWaySendsNothing() = runBlocking {
        val fake = Fake()
        val hub = hub(fake)
        hub.connection.first { it != null }
        val first = async(Dispatchers.Default) { hub.request(title, emptyList(), false) }
        while (fake.sent == 0) yield()
        assertNull(hub.request(title, emptyList(), false))
        assertNull(hub.request(title, emptyList(), true))
        fake.gate.complete(Result.success(Unit))
        assertTrue(first.await()!!.isSuccess)
        assertEquals(1, fake.sent)
    }

    @Test fun aRefusedSignInIsRememberedUntilACallWorks() = runBlocking {
        val fake = Fake()
        val hub = hub(fake)
        hub.connection.first { it != null }
        fake.refuse = RequestException(401, RequestRules.SIGNED_OUT)
        hub.search("x")
        assertTrue(hub.signedOut.value)
        fake.refuse = null
        hub.search("x")
        assertFalse(hub.signedOut.value)
    }

    @Test fun myRequestsRowShowsATitleOnce() = runBlocking {
        val hub = hub(Fake())
        hub.connection.first { it != null }
        assertEquals(listOf("movie:603"), hub.row(HomeRowKeys.REQUESTS_MINE).getOrThrow().map { it.id })
    }
}
