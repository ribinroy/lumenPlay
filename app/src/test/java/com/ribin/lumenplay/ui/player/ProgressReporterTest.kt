package com.ribin.lumenplay.ui.player

import com.ribin.lumenplay.core.playback.JellyfinReporter
import com.ribin.lumenplay.core.playback.PlayMethod
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Test

class ProgressReporterTest {
    /** Records each call; "started" can be held open to simulate a slow server. */
    private class FakeSink(val holdStarted: CompletableDeferred<Unit>? = null) : ProgressReporter.Sink {
        val calls = mutableListOf<String>()
        override suspend fun started(s: JellyfinReporter.State): Result<Unit> {
            calls += "started:${s.positionMs}"
            holdStarted?.await()
            calls += "started-done"
            return Result.success(Unit)
        }
        override suspend fun progress(s: JellyfinReporter.State): Result<Unit> { calls += "progress:${s.positionMs}"; return Result.success(Unit) }
        override suspend fun stopped(s: JellyfinReporter.State): Result<Unit> { calls += "stopped:${s.positionMs}"; return Result.success(Unit) }
    }

    // Unconfined: the sender runs inline, so every call has been delivered when send returns
    private fun reporter(sink: FakeSink, now: () -> Long = { 0L }) =
        ProgressReporter(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), now).also { it.bind(sink) }

    private fun st(pos: Long, paused: Boolean = false) =
        JellyfinReporter.State("item", "src", "sid", pos, paused, PlayMethod.DIRECT_PLAY, null, null)

    @Test fun `stopped is reported once for onEnded then Up Next`() {
        val sink = FakeSink()
        val r = reporter(sink)
        r.start(st(0))
        r.stop(st(100)) // onEnded
        r.stop(st(100)) // playNext
        r.newSession()
        r.start(st(0)) // next episode
        r.stop(st(50))
        assertEquals(listOf("started:0", "started-done", "stopped:100", "started:0", "started-done", "stopped:50"), sink.calls)
    }

    @Test fun `stopped is reported once for onStop then onCleared`() {
        val sink = FakeSink()
        val r = reporter(sink)
        r.start(st(0))
        r.progress(st(10, paused = true)) // onPause
        r.stop(st(10, paused = true)) // onStop
        r.clearStarted()
        r.stop(st(10)) // onCleared without a restore
        r.close()
        assertEquals(listOf("started:0", "started-done", "progress:10", "stopped:10"), sink.calls)
    }

    @Test fun `replaying after the end allows another stopped`() {
        val sink = FakeSink()
        val r = reporter(sink)
        r.start(st(0))
        r.progress(st(100, paused = true)) // isPlaying → false at the end
        r.stop(st(100)) // onEnded
        r.progress(st(0)) // played again from the top
        r.stop(st(30)) // exit
        assertEquals(listOf("started:0", "started-done", "progress:100", "stopped:100", "progress:0", "stopped:30"), sink.calls)
    }

    @Test fun `reports leave in call order even when started is slow`() {
        val hold = CompletableDeferred<Unit>()
        val sink = FakeSink(hold)
        val r = reporter(sink)
        r.start(st(0))
        r.progress(st(5))
        r.stop(st(9))
        // the server hasn't answered "started": nothing else may overtake it
        assertEquals(listOf("started:0"), sink.calls)
        hold.complete(Unit)
        assertEquals(listOf("started:0", "started-done", "progress:5", "stopped:9"), sink.calls)
    }

    @Test fun `started goes out once per run`() {
        val sink = FakeSink()
        val r = reporter(sink)
        r.start(st(0))
        r.start(st(1))
        r.clearStarted() // background → restore
        r.start(st(2))
        assertEquals(listOf("started:0", "started-done", "started:2", "started-done"), sink.calls)
    }

    @Test fun `nothing is sent without a sink or a state`() {
        val sink = FakeSink()
        val r = reporter(sink)
        r.start(null)
        r.bind(null)
        r.progress(st(1))
        r.stop(st(2))
        assertEquals(emptyList<String>(), sink.calls)
    }

    @Test fun `periodic progress is due ten seconds after the last report`() {
        var now = 0L
        val r = reporter(FakeSink()) { now }
        now = 1_000L
        r.start(st(0))
        now = 11_000L
        assertEquals(false, r.due())
        now = 11_001L
        assertEquals(true, r.due())
    }
}
