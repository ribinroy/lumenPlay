package com.ribin.lumenplay.ui.player

import com.ribin.lumenplay.core.player.PlayerLog
import com.ribin.lumenplay.core.player.Resolved
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.ServerSession
import com.ribin.lumenplay.core.playback.DecisionInput
import com.ribin.lumenplay.core.playback.DeviceCaps
import com.ribin.lumenplay.core.playback.PlayMethod
import com.ribin.lumenplay.core.playback.PlaybackAttempt
import com.ribin.lumenplay.core.playback.PlaybackDecider
import com.ribin.lumenplay.core.playback.PlaybackItem
import com.ribin.lumenplay.core.playback.PlaybackRepository
import com.ribin.lumenplay.core.playback.ResumePolicy
import com.ribin.lumenplay.core.playback.StartDecision
import com.ribin.lumenplay.core.playback.StreamRequest
import com.ribin.lumenplay.core.playback.StreamSpec
import com.ribin.lumenplay.core.prefs.AppSettings
import com.ribin.lumenplay.core.prefs.ResumeMode
import com.ribin.lumenplay.core.prefs.VideoQuality
import com.ribin.lumenplay.ui.player.engine.PlayerEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** The next episode, resolved and queued in the player behind the current one. */
class Prepared(val id: String, val res: Resolved, val attempts: List<PlaybackAttempt>, val spec: StreamSpec, val startMs: Long)

/**
 * During the Up Next countdown the next episode is resolved and its stream queued so the
 * player buffers it (inside the same byte-capped buffer) and it starts with no spinner.
 * Only direct-play streams from the start are queued (a transcode session or a resume point
 * would need a fresh open anyway); everything else falls back to the normal path.
 */
class UpNextPrebuffer(private val scope: CoroutineScope, private val engine: () -> PlayerEngine?) {
    /** The queued next episode (null = none). */
    var prepared: Prepared? = null
        private set

    private var job: Job? = null

    /** Build the stream with [plan] and queue it, unless [stillWanted] says the card went away meanwhile. No-op once started. */
    fun prepare(plan: suspend () -> Prepared?, stillWanted: () -> Boolean) {
        if (job != null || prepared != null) return
        job = scope.launch {
            val p = plan() ?: return@launch
            val e = engine() ?: return@launch
            if (!stillWanted()) return@launch
            e.queue(p.spec)
            prepared = p
            PlayerLog.i { "pre-buffering next episode ${p.res.loaded.item.id} (${p.spec.method})" }
        }
    }

    /** Drop the queued episode (and take it out of the player). */
    fun cancel() {
        job?.cancel()
        job = null
        if (prepared != null) {
            engine()?.dequeue()
            PlayerLog.i { "dropped the pre-buffered next episode" }
        }
        prepared = null
    }

    /** Forget it without touching the player (it is being released, or already moved on to it). */
    fun forget() {
        job?.cancel()
        job = null
        prepared = null
    }

    companion object {
    /** Resume mode for the next episode: "start over" stays, anything else resumes. */
    fun nextMode(settings: AppSettings): ResumeMode =
        if (settings.playback.resume == ResumeMode.START_OVER) ResumeMode.START_OVER else ResumeMode.RESUME

    /**
     * The stream to queue for [n], or null when it can't be queued. [headers] are the current
     * stream's extra headers: queued requests go out with them, so they must match.
     */
    suspend fun plan(
        s: ServerSession,
        r: PlaybackRepository,
        /** The app's TitleResolver.resolve: resume point, version and tracks for a loaded title. */
        resolve: suspend (ServerSession, String, PlaybackItem, AppSettings, DeviceCaps) -> Resolved?,
        n: MediaItem,
        settings: AppSettings,
        caps: DeviceCaps,
        headers: () -> Map<String, String>,
        newId: () -> String,
        /** The quality picked in the player goes on to the next episode. */
        quality: VideoQuality? = null,
    ): Prepared? {
        val local = PlaybackRepository.isLocal(s)
        val fromServer = r.load(s, n.id).getOrNull() ?: return null
        val res = resolve(s, n.id, fromServer, settings, caps) ?: return null
        val m = res.loaded.item
        val dur = res.src.durationMs ?: m.durationMs
        val start = (ResumePolicy.start(ResumePolicy.AUTO, m.resumePositionMs, dur, nextMode(settings)) as? StartDecision.At)?.positionMs ?: return null
        if (start > 0L) return null
        val attempts = PlaybackDecider.plan(DecisionInput(s.server.kind, res.src, res.audio, res.subtitle, caps, settings.playback, settings.audio, settings.subtitles, local, quality))
        val a = attempts.firstOrNull()?.takeIf { it.method == PlayMethod.DIRECT_PLAY && it.burnSubtitle == null } ?: return null
        val req = StreamRequest(res.loaded, res.src, a, res.audio, res.subtitle, 0L, newId(), local)
        if (r.preflight(s, req).isFailure) return null
        val sp = runCatching { r.stream(s, req) }.getOrNull()?.takeIf { it.method == PlayMethod.DIRECT_PLAY && it.startOffsetMs == 0L } ?: return null
        if (r.streamHeaders(s, req) != headers()) return null
        return Prepared(n.id, res, attempts, sp, 0L)
    }
}
}
