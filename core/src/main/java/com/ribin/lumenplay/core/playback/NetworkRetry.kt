package com.ribin.lumenplay.core.playback

import java.io.EOFException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/**
 * Network resilience for playback: which load errors are worth riding out (Wi-Fi blip, server
 * restart, transcoder hiccup) and how long to wait between tries. While the player's loader
 * retries, already-buffered video keeps playing; only after [GIVE_UP_MS] of continuous failure
 * does playback error out.
 */
object NetworkRetry {
    /** Total time a stream may keep failing before the player shows an error. */
    const val GIVE_UP_MS = 60_000L

    /** Share of [GIVE_UP_MS] the loader retries the same URL before the player re-resolves it. */
    const val LOADER_WINDOW_MS = 40_000L

    private val BACKOFF_MS = longArrayOf(500, 1_000, 2_000, 4_000, 6_000, 8_000)

    /**
     * Transient = a connection-level failure or a server-side "try again" status. 4xx (missing
     * file, auth) is permanent: retrying would only delay the real error.
     */
    fun isTransient(httpStatus: Int?, error: Throwable?): Boolean {
        if (httpStatus != null) return httpStatus >= 500 || httpStatus == 408 || httpStatus == 429
        var t = error
        var depth = 0
        while (t != null && depth < 8) {
            when (t) {
                is SocketTimeoutException, is ConnectException, is NoRouteToHostException,
                is UnknownHostException, is SocketException, is EOFException -> return true
                is InterruptedIOException -> return true
            }
            if (t.javaClass.name.endsWith("StreamResetException")) return true // OkHttp HTTP/2 reset
            t = t.cause
            depth++
        }
        return false
    }

    /**
     * Delay before retry number [attempt] (1-based) when the failures started [failingForMs]
     * ago, or null when it is time to give up ([windowMs] spent).
     */
    fun delayMs(attempt: Int, failingForMs: Long, windowMs: Long = GIVE_UP_MS): Long? {
        if (failingForMs >= windowMs) return null
        val d = BACKOFF_MS[(attempt - 1).coerceIn(0, BACKOFF_MS.lastIndex)]
        return minOf(d, (windowMs - failingForMs).coerceAtLeast(250L))
    }
}
