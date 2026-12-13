package com.ribin.lumenplay.core.player

import com.ribin.lumenplay.core.playback.NetworkRetry

/**
 * Reconnect bookkeeping after network failures: when the current run of failures began, how
 * many re-opens were tried, and the backoff before the next one (error after
 * [NetworkRetry.GIVE_UP_MS]). Pure (the clock is injected).
 */
class NetworkRecovery(private val clock: () -> Long) {
    /** Re-opens tried in this run of failures. */
    var retries = 0
        private set

    /** When the current run of failures began (clock time; 0 = healthy). */
    private var since = 0L

    /** How long the current run of failures has lasted (0 when healthy). */
    fun failingForMs(): Long = if (since == 0L) 0L else clock() - since

    /** The loader reports trouble: a run of failures starts now (unless one is running). */
    fun trouble() {
        if (since == 0L) since = clock()
    }

    /** The loader's trouble cleared by itself (no re-open waiting). */
    fun cleared() {
        since = 0L
    }

    /** Playing again (or a fresh server): the next failure starts from scratch. */
    fun healthy() {
        retries = 0
        since = 0L
    }

    /** One more re-open: its wait in ms, or null when it is time to give up (the run ends). */
    fun nextDelayMs(): Long? {
        val now = clock()
        if (since == 0L) since = now
        retries++
        val wait = NetworkRetry.delayMs(retries, now - since)
        if (wait == null) since = 0L
        return wait
    }
}
