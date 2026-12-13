package com.ribin.lumenplay.core.player

import com.ribin.lumenplay.core.playback.PlaybackReporter
import com.ribin.lumenplay.core.playback.ReportState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import java.util.UUID
import com.ribin.lumenplay.core.net.runSuspendCatching

/**
 * Process-lifetime scope for the player's fire-and-forget server calls (the last "stopped"
 * report, ending a Plex transcode). They must outlive the ViewModel: its scope is already
 * cancelled when onCleared runs. Explicit instead of `viewModelScope.launch(NonCancellable)`,
 * which only worked because NonCancellable silently replaced the cancelled parent job.
 */
object PlayerBackground {
    val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
}

/**
 * Playback reports to the title's server (Jellyfin / Emby sessions, Plex timeline) for one player: the play session id and
 * the started → progress → stopped bookkeeping.
 *
 *  - Calls go out one at a time, in the order they were made (one queue, one sender), so a
 *    slow "started" can never land after the "progress" or "stopped" that followed it.
 *  - "stopped" goes out once per playback run: the end of an item followed by Up Next, or
 *    onStop followed by onCleared, used to send it twice. A new run (a "started", a new
 *    session id, or progress while really playing again — e.g. replaying from the end)
 *    allows the next one.
 *
 * Pure Kotlin (no Android types): the caller builds each [ReportState] at the call
 * (positions are read then, not when the request leaves).
 */
class ProgressReporter(
    private val scope: CoroutineScope = PlayerBackground.scope,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** Where the reports go (one per server). */
    interface Sink {
        suspend fun started(s: ReportState): Result<Unit>
        suspend fun progress(s: ReportState): Result<Unit>
        suspend fun stopped(s: ReportState): Result<Unit>
    }

    private var sink: Sink? = null

    /** Reports are on (sync enabled and the server takes writes). */
    val enabled: Boolean get() = sink != null

    var playSessionId: String = newSessionId()
        private set

    /** "started" was sent for this run (progress reports follow it). */
    var started: Boolean = false
        private set

    private var stopSent = false
    private var lastSentAt = 0L

    private val queue = Channel<suspend () -> Unit>(Channel.UNLIMITED)

    init {
        scope.launch {
            for (send in queue) runSuspendCatching { send() } // (a failed call never stops the queue)
        }
    }

    /** Report to [s] from now on (a new server: after a fallback); null = reports off. */
    fun bind(s: Sink?) {
        sink = s
    }

    /** A new play session (next episode, another server): a fresh id, nothing reported yet. */
    fun newSession(id: String = newSessionId()) {
        playSessionId = id
        started = false
        stopSent = false
    }

    /** The server chose the session id (a transcode): later reports carry it. */
    fun adoptSessionId(id: String) {
        playSessionId = id
    }

    /** The stream is gone (background, fallback): the next ready state reports "started" again. */
    fun clearStarted() {
        started = false
    }

    /** First ready state of a run: "started" (once until [clearStarted] / [newSession]). */
    fun start(st: ReportState?) {
        if (started) return
        started = true
        if (send(st) { s, v -> s.started(v) }) stopSent = false
    }

    fun progress(st: ReportState?) {
        // really playing again after a "stopped" (replay from the end): a new run
        if (send(st) { s, v -> s.progress(v) } && st?.paused == false) stopSent = false
    }

    /** "stopped" — at most once per run. */
    fun stop(st: ReportState?) {
        if (stopSent) return
        if (send(st) { s, v -> s.stopped(v) }) stopSent = true
    }

    /** Periodic progress is due (every [everyMs] while playing). */
    fun due(everyMs: Long = 10_000L): Boolean = enabled && clock() - lastSentAt > everyMs

    /** No more reports: the queue still delivers what was sent, then its sender ends. */
    fun close() {
        queue.close()
    }

    private fun send(st: ReportState?, call: suspend (Sink, ReportState) -> Result<Unit>): Boolean {
        val s = sink ?: return false
        val v = st ?: return false
        lastSentAt = clock()
        return queue.trySend { call(s, v) }.isSuccess
    }

    companion object {
        fun newSessionId() = UUID.randomUUID().toString().replace("-", "").take(20)

        fun sinkOf(r: PlaybackReporter?): Sink? = r?.let {
            object : Sink {
                override suspend fun started(s: ReportState) = it.started(s)
                override suspend fun progress(s: ReportState) = it.progress(s)
                override suspend fun stopped(s: ReportState) = it.stopped(s)
            }
        }
    }
}
