package com.ribin.lumenplay.core.player

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The player's open / seek / background rules, driven the way PlayerViewModel drives them:
 * resolve on the "server" (a suspension the test answers), re-check, honour a seek made
 * meanwhile, then open the engine.
 */
class PlaybackSessionTest {
    private class FakeEngine(val id: Int) {
        val opens = mutableListOf<Long>()
        var released = false
    }

    /** One server call per resolve; the test answers them. [ignoresCancel]: like a blocking HTTP call. */
    private class FakeServer {
        val calls = mutableListOf<Pair<Long, CompletableDeferred<Unit>>>()
        var ignoresCancel = false
        suspend fun resolve(posMs: Long) {
            val d = CompletableDeferred<Unit>()
            calls += posMs to d
            if (ignoresCancel) withContext(NonCancellable) { d.await() } else d.await()
        }
        fun answer(i: Int = calls.lastIndex) = calls[i].second.complete(Unit)
    }

    private val engines = mutableListOf<FakeEngine>()
    private val server = FakeServer()

    // Unconfined: launches run inline up to their first suspension, and answering a server
    // call resumes the open inline — like the main thread, one step at a time
    private val session = PlaybackSession(
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        createEngine = { FakeEngine(engines.size).also { engines += it } },
        releaseEngine = { it.released = true },
    )

    /** PlayerViewModel.startAttempt's shape. [restart]: the stream starts at a server-side offset. */
    private fun open(posMs: Long, restart: Boolean = false) = session.open(posMs) {
        var at = target()
        while (true) {
            server.resolve(at)
            if (!stillWanted(at)) return@open
            val seek = seekSince(at)
            if (seek != null) {
                at = seek
                if (restart) continue
            }
            obtainEngine().opens += at
            return@open
        }
    }

    /** The player's seek: defer while no stream is open or one is opening. */
    private fun seek(t: Long, hasStream: Boolean = true): Boolean {
        if (!session.shouldDefer(hasStream)) return false
        session.deferSeek(t)
        return true
    }

    private fun playing(atMs: Long) {
        open(atMs)
        server.answer()
    }

    @Test fun `a seek during the restore lands at the seek target`() {
        playing(0L)
        // backgrounded at 1:28:10, back, and the user seeks to 55:56 while the restore resolves
        session.stop { 5_290_000L }
        session.releaseEngine()
        val at = session.start()
        assertEquals(5_290_000L, at)
        open(at!!)
        assertTrue(seek(3_356_000L))
        assertEquals(3_356_000L, session.pendingSeekMs)
        server.answer()
        val e = engines.last()
        assertEquals(listOf(3_356_000L), e.opens)
        assertNull(session.pendingSeekMs) // consumed by the open that honoured it
    }

    @Test fun `a restarting stream is resolved again at the seek target`() {
        open(5_290_000L, restart = true)
        assertTrue(seek(3_356_000L))
        server.answer() // resolved for the old position: asked again for the new one
        assertEquals(listOf(5_290_000L, 3_356_000L), server.calls.map { it.first })
        assertTrue(engines.isEmpty())
        server.answer()
        assertEquals(listOf(3_356_000L), engines.single().opens)
    }

    @Test fun `going to the background mid-load never creates an engine`() {
        server.ignoresCancel = true // the server call finishes anyway
        open(1_000L)
        session.stop { 0L }
        assertFalse(session.opening)
        server.answer()
        assertTrue(engines.isEmpty())
        // back: re-opens where that load was going
        assertEquals(1_000L, session.start())
    }

    @Test fun `a seek made in the background is where the restore opens`() {
        playing(0L)
        session.stop { 60_000L }
        session.releaseEngine()
        assertTrue(seek(90_000L, hasStream = false))
        open(session.start()!!)
        assertEquals(listOf(90_000L), server.calls.map { it.first }.takeLast(1))
        server.answer()
        assertEquals(listOf(90_000L), engines.last().opens)
    }

    @Test fun `an open asked for while stopped is held back to onStart`() {
        session.stop { 0L }
        assertNull(open(42_000L))
        assertTrue(server.calls.isEmpty())
        assertEquals(42_000L, session.start())
    }

    @Test fun `overlapping opens - only the latest wins, one engine`() {
        server.ignoresCancel = true // both calls come back, in the "wrong" order
        open(10_000L)
        open(20_000L)
        server.answer(1)
        server.answer(0)
        assertEquals(1, engines.size)
        assertEquals(listOf(20_000L), engines.single().opens)
    }

    @Test fun `a cancelled open never reaches the engine`() {
        open(10_000L)
        open(20_000L)
        server.answer(0) // (already cancelled: completing it changes nothing)
        assertTrue(engines.isEmpty())
        server.answer(1)
        assertEquals(listOf(20_000L), engines.single().opens)
    }

    @Test fun `seeks go straight to a playing stream`() {
        playing(0L)
        assertFalse(seek(5_000L))
        assertNull(session.pendingSeekMs)
    }

    @Test fun `stop while opening keeps where the open was going`() {
        playing(0L)
        open(30_000L) // a reload / reconnect at 30 s
        seek(45_000L)
        session.stop { 12_345L } // (the old player's position is not where playback was going)
        assertEquals(45_000L, session.resumeAtMs)
    }

    @Test fun `close cancels the open and releases the engine`() {
        playing(0L)
        server.ignoresCancel = true
        open(5_000L)
        session.close()
        server.answer()
        assertTrue(engines.single().released)
        assertEquals(listOf(0L), engines.single().opens)
        assertNull(session.engine)
    }

    @Test fun `a new title drops a pending seek`() {
        session.deferSeek(1_000L)
        session.clearPendingSeek()
        open(0L)
        server.answer()
        assertEquals(listOf(0L), engines.single().opens)
    }
}
