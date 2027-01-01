package com.ribin.lumenplay.core.delete

import com.ribin.lumenplay.core.Fixtures
import com.ribin.lumenplay.core.Fixtures.TOKEN
import com.ribin.lumenplay.core.model.JellyfinSession
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The Delete endpoints of each server, against a mock server: method, path, token, permission probes, errors. */
class DeleteServicesHttpTest {
    private lateinit var server: MockWebServer
    private lateinit var base: String

    @Before fun setUp() {
        server = MockWebServer().apply { start() }
        base = server.url("/").toString()
    }

    @After fun tearDown() { server.shutdown() }

    private fun plex() = PlexDeleteService(Fixtures.IDENTITY, Fixtures.plexSession(base))
    private fun jellyfin(kind: ServerKind = ServerKind.JELLYFIN) =
        JellyfinDeleteService(Fixtures.IDENTITY, JellyfinSession(Server(kind, "srv", kind.name), base, TOKEN, "user-1"))

    private fun ok(body: String = "") = MockResponse().setBody(body)
    private fun status(code: Int) = MockResponse().setResponseCode(code)

    private fun RecordedRequest.assertTokenInHeaderOnly() {
        assertFalse("token leaked into $path", path!!.contains(TOKEN))
        assertTrue(getHeader("X-Plex-Token") == TOKEN || getHeader("X-Emby-Token") == TOKEN)
    }

    // ---- Plex ------------------------------------------------------------------------------

    @Test fun plexDeletesEachLevelByRatingKey() = runTest {
        repeat(4) { server.enqueue(ok()) }
        val svc = plex()
        listOf(MediaType.MOVIE, MediaType.SERIES, MediaType.SEASON, MediaType.EPISODE).forEachIndexed { i, t ->
            assertTrue(svc.delete(MediaItem(Fixtures.PLEX, "${70 + i}", t, "X")).isSuccess)
            val r = server.takeRequest()
            assertEquals("DELETE", r.method)
            assertEquals("/library/metadata/${70 + i}", r.requestUrl!!.encodedPath)
            r.assertTokenInHeaderOnly()
        }
    }

    @Test fun plexAccessNeedsAdminAndAllowMediaDeletion() = runTest {
        server.enqueue(ok("""{"MediaContainer":{"Setting":[{"id":"allowMediaDeletion","type":"bool","value":true}]}}"""))
        val svc = plex()
        assertEquals(DeleteAccess.Everywhere, svc.access())
        assertEquals(DeleteAccess.Everywhere, svc.access()) // remembered: one request
        assertEquals(1, server.requestCount)
        val r = server.takeRequest()
        assertEquals("GET", r.method)
        assertEquals("/:/prefs", r.requestUrl!!.encodedPath)
        r.assertTokenInHeaderOnly()

        server.enqueue(ok("""{"MediaContainer":{"Setting":[{"id":"allowMediaDeletion","value":false}]}}"""))
        assertEquals(DeleteAccess.Denied(DeleteReason.DELETION_OFF), plex().access())
    }

    @Test fun plexSharedUserIsNotAdmin() = runTest {
        server.enqueue(status(401))
        assertEquals(DeleteAccess.Denied(DeleteReason.NOT_ADMIN), plex().access())
    }

    @Test fun plexUnreachableIsAskedAgain() = runTest {
        server.enqueue(status(503))
        server.enqueue(ok("""{"MediaContainer":{"Setting":[{"id":"allowMediaDeletion","value":"1"}]}}"""))
        val svc = plex()
        assertEquals(DeleteAccess.Denied(DeleteReason.UNREACHABLE), svc.access())
        assertEquals(DeleteAccess.Everywhere, svc.access())
    }

    @Test fun plexRefusalIsNotAllowed() = runTest {
        server.enqueue(status(403))
        val r = plex().delete(MediaItem(Fixtures.PLEX, "9", MediaType.MOVIE, "X"))
        assertTrue(DeleteErrors.message(r.exceptionOrNull()!!, Fixtures.PLEX).startsWith("Not allowed"))
    }

    // ---- Jellyfin / Emby -------------------------------------------------------------------

    @Test fun jellyfinDeletesItems() = runTest {
        server.enqueue(MockResponse().setResponseCode(204))
        val svc = jellyfin()
        assertTrue(svc.delete(MediaItem(svc.server, "ep-9", MediaType.EPISODE, "X")).isSuccess)
        val r = server.takeRequest()
        assertEquals("DELETE", r.method)
        assertEquals("/Items/ep-9", r.requestUrl!!.encodedPath)
        r.assertTokenInHeaderOnly()
    }

