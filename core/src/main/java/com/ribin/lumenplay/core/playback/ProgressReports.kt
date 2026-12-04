package com.ribin.lumenplay.core.playback

import com.ribin.lumenplay.core.model.PlexSession
import com.ribin.lumenplay.core.plex.PlexWrites
import com.ribin.lumenplay.core.resume.ResumeBook

/**
 * What one playback report says (built when the report is made, so positions are current).
 * [durationMs] / [buffering] matter to Plex's timeline; Jellyfin / Emby ignore them.
 */
data class ReportState(
    val itemId: String,
    val mediaSourceId: String,
    val playSessionId: String,
    val positionMs: Long,
    val paused: Boolean,
    val method: PlayMethod,
    val audioIndex: Int?,
    val subtitleIndex: Int?,
    val durationMs: Long? = null,
    val buffering: Boolean = false,
)

/**
 * "Now playing" reports to the title's own server — Jellyfin / Emby ([JellyfinReporter]) or
 * Plex ([PlexReporter]). Only created when Settings → Servers "Sync progress & watched" is on
 * and the server takes writes. Failures are returned (and logged), never thrown.
 */
interface PlaybackReporter {
    suspend fun started(s: ReportState): Result<Unit>
    suspend fun progress(s: ReportState): Result<Unit>
    suspend fun stopped(s: ReportState): Result<Unit>
}

/** Where a report is in a playback run. */
enum class ReportEvent { START, PROGRESS, STOP }

/** Plex `/:/timeline` `state` values. */
enum class PlexTimelineState(val wire: String) {
    PLAYING("playing"), PAUSED("paused"), BUFFERING("buffering"), STOPPED("stopped");
}

/** Pure rules of progress sync, shared with the web app (`spec/cases/progress-sync.json`). */
object ProgressSync {
    /**
     * The timeline state for a report: a stop is "stopped"; else "buffering" (waiting for data
     * while meant to play — the player isn't playing then, so it also counts as paused),
     * "paused" or "playing".
     */
    fun plexState(event: ReportEvent, paused: Boolean, buffering: Boolean = false): PlexTimelineState = when {
        event == ReportEvent.STOP -> PlexTimelineState.STOPPED
        buffering -> PlexTimelineState.BUFFERING
        paused -> PlexTimelineState.PAUSED
        else -> PlexTimelineState.PLAYING
    }

    /**
     * Stopping at [positionMs] finishes the title: ≥ [ResumeBook.FINISHED_FRACTION] of a known
     * runtime — the threshold local resume memory uses. Plex is then marked watched (scrobble).
     */
    fun finished(positionMs: Long, durationMs: Long?): Boolean =
        durationMs != null && durationMs > 0 && positionMs >= durationMs * ResumeBook.FINISHED_FRACTION
}

/**
 * Plex "now playing" reports: start / progress / stop → `GET /:/timeline` with the
 * [ProgressSync.plexState]; a stop past the finished threshold also scrobbles the title (once
 * per item for this reporter). Ordering and once-only stops come from the caller's queue
 * (the app's ProgressReporter), as for Jellyfin.
 */
class PlexReporter(
    private val writes: PlexWrites,
    private val session: PlexSession,
) : PlaybackReporter {
    private val scrobbled = mutableSetOf<String>()

    override suspend fun started(s: ReportState) = timeline(ReportEvent.START, s)
    override suspend fun progress(s: ReportState) = timeline(ReportEvent.PROGRESS, s)

    override suspend fun stopped(s: ReportState): Result<Unit> {
        val r = timeline(ReportEvent.STOP, s)
        if (ProgressSync.finished(s.positionMs, s.durationMs) && scrobbled.add(s.itemId)) {
            writes.setPlayed(session, s.itemId, played = true).onFailure { scrobbled.remove(s.itemId) }
        }
        return r
    }

    private suspend fun timeline(event: ReportEvent, s: ReportState): Result<Unit> = writes.timeline(
        session, s.itemId, ProgressSync.plexState(event, s.paused, s.buffering), s.positionMs, s.durationMs,
    )
}
