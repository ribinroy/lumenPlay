package com.ribin.lumenplay.data

import com.ribin.lumenplay.core.kids.KidsBlockedException
import com.ribin.lumenplay.core.kids.KidsCopy
import com.ribin.lumenplay.core.kids.KidsFilter
import com.ribin.lumenplay.core.kv.InMemoryKeyValueStore
import com.ribin.lumenplay.core.profiles.Profile
import com.ribin.lumenplay.core.store.KidsConfig
import com.ribin.lumenplay.core.store.KidsState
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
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
        val calls = mutableListOf<String>()
        /** Runs while a search is on its way. */
        var during: () -> Unit = {}
        override suspend fun search(query: String): Result<List<MediaItem>> { calls += "search"; during(); return refuse?.let { Result.failure(it) } ?: Result.success(listOf(item)) }
        override suspend fun trending(): Result<List<MediaItem>> { calls += "trending"; return Result.success(listOf(item)) }
        override suspend fun details(ref: RequestRef): Result<RequestTitle> { calls += "details"; return Result.success(title) }
        override suspend fun mine(): Result<List<MyRequest>> { calls += "mine"; return Result.success(listOf(1, 2).map { MyRequest(it, item, RequestState.REQUESTED, it == 2, emptyList(), true) }) }
        override suspend fun quotas(): Result<RequestQuotas> { calls += "quotas"; return Result.success(RequestQuotas()) }
        override suspend fun request(title: RequestTitle, seasons: List<Int>, is4k: Boolean): Result<Unit> { sent++; return gate.await() }
        override suspend fun cancel(requestId: Int): Result<Unit> { calls += "cancel"; return Result.success(Unit) }
        override suspend fun refreshed(): Result<RequestConnection> { calls += "refreshed"; return Result.success(connection) }
        override suspend fun signOut() = Unit
    }

    private val kids = MutableStateFlow<KidsState?>(KidsState())
    private val kidsOn = KidsState(KidsConfig(KidsFilter(12, showUnrated = true), "pin", baseId = "p:anna"), active = true)

    private fun hub(backend: RequestBackend?) = RequestsHub(RequestStore(InMemoryKeyValueStore(), PlainSecrets), scope, kids).also { if (backend != null) it.useDemo(backend) }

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

    // ---- Kids

    /** Everything a screen can ask: search row, Home rows, title page, My requests, request, cancel. */
    private suspend fun everything(hub: RequestsHub): List<Result<*>?> = listOf(
        hub.search("x"), hub.row(HomeRowKeys.REQUESTS_TRENDING), hub.row(HomeRowKeys.REQUESTS_MINE), hub.details(title.ref),
        hub.mine(), hub.quotas(), hub.request(title, emptyList(), false), hub.cancel(1),
    )

    @Test fun kidsGetsNothingAndSendsNothing() = runBlocking {
        val fake = Fake()
        val hub = hub(fake)
        hub.connection.first { it != null }
        kids.value = kidsOn
        assertFalse(hub.connected)
        assertNull(hub.name)
        withTimeout(5_000) { hub.connection.first { it == null } }
        everything(hub).forEach { r ->
            assertTrue(r!!.exceptionOrNull() is KidsBlockedException)
            assertEquals(KidsCopy.BLOCKED, RequestsHub.errorText(r.exceptionOrNull()))
        }
        hub.refresh()
        assertEquals(emptyList<String>(), fake.calls)
        assertEquals(0, fake.sent)
        // Settings still has it, and leaving Kids brings it back
        assertEquals(fake.connection, hub.stored.value)
        kids.value = kidsOn.copy(active = false)
        assertTrue(hub.connected)
        withTimeout(5_000) { hub.connection.first { it == fake.connection } }
        assertTrue(hub.search("x").isSuccess)
    }

    @Test fun untilTheKidsSetupIsReadNothingIsSent() = runBlocking {
        kids.value = null
        val fake = Fake()
        val hub = hub(fake)
        hub.stored.first { it != null }
        assertFalse(hub.connected)
        assertNull(hub.connection.value)
        assertNull(withTimeoutOrNull(200) { hub.cancel(1) })
        val waiting = async(Dispatchers.Default) { everything(hub) }
        assertNull(withTimeoutOrNull(200) { waiting.join() })
        kids.value = kidsOn
        assertTrue(waiting.await().all { it!!.exceptionOrNull() is KidsBlockedException })
        assertEquals(emptyList<String>(), fake.calls)
        assertEquals(0, fake.sent)
    }

    @Test fun anAnswerThatArrivesInKidsIsDropped() = runBlocking {
        val fake = Fake()
        val hub = hub(fake)
        hub.connection.first { it != null }
        fake.during = { kids.value = kidsOn }
        assertTrue(hub.search("x").exceptionOrNull() is KidsBlockedException)
    }

    /** The TV's and the phone's request pages (RequestsGate), from a card, the back stack or a restored state. */
    @Test fun requestPagesShowOnlyOnceKidsIsKnownToBeOff() {
        assertEquals(RequestAccess.WAIT, RequestsHub.access(null))
        assertEquals(RequestAccess.BLOCKED, RequestsHub.access(kidsOn))
        assertEquals(RequestAccess.OPEN, RequestsHub.access(kidsOn.copy(active = false)))
        assertEquals(RequestAccess.OPEN, RequestsHub.access(KidsState()))
    }

    /** Settings in Kids shows (and can remove) the connection of the profile Kids was set up from. */
    @Test fun kidsKeepsTheConnectionOfItsProfile() = runBlocking {
        val profile = MutableStateFlow("p:anna")
        val store = RequestStore(InMemoryKeyValueStore(), PlainSecrets, profile) { if (it == Profile.KIDS) "p:anna" else it }
        val hub = RequestsHub(store, scope, kids)
        val c = Fake().connection
        hub.connect(c)
        kids.value = kidsOn; profile.value = Profile.KIDS
        assertEquals(c, store.connection.first())
        assertEquals(c, hub.stored.value)
        assertFalse(hub.connected)
        profile.value = "p:ben"
        assertNull(store.connection.first())
        profile.value = "p:anna"; kids.value = kidsOn.copy(active = false)
        assertEquals(c, withTimeout(5_000) { hub.connection.first { it != null } })
    }

    @Test fun aForgottenPinSignsEveryProfileOut() = runBlocking {
        val profile = MutableStateFlow(Profile.OWNER)
        val store = RequestStore(InMemoryKeyValueStore(), PlainSecrets, profile) { if (it == Profile.KIDS) "p:anna" else it }
        store.save(Fake().connection)
        profile.value = "p:anna"
        store.save(Fake().connection)
        profile.value = Profile.KIDS; kids.value = kidsOn
        val hub = RequestsHub(store, scope, kids)
        hub.useDemo(Fake())
        hub.forgetAll(listOf(Profile.OWNER, "p:anna"))
        for (id in listOf(Profile.OWNER, "p:anna", Profile.KIDS)) { profile.value = id; assertNull(store.connection.first()) }
        assertNull(withTimeout(5_000) { hub.stored.first { it == null } })
    }
}
