package com.ribin.lumenplay.core.livetv

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** What the tuner is doing, for the player: the stream only ever belongs to the latest [want]. */
sealed interface TunerState<out W, out S> {
    data object Idle : TunerState<Nothing, Nothing>
    data class Tuning<W>(val want: W) : TunerState<W, Nothing>
    data class Open<W, S>(val want: W, val stream: S) : TunerState<W, S>
    data class Failed<W>(val want: W, val error: Throwable) : TunerState<W, Nothing>
}

/**
 * Holds at most one live stream, and always gives it back (web port: tv/web/src/live/tuner.ts;
 * shared cases: spec/cases/live-tuner.json).
 *
 *  - An open is never cancelled: a server that got the request tunes anyway, and only its answer
 *    says what to close. An open nobody wants any more is closed as soon as it answers.
 *  - One thing at a time, the latest wish wins: the old channel is closed before the next opens
 *    (one tuner is enough), and channels passed over meanwhile are never opened.
 *  - Every stream that opened is closed exactly once: servers share one tuner between viewers and
 *    count the closes.
 *
 * [scope] must outlive the screen (the process), and run on one thread.
 */
class LiveTuner<W : Any, S : Any>(
    private val scope: CoroutineScope,
    private val open: suspend (W) -> Result<S>,
    private val close: suspend (S) -> Unit,
) {
    private val _state = MutableStateFlow<TunerState<W, S>>(TunerState.Idle)
    val state: StateFlow<TunerState<W, S>> = _state

    private var wanted: W? = null
    private var held: S? = null
    private var turn = 0
    private var running = false

    /** Tune to [want], also when it is the channel already on (a fresh stream); null = give the tuner back. */
    fun want(want: W?) {
        if (want == null && wanted == null) return
        wanted = want
        turn++
        _state.value = if (want == null) TunerState.Idle else TunerState.Tuning(want)
        if (running) return
        running = true
        scope.launch {
            try { settle() } finally { running = false }
        }
    }

    /** The open stream changed (another audio track: the same tuner, a new playlist). */
    fun replace(stream: S) {
        val now = _state.value
        if (held == null || now !is TunerState.Open) return
        held = stream
        _state.value = TunerState.Open(now.want, stream)
    }

    private suspend fun settle() {
        var done = -1
        while (done != turn) {
            val mine = turn
            held?.let { held = null; close(it) }
            if (mine != turn) continue
            val w = wanted
            if (w != null) {
                val r = open(w)
                held = r.getOrNull()
                if (mine != turn) continue
                _state.value = r.fold({ TunerState.Open(w, it) }, { TunerState.Failed(w, it) })
            }
            done = mine
        }
    }
}
