package com.ribin.lumenplay.core.plex

import com.ribin.lumenplay.core.net.runSuspendCatching
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Probes every candidate concurrently and returns the best-ranked one that succeeded, where
 * [candidates] is in priority order (index 0 = best).
 *
 * Returns as soon as the outcome is certain: the best success so far has no better-ranked
 * probe still running. Once any probe succeeds, better-ranked ones still running get
 * [graceMs] more to win; after that the best success so far is taken and the rest are
 * cancelled. Null when nothing succeeds. A probe that throws counts as a failure.
 */
internal suspend fun <T> pickByPriority(candidates: List<T>, graceMs: Long, probe: suspend (T) -> Boolean): T? {
    if (candidates.isEmpty()) return null
    return coroutineScope {
        // index → outcome; GRACE_OVER ends the wait. Capacity: every probe + the grace timer.
        val outcomes = Channel<Pair<Int, Boolean>>(candidates.size + 1)
        val probes = candidates.mapIndexed { i, c ->
            launch { outcomes.send(i to runSuspendCatching { probe(c) }.getOrDefault(false)) }
        }
        val answered = BooleanArray(candidates.size)
        var best = -1
        var pending = candidates.size
        var grace: Job? = null
        while (pending > 0) {
            val (i, ok) = outcomes.receive()
            if (i == GRACE_OVER) break
            answered[i] = true
            pending--
            if (ok && (best < 0 || i < best)) best = i
            // certain: nothing better-ranked is still running
            if (best >= 0 && (0 until best).all { answered[it] }) break
            if (best >= 0 && grace == null) grace = launch { delay(graceMs); outcomes.send(GRACE_OVER to false) }
        }
        grace?.cancel()
        probes.forEach { it.cancel() }
        candidates.getOrNull(best)
    }
}

private const val GRACE_OVER = -1
