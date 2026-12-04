package com.ribin.lumenplay.core.identify

import com.ribin.lumenplay.core.model.ExternalIds
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.net.HttpStatusException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** The executor: plan → per-server calls → results, invalidation and re-read copies. */
class CrossServerMatchTest {
    private val plex = Server(ServerKind.PLEX, "p", "Plex box")
    private val jf = Server(ServerKind.JELLYFIN, "j", "Den")
    private val pCopy = MediaItem(plex, "p1", MediaType.MOVIE, "Indian Soldier Never On Holiday", year = 2012)
    private val jCopy = MediaItem(jf, "j1", MediaType.MOVIE, "Thupaki", year = 2012)
    private val ids = ExternalIds(imdb = "tt2349460", tmdb = "136835")

    /** Records what it was asked to do; answers from [found] / [fail]. */
    private class FakeService(
        override val server: Server,
        val admin: Boolean = true,
        val found: List<MatchCandidate> = emptyList(),
        val fail: Throwable? = null,
    ) : MatchService {
        val calls = mutableListOf<String>()
        override suspend fun canEdit() = admin
        override suspend fun search(target: MediaItem, query: MatchQuery): Result<List<MatchCandidate>> {
            calls += "search ${target.id} ${query.ids.imdb ?: query.title}"
            return fail?.let { Result.failure(it) } ?: Result.success(found)
        }
        override suspend fun apply(target: MediaItem, candidate: MatchCandidate) = done("apply ${target.id} ${candidate.ref}")
        override suspend fun refresh(target: MediaItem) = done("refresh ${target.id}")
        override suspend fun unmatch(target: MediaItem) = done("unmatch ${target.id}")
        override fun invalidate(target: MediaItem) { calls += "invalidate ${target.id}" }
        override suspend fun reload(target: MediaItem) = Result.success(target.copy(title = "Thuppakki", ids = ExternalIds(imdb = "tt2349460")))
        private fun done(call: String): Result<Unit> { calls += call; return fail?.let { Result.failure(it) } ?: Result.success(Unit) }
    }

    private fun cand(server: Server, ref: String, ids: ExternalIds = ExternalIds()) = MatchCandidate(server, "Thuppakki", 2012, ids = ids, source = "x", ref = ref)

    @Test fun identifyOnBothServersMapsTheChoiceByIds() = runTest {
        val p = FakeService(plex, found = listOf(cand(plex, "plex://movie/other", ExternalIds(imdb = "tt0000001")), cand(plex, "plex://movie/a")))
        val j = FakeService(jf)
        val m = CrossServerMatch(listOf(p, j).associateBy { it.server }::get)
        val targets = listOf(pCopy, jCopy)
        val editable = m.editable(targets.map { it.server })
        assertEquals(setOf(plex, jf), editable)

        val out = m.run(MatchAction.IDENTIFY, targets, editable, cand(jf, "jf-result", ids))
        assertEquals("Plex ✓ · Jellyfin ✓", out.summary)
        assertTrue(out.allOk)
        // Plex looked the ids up and skipped the hit whose ids conflict
        assertEquals(listOf("search p1 tt2349460", "apply p1 plex://movie/a", "invalidate p1"), p.calls)
        assertEquals(listOf("apply j1 jf-result", "invalidate j1"), j.calls)
        assertEquals(listOf("Thuppakki", "Thuppakki"), out.refreshed.map { it.title })
    }

    @Test fun oneServerFailingDoesNotStopTheOther() = runTest {
        val p = FakeService(plex, fail = HttpStatusException(401, "no"))
        val j = FakeService(jf, admin = false)
        val m = CrossServerMatch(listOf(p, j).associateBy { it.server }::get)
        val out = m.run(MatchAction.REFRESH, listOf(pCopy, jCopy), setOf(plex))
        assertEquals("Plex ✗ · Jellyfin ✗", out.summary)
        assertEquals("Only the Plex server's owner can change matches.", out.results[0].error)
        assertEquals("Your Jellyfin user isn't an administrator.", out.results[1].error)
        assertTrue(j.calls.isEmpty()) // nothing sent to a server the user can't edit
        assertTrue(out.refreshed.isEmpty())
    }

    @Test fun lookupWithoutAMatchingIdIsAPerServerFailure() = runTest {
        val p = FakeService(plex, found = listOf(cand(plex, "plex://movie/other", ExternalIds(imdb = "tt0000001"))))
        val j = FakeService(jf)
        val m = CrossServerMatch(listOf(p, j).associateBy { it.server }::get)
        val out = m.run(MatchAction.IDENTIFY, listOf(pCopy, jCopy), setOf(plex, jf), cand(jf, "jf-result", ids))
        assertEquals("Plex ✗ · Jellyfin ✓", out.summary)
        assertEquals("Plex couldn't find this title by its id.", out.results[0].error)
        assertFalse(p.calls.any { it.startsWith("apply") })
    }

    @Test fun unreachableServerReadsClearly() = runTest {
        val j = FakeService(jf, fail = IOException("timeout"))
        val out = CrossServerMatch(mapOf(jf to j)::get).run(MatchAction.UNMATCH, listOf(jCopy), setOf(jf))
        assertEquals("Couldn't reach Jellyfin.", out.results.single().error)
    }

    @Test fun searchAsksTheLeadServer() = runTest {
        val p = FakeService(plex)
        val j = FakeService(jf, found = listOf(cand(jf, "r", ids)))
        val m = CrossServerMatch(listOf(p, j).associateBy { it.server }::get)
        val got = m.search(listOf(pCopy, jCopy), setOf(plex, jf), MatchQuery("Thuppakki", 2012)).getOrThrow()
        assertEquals(listOf("r"), got.map { it.ref })
        assertTrue(p.calls.isEmpty())
        assertTrue(m.search(listOf(pCopy), emptySet(), MatchQuery("x")).isFailure)
    }
}
