package com.ribin.lumenplay.core.cast

import com.ribin.lumenplay.core.player.ProgressReporter
import com.ribin.lumenplay.core.playback.ReportState

/** A Cast receiver's player state (RemoteMediaClient / the web RemotePlayer, mapped). */
enum class RemoteState { IDLE, LOADING, BUFFERING, PLAYING, PAUSED }

/** Why a receiver went idle. */
enum class RemoteIdle { NONE, FINISHED, CANCELLED, INTERRUPTED, ERROR }

/** One status update from the receiver. */
data class RemoteStatus(
    val state: RemoteState,
    val positionMs: Long,
    val durationMs: Long? = null,
    val idle: RemoteIdle = RemoteIdle.NONE,
)

/**
 * Progress sync while casting: the receiver's status updates drive the same [ProgressReporter]
 * as local playback (started → progress every 10 s / on pause → stopped, one queue, the stop
 * once), so the owning server — and LumenPlay's own resume memory ([remember]) — follow a cast
 * title like a local one. The end of the title ([RemoteIdle.FINISHED]) reports "stopped" at the
 * runtime: Plex scrobbles it, Jellyfin / Emby mark it played, as at the end of local playback.
 * A session that ends early (stopped on the TV, the phone disconnected, an error) reports
 * "stopped" where it was.
 *
 * Pure Kotlin: JVM-tested with a fake receiver.
 */
class CastProgress(
    private val reporter: ProgressReporter,
    /** The report for a position (item, source, session id, method, tracks). */
    private val state: (positionMs: Long, durationMs: Long?, paused: Boolean, buffering: Boolean) -> ReportState,
    /** LumenPlay's own resume memory: where it is, and whether it played to the end. */
    private val remember: (positionMs: Long, durationMs: Long?, ended: Boolean) -> Unit = { _, _, _ -> },
    private val everyMs: Long = 10_000L,
) {
    /** The title started playing on the receiver. */
    var started = false
        private set

    /** The run is over (finished / stopped / ended): nothing more is reported. */
    var done = false
        private set

    private var lastPositionMs = 0L
    private var durationMs: Long? = null
    private var lastPaused: Boolean? = null

    fun onStatus(s: RemoteStatus) {
        if (done) return
        s.durationMs?.takeIf { it > 0 }?.let { durationMs = it }
        when (s.state) {
            RemoteState.LOADING -> Unit
            RemoteState.PLAYING, RemoteState.PAUSED, RemoteState.BUFFERING -> {
                if (s.positionMs > 0 || s.state == RemoteState.PLAYING) lastPositionMs = s.positionMs
                val paused = s.state == RemoteState.PAUSED
                val buffering = s.state == RemoteState.BUFFERING
                if (!started) {
                    // the receiver buffers before it plays: "started" once it really plays (or pauses)
                    if (buffering) return
                    started = true
                    lastPaused = paused
                    reporter.start(state(lastPositionMs, durationMs, paused, false))
                    return
                }
                if (paused != lastPaused && !buffering) {
                    lastPaused = paused
                    reporter.progress(state(lastPositionMs, durationMs, paused, false))
                    remember(lastPositionMs, durationMs, false)
                } else if (reporter.due(everyMs)) {
                    reporter.progress(state(lastPositionMs, durationMs, paused, buffering))
                    remember(lastPositionMs, durationMs, false)
                }
            }
            RemoteState.IDLE -> when (s.idle) {
                RemoteIdle.NONE -> Unit // idle before the load took
                RemoteIdle.FINISHED -> finish()
                RemoteIdle.CANCELLED, RemoteIdle.INTERRUPTED, RemoteIdle.ERROR -> end()
            }
        }
    }

    /** The cast session ended (the phone disconnected, the receiver app closed): "stopped" where it was. */
    fun end() {
        if (done) return
        done = true
        if (!started) return reporter.close()
        reporter.stop(state(lastPositionMs, durationMs, true, false))
        reporter.close()
        remember(lastPositionMs, durationMs, false)
    }

    private fun finish() {
        if (done) return
        done = true
        if (!started) return reporter.close()
        val end = durationMs ?: lastPositionMs
        reporter.stop(state(end, durationMs, true, false))
        reporter.close()
        remember(end, durationMs, true)
    }

    /** Where the receiver last was (ms). */
    val positionMs: Long get() = lastPositionMs
}
