package com.ribin.lumenplay.core.music

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.ribin.lumenplay.core.net.runSuspendCatching

/**
 * What is a favorite on which server, as far as the servers have said: every answer that carries a
 * song, album or artist notes it here, so a heart looks the same wherever that thing is shown. A change
 * made here wins over answers that were already on their way. Web port: tv/web/src/music/heartBook.ts.
 */
class HeartBook {
    /** What to show: the [MusicRef.key]s that are favorites. */
    private val _hearted = MutableStateFlow<Set<String>>(emptySet())
    val hearted: StateFlow<Set<String>> = _hearted.asStateFlow()

    private class State { /** What the server last said or accepted: a refused change goes back to this. */ var agreed = false; /** When the last change ended; MAX while one is under way. */ var changed = 0L; var newest = 0; val line = Mutex() }

    private val known = HashMap<String, State>()
    private var now = 0L
    private var life = 0

    /** The moment a request starts; its answer is noted with it ([saw]). */
    @Synchronized fun readStarts(): Long = ++now

    /** A server's answer to a request begun at [since]. */
    @Synchronized fun saw(answers: Map<MusicRef, Boolean>, since: Long) {
        var next = _hearted.value
        for ((ref, on) in answers) {
            val s = known.getOrPut(ref.key) { State() }
            if (s.changed > since) continue
            s.agreed = on
            if (on != (ref.key in next)) next = if (on) next + ref.key else next - ref.key
        }
        _hearted.value = next
    }

    fun isHearted(ref: MusicRef): Boolean = ref.key in _hearted.value

    /** Show [on] at once and [write] it; false when that failed (and it is shown as it was). */
    suspend fun change(ref: MusicRef, on: Boolean, write: suspend () -> Unit): Boolean {
        val mine: Int
        val born: Int
        val s: State
        synchronized(this) {
            s = known.getOrPut(ref.key) { State() }
            mine = ++s.newest
            born = life
            s.changed = Long.MAX_VALUE
            show(ref, on)
        }
        // each thing's writes one after the other
        val ok = s.line.withLock { runSuspendCatching { write() }.isSuccess.also { if (it) synchronized(this) { s.agreed = on } } }
        synchronized(this) {
            if (s.newest == mine && born == life) {
                s.changed = ++now
                if (!ok) show(ref, s.agreed)
            }
        }
        return ok
    }

    private fun show(ref: MusicRef, on: Boolean) { _hearted.value = if (on) _hearted.value + ref.key else _hearted.value - ref.key }

    /** Another user, other servers: nothing is known. */
    @Synchronized fun forget() { life++; known.clear(); _hearted.value = emptySet() }
}