    @Test fun embyUsesTheSameEndpoint() = runTest {
        server.enqueue(MockResponse().setResponseCode(204))
        val svc = jellyfin(ServerKind.EMBY)
        assertTrue(svc.delete(MediaItem(svc.server, "show-1", MediaType.SERIES, "X")).isSuccess)
        assertEquals("/Items/show-1", server.takeRequest().requestUrl!!.encodedPath)
    }

    @Test fun jellyfinAccessReadsThePolicy() = runTest {
        server.enqueue(ok("""{"Id":"user-1","Policy":{"IsAdministrator":true,"EnableContentDeletion":false,"EnableContentDeletionFromFolders":["lib-a"]}}"""))
        val svc = jellyfin()
        assertEquals(DeleteAccess.Folders(setOf("liba")), svc.access())
        val r = server.takeRequest()
        assertEquals("/Users/user-1", r.requestUrl!!.encodedPath)
        r.assertTokenInHeaderOnly()
    }

    @Test fun jellyfinNonAdminWithDeletionIsDenied() = runTest {
        server.enqueue(ok("""{"Policy":{"IsAdministrator":false,"EnableContentDeletion":true}}"""))
        assertEquals(DeleteAccess.Denied(DeleteReason.NOT_ADMIN), jellyfin().access())
    }

    @Test fun jellyfinLibraryIdsAreTheAncestors() = runTest {
        server.enqueue(ok("""[{"Id":"season-1","Type":"Season"},{"Id":"lib-a","Type":"CollectionFolder"},{"Id":"root"}]"""))
        val svc = jellyfin()
        assertEquals(listOf("season-1", "lib-a", "root"), svc.libraryIds(MediaItem(svc.server, "ep", MediaType.EPISODE, "X")).getOrThrow())
        val r = server.takeRequest()
        assertEquals("/Items/ep/Ancestors", r.requestUrl!!.encodedPath)
        assertEquals("user-1", r.requestUrl!!.queryParameter("userId"))
    }

    @Test fun jellyfinUnauthorizedIsNotAllowed() = runTest {
        server.enqueue(status(401))
        val svc = jellyfin()
        val r = svc.delete(MediaItem(svc.server, "m", MediaType.MOVIE, "X"))
        assertEquals("Not allowed: Jellyfin refused to delete it.", DeleteErrors.message(r.exceptionOrNull()!!, svc.server))
    }

    // ---- across servers --------------------------------------------------------------------

    @Test fun crossServerDeletesOnlyTickedDeletableCopies() = runTest {
        // Jellyfin: limited to lib-a; the movie lives in lib-b → not deletable, no DELETE sent
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.requestUrl!!.encodedPath) {
                "/:/prefs" -> ok("""{"MediaContainer":{"Setting":[{"id":"allowMediaDeletion","value":true}]}}""")
                "/Users/user-1" -> ok("""{"Policy":{"IsAdministrator":true,"EnableContentDeletionFromFolders":["lib-a"]}}""")
                "/Items/jm/Ancestors" -> ok("""[{"Id":"lib-b"}]""")
                "/library/metadata/pm" -> if (request.method == "DELETE") ok() else status(405)
                else -> status(404)
            }
        }
        val p = plex()
        val j = jellyfin()
        val engine = CrossServerDelete { s -> listOf(p, j).firstOrNull { it.server == s } }
        val pm = MediaItem(p.server, "pm", MediaType.MOVIE, "Dune")
        val jm = MediaItem(j.server, "jm", MediaType.MOVIE, "Dune")
        val copies = engine.check(listOf(DeleteCopy(pm), DeleteCopy(jm)))
        assertEquals(listOf(null, DeleteReason.FOLDER), copies.map { it.reason })

        assertTrue(engine.run(copies, emptySet()).results.isEmpty()) // nothing pre-ticked → nothing sent
        val out = engine.run(copies, setOf(pm.key, jm.key))
        assertEquals("Plex ✓ · Jellyfin ✗", out.summary)
        assertEquals(listOf(pm), out.deleted)
        val deletes = (0 until server.requestCount).map { server.takeRequest() }.filter { it.method == "DELETE" }
        assertEquals(listOf("/library/metadata/pm"), deletes.map { it.requestUrl!!.encodedPath })
    }
}
