package com.ribin.lumenplay.core.cast

import com.ribin.lumenplay.core.player.ProgressReporter
import com.ribin.lumenplay.core.playback.PlayMethod
import com.ribin.lumenplay.core.playback.ReportState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Progress sync fed by a fake Cast receiver: the same reports as local playback. */
class CastProgressTest {
    private class Sink : ProgressReporter.Sink {
        val calls = mutableListOf<String>()
        override suspend fun started(s: ReportState): Result<Unit> { calls += "started:${s.positionMs}:${s.method}"; return Result.success(Unit) }
        override suspend fun progress(s: ReportState): Result<Unit> { calls += "progress:${s.positionMs}${if (s.paused) ":paused" else ""}"; return Result.success(Unit) }
        override suspend fun stopped(s: ReportState): Result<Unit> { calls += "stopped:${s.positionMs}"; return Result.success(Unit) }
    }

    /** A fake receiver: what RemoteMediaClient would report, step by step. */
    private class FakeReceiver(val p: CastProgress) {
        var pos = 0L
        fun send(state: RemoteState, idle: RemoteIdle = RemoteIdle.NONE) = p.onStatus(RemoteStatus(state, pos, 6_000_000L, idle))
    }

    private var now = 0L
    private val remembered = mutableListOf<String>()

    private fun setup(sync: Boolean = true): Pair<Sink, FakeReceiver> {
        val sink = Sink()
        val reporter = ProgressReporter(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)) { now }
        if (sync) reporter.bind(sink)
        val p = CastProgress(
            reporter,
            state = { pos, d, paused, buffering -> ReportState("42", "src1", "sess-1", pos, paused, PlayMethod.DIRECT_STREAM, 1, null, d, buffering) },
            remember = { pos, _, ended -> remembered += "$pos${if (ended) ":ended" else ""}" },
        )
        return sink to FakeReceiver(p)
    }

    @Test fun startsAtTheResumePointThenReportsEveryTenSeconds() {
        val (sink, rx) = setup()
        rx.pos = 0; rx.send(RemoteState.LOADING)
        rx.pos = 1_800_000; rx.send(RemoteState.BUFFERING) // no "started" while buffering
        rx.send(RemoteState.PLAYING)
        now = 5_000; rx.pos = 1_805_000; rx.send(RemoteState.PLAYING) // not due yet
        now = 11_000; rx.pos = 1_811_000; rx.send(RemoteState.PLAYING)
        assertEquals(listOf("started:1800000:DIRECT_STREAM", "progress:1811000"), sink.calls)
    }

    /** The reporter's sender waits on the app's own scope: one left per title cast would stay there. */
    @Test fun theSenderEndsWithTheTitleAfterTheLastReport() {
        for (how in listOf("finished", "ended", "never started")) {
            val job = SupervisorJob()
            val sink = Sink()
            val reporter = ProgressReporter(CoroutineScope(job + Dispatchers.Unconfined)) { now }
            reporter.bind(sink)
            val p = CastProgress(reporter, { pos, d, paused, b -> ReportState("42", "src1", "sess-1", pos, paused, PlayMethod.DIRECT_STREAM, 1, null, d, b) })
            assertEquals(1, job.children.count())
            if (how != "never started") p.onStatus(RemoteStatus(RemoteState.PLAYING, 1_000, 6_000_000L))
            if (how == "finished") p.onStatus(RemoteStatus(RemoteState.IDLE, 0, 6_000_000L, RemoteIdle.FINISHED)) else p.end()
            assertEquals(how, 0, job.children.count())
            assertEquals(how, when (how) { "finished" -> "stopped:6000000"; "ended" -> "stopped:1000"; else -> null }, sink.calls.lastOrNull())
        }
    }

    @Test fun pauseAndResumeAreReportedAtOnce() {
        val (sink, rx) = setup()
        rx.pos = 1_000; rx.send(RemoteState.PLAYING)
        rx.pos = 2_000; rx.send(RemoteState.PAUSED)
        rx.pos = 2_000; rx.send(RemoteState.PLAYING)
        assertEquals(listOf("started:1000:DIRECT_STREAM", "progress:2000:paused", "progress:2000"), sink.calls)
    }

    @Test fun theEndReportsStoppedAtTheRuntimeOnce() {
        val (sink, rx) = setup()
        rx.pos = 5_990_000; rx.send(RemoteState.PLAYING)
        rx.pos = 0; rx.send(RemoteState.IDLE, RemoteIdle.FINISHED) // the receiver reads 0 once idle
        rx.send(RemoteState.IDLE, RemoteIdle.FINISHED)
        assertEquals(listOf("started:5990000:DIRECT_STREAM", "stopped:6000000"), sink.calls)
        assertEquals(listOf("6000000:ended"), remembered)
    }

    @Test fun stoppedOnTheTvOrDisconnectedReportsWhereItWas() {
        val (sink, rx) = setup()
        rx.pos = 3_000_000; rx.send(RemoteState.PLAYING)
        rx.pos = 0; rx.send(RemoteState.IDLE, RemoteIdle.CANCELLED)
        rx.p.end() // the session ends after it: nothing more
        assertEquals(listOf("started:3000000:DIRECT_STREAM", "stopped:3000000"), sink.calls)
        assertEquals(listOf("3000000"), remembered)
    }

    @Test fun nothingIsReportedBeforeItPlayed() {
        val (sink, rx) = setup()
        rx.send(RemoteState.LOADING)
        rx.send(RemoteState.IDLE, RemoteIdle.ERROR)
        rx.p.end()
        assertTrue(sink.calls.isEmpty())
        assertTrue(remembered.isEmpty())
    }

    @Test fun syncOffStillRemembersLocally() {
        val (sink, rx) = setup(sync = false)
        rx.pos = 1_000; rx.send(RemoteState.PLAYING)
        rx.p.end()
        assertTrue(sink.calls.isEmpty())
        assertEquals(listOf("1000"), remembered)
    }
}
