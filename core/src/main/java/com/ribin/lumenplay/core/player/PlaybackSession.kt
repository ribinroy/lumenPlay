package com.ribin.lumenplay.core.player

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/**
 * The player engine's lifecycle and the opens that feed it — the concurrency rules in one
 * place, with no Android types (the engine is a type parameter), so they are JVM-testable:
 *
 *  - **One open in flight.** [open] cancels the previous open before starting: the latest
 *    request wins and only one open can ever reach [obtainEngine] (two concurrent opens used
 *    to each create an engine and leak one).
 *  - **Seeks during an open are not lost.** While a stream is being (re)opened the caller
 *    hands seeks to [deferSeek]; the open in flight starts at [pendingSeekMs] instead of its
 *    own position (the restore after background used to drop them).
 *  - **Nothing plays in the background.** [stop] marks the session stopped first, cancels the
 *    open in flight and remembers where playback was going ([resumeAtMs]); an open requested
 *    or still resolving while stopped is held back to that position, and [start] hands it
 *    back when the app returns.
 *
 * Main-thread confined (like the ViewModel that owns it): [scope] must dispatch on one thread.
 */
class PlaybackSession<E : Any>(
    private val scope: CoroutineScope,
    private val createEngine: () -> E,
    private val releaseEngine: (E) -> Unit,
    private val log: (String) -> Unit = {},
) {
    var engine: E? = null
        private set

    /** The app is in the background (onStop … onStart). */
    var stopped = false
        private set

    /** A seek made while no stream was open: the next / in-flight open starts here. */
    var pendingSeekMs: Long? = null
        private set

    /** Where playback resumes after [start] (the position at [stop], or the open it held back). */
    var resumeAtMs = 0L
        private set

    private var openJob: Job? = null
    private var openTargetMs = 0L

    /** An open is in flight (resolving, or waiting to reconnect). */
    val opening: Boolean get() = openJob?.isActive == true

    /**
     * Start an open at [positionMs] (a pending seek wins over it), replacing the one in flight.
     * [block] resolves the stream and opens the engine through [Open]. Returns null when held
     * back because the session is stopped.
     */
    fun open(positionMs: Long, delayMs: Long = 0L, afterDelay: () -> Unit = {}, block: suspend Open.() -> Unit): Job? {
        cancelOpen()
        if (hold(pendingSeekMs ?: positionMs, "open")) return null
        openTargetMs = positionMs
        return scope.launch {
            if (delayMs > 0) {
                delay(delayMs)
                afterDelay()
            }
            Open(positionMs).block()
        }.also { openJob = it }
    }

    fun cancelOpen() {
        openJob?.cancel()
        openJob = null
    }

    /** Should a seek wait for the open instead of moving the current player? */
    fun shouldDefer(hasStream: Boolean): Boolean = engine == null || !hasStream || opening

    fun deferSeek(targetMs: Long) {
        pendingSeekMs = targetMs
    }

    /** A new title: a seek on the previous one never carries over. */
    fun clearPendingSeek() {
        pendingSeekMs = null
    }

    /**
     * The app went to the background. Marks the session stopped (before anything else: an open
     * resolving right now checks it), cancels the open in flight and remembers where playback
     * was — or was going. The caller saves progress, then [releaseEngine]s.
     */
    fun stop(positionNowMs: () -> Long) {
        stopped = true
        resumeAtMs = if (opening) pendingSeekMs ?: openTargetMs else positionNowMs()
        cancelOpen()
        log("stopped at ${resumeAtMs}ms")
    }

    /** Back in the foreground: the position to re-open at (null when it wasn't stopped). */
    fun start(): Long? {
        if (!stopped) return null
        stopped = false
        return resumeAtMs
    }

    fun releaseEngine() {
        val e = engine ?: return
        engine = null
        releaseEngine(e)
    }

    /** The screen is gone: no open may finish, the engine is released. */
    fun close() {
        cancelOpen()
        releaseEngine()
    }

    private fun hold(positionMs: Long, where: String): Boolean {
        if (!stopped) return false
        resumeAtMs = positionMs
        log("open at ${positionMs}ms held back ($where): app in background")
        return true
    }

    /** One open, as seen from its own block. */
    inner class Open internal constructor(val startMs: Long) {
        /** Where to resolve the stream: a seek made since wins. */
        fun target(): Long = pendingSeekMs ?: startMs

        /**
         * Call after every suspension (server calls). Throws [CancellationException] when a newer
         * open replaced this one — even if the call swallowed the cancellation into a failed
         * Result — and returns false when the app went to the background (held back at
         * [positionMs]): the block must return without touching shared state.
         */
        suspend fun stillWanted(positionMs: Long): Boolean {
            currentCoroutineContext().ensureActive()
            return !hold(pendingSeekMs ?: positionMs, "after resolving")
        }

        /** A seek arrived since the stream was resolved for [resolvedForMs]: its target, else null. */
        fun seekSince(resolvedForMs: Long): Long? = pendingSeekMs?.takeIf { it != resolvedForMs }

        /**
         * The engine to open the stream in (created on first use). The seek it now honours is
         * consumed. Only call right after [stillWanted] returned true, with no suspension in
         * between, so no engine is ever created in the background.
         */
        fun obtainEngine(): E {
            check(!stopped) { "engine requested while stopped" }
            pendingSeekMs = null
            return engine ?: createEngine().also { engine = it }
        }
    }
}
