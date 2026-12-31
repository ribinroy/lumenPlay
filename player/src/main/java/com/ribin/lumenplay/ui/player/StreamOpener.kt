package com.ribin.lumenplay.ui.player

import com.ribin.lumenplay.core.player.NetworkRecovery
import com.ribin.lumenplay.core.player.NowPlaying
import com.ribin.lumenplay.core.player.PlaybackSession
import com.ribin.lumenplay.core.player.ProgressReporter
import com.ribin.lumenplay.core.player.PlayerUi
import com.ribin.lumenplay.core.player.PlayerLog
import androidx.annotation.OptIn
import androidx.media3.common.PlaybackException
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.playback.ReportState
import com.ribin.lumenplay.core.playback.NetworkRetry
import com.ribin.lumenplay.core.playback.PlayMethod
import com.ribin.lumenplay.core.playback.PlaybackAttempt
import com.ribin.lumenplay.core.playback.PlaybackDecider
import com.ribin.lumenplay.core.playback.PlaybackSource
import com.ribin.lumenplay.core.playback.ServerRefusedException
import com.ribin.lumenplay.core.playback.StreamRequest
import com.ribin.lumenplay.core.playback.StreamSpec
import com.ribin.lumenplay.core.playback.SubtitleTrack
import com.ribin.lumenplay.core.playback.TechLines
import com.ribin.lumenplay.ui.player.engine.StreamEngine
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import okhttp3.Interceptor
import java.util.UUID

/**
 * Opens [NowPlaying]'s title as a stream: walks the playback plan (direct play → direct
 * stream → transcode → best effort) until the server hands out a stream, switches to the next
 * method on a player error, reconnects after network failures (backoff via
 * [NetworkRecovery]), applies track changes in-stream or by re-planning, and owns the
 * server-side session bits (Plex transcode session, extra stream headers).
 *
 * Every open goes through [PlaybackSession]: it replaces the open in flight (the latest
 * request wins, one engine), is held back while the app is in the background, and starts at
 * a seek made meanwhile.
 */
@OptIn(UnstableApi::class)
class StreamOpener<E : StreamEngine>(
    private val now: NowPlaying,
    private val playback: PlaybackSession<E>,
    private val progress: ProgressReporter,
    private val ui: MutableStateFlow<PlayerUi>,
    clock: () -> Long,
    private val notice: (String) -> Unit,
    private val fail: (String) -> Unit,
    /** A stream is open (the ticker starts). */
    private val opened: () -> Unit,
) {
    private var attempts: List<PlaybackAttempt> = emptyList()
    private var attemptIndex = 0
    private var lastFailure: String? = null
    private var tracksApplied = false

    /** The stream open now (null before the first open / after a server switch). */
    var spec: StreamSpec? = null
        private set

    /** Plex transcode session of the open stream (sent with Plex requests; ended on stop). */
    @Volatile var plexStreamSession: String? = null
        private set

    /** Extra headers the open stream's requests need (read per request by [headersInterceptor]). */
    @Volatile var extraHeaders: Map<String, String> = emptyMap()
        private set

    private val network = NetworkRecovery(clock)
    /** The open in flight is a reconnect (its wait counts as "reconnecting" on screen). */
    private var reconnectJob: Job? = null

    /** Plan [startMs]'s attempts afresh and open the first that works. */
    fun play(startMs: Long) {
        attempts = PlaybackDecider.plan(now.decisionInput())
        attemptIndex = 0
        lastFailure = null
        launchOpen(startMs, playWhenReady = true)
    }

    fun launchOpen(posMs: Long, playWhenReady: Boolean, reconnecting: Boolean = false, delayMs: Long = 0L): Job? =
        playback.open(posMs, delayMs, afterDelay = ::stopPlexTranscode) { startAttempt(this, playWhenReady, reconnecting) }

    private suspend fun startAttempt(open: PlaybackSession<E>.Open, playWhenReady: Boolean, reconnecting: Boolean) {
        val s = now.session ?: return
        val r = now.repo ?: return
        val it0 = now.item ?: return
        val src = now.source ?: return
        var posMs = open.target()
        ui.update { it.copy(buffering = true) }
        while (attemptIndex < attempts.size) {
            val attempt = attempts[attemptIndex]
            val sid = newId()
            val req = StreamRequest(it0, src, attempt, now.audio, now.subtitle, posMs, sid, now.isLocal())
            val pre = r.preflight(s, req)
            val built = pre.mapCatching { r.stream(s, req) }
            // replaced by a newer open (or the screen left) while the server answered: stop here,
            // before touching shared state (the client calls wrap errors in Result, so a
            // cancellation can come back as an ordinary "attempt failed" and must not be
            // counted); backgrounded meanwhile: no decoder, no playback until onStart
            if (!open.stillWanted(posMs)) return
            val sp = built.getOrNull()
            if (sp == null) {
                // server unreachable while reconnecting: wait and try the same plan again
                val err = built.exceptionOrNull()
                if (reconnecting && err !is ServerRefusedException && NetworkRetry.isTransient(null, err)) {
                    reconnect(posMs, playWhenReady)
                    return
                }
                lastFailure = err?.let(PlayerText::friendly)
                PlayerLog.w { "attempt ${attempt.method} unavailable: ${err?.message}" }
                attemptIndex++
                continue
            }
            // the user seeked while this stream was being resolved: a stream that starts at a
            // server-side offset must be asked for again at the new position; others just open there
            val seekTo = open.seekSince(posMs)
            if (seekTo != null) {
                PlayerLog.i { "seek ${posMs}ms → ${seekTo}ms arrived while opening (${sp.method}${if (sp.seekByRestart) ", re-resolving" else ""})" }
                posMs = seekTo
                if (sp.seekByRestart) {
                    // same attempt, new start position (end the server transcode just started for the old one)
                    if (sp.method != PlayMethod.DIRECT_PLAY) { plexStreamSession = sid; stopPlexTranscode() }
                    continue
                }
            }
            plexStreamSession = if (sp.method == PlayMethod.DIRECT_PLAY) null else sid
            if (sp.sessionId != null && sp.method != PlayMethod.DIRECT_PLAY) progress.adoptSessionId(sp.sessionId!!)
            spec = sp
            val e = open.obtainEngine() // (consumes the seek it now honours)
            extraHeaders = r.streamHeaders(s, req)
            tracksApplied = false
            e.open(sp, posMs - sp.startOffsetMs, playWhenReady, subtitleFor(attempt), now.audio)
            ui.update { it.copy(tech = TechLines.describe(s.server.kind, src, attempt, now.caps), stats = statsLine(src, attempt), subtitleBurned = attempt.burnSubtitle != null) }
            if (attemptIndex > 0 && lastFailure != null) {
                notice(if (attempt.bestEffort) "Playing the original file — ${lastFailure!!.removeSuffix(".")}" else "Switched to ${attempt.method.label}")
            }
            PlayerLog.i { "playing ${sp.method} at ${posMs}ms reasons=${attempt.reasons} bestEffort=${attempt.bestEffort}" }
            opened()
            return
        }
        fail(lastFailure ?: "This video can't be played on this device.")
    }

    /** Take over the pre-buffered next episode's plan and stream (already queued in the engine). */
    fun adopt(p: Prepared): PlaybackAttempt {
        attempts = p.attempts
        attemptIndex = 0
        lastFailure = null
        spec = p.spec
        plexStreamSession = null
        tracksApplied = false
        return attempts[0]
    }

    /** Settings → Playback stats line for [a] (null when the setting is off). */
    fun statsLine(src: PlaybackSource, a: PlaybackAttempt): String? =
        if (now.settings.playback.showPlaybackStats) PlayerText.stats(src, a, now.audio) else null

    /** The subtitle the player itself renders for this attempt (burned-in ones are in the picture). */
    fun subtitleFor(a: PlaybackAttempt): SubtitleTrack? = if (a.burnSubtitle != null) null else now.subtitle

    /** The stream's tracks are known: map the chosen audio / subtitle onto them (once per open). */
    fun onTracksChanged(e: E, tracks: Tracks) {
        val a = attempts.getOrNull(attemptIndex) ?: return
        if (tracksApplied || tracks.groups.isEmpty()) return
        tracksApplied = true
        val ok = e.applyTracks(tracks, now.audio, subtitleFor(a))
        if (!ok) PlayerLog.w { "track mapping incomplete (audio=${now.audio?.id} sub=${now.subtitle?.id})" }
    }

    /** Playing again: the network is fine. */
    fun onReady() {
        network.healthy()
        setReconnecting(false)
    }

    /** The loader reports network trouble ([trouble]) or that it cleared. */
    fun onNetworkTrouble(trouble: Boolean) {
        if (trouble) { network.trouble(); setReconnecting(true) }
        else if (reconnectJob?.isActive != true) { network.cleared(); setReconnecting(false) }
    }

    /** Adds [extraHeaders] to the stream's requests to the current server. */
    fun headersInterceptor(): Interceptor = PlayerHttp.headersFor({ now.session?.baseUrl }, { extraHeaders })

    /** A player error at [pos]: reconnect, switch to the next method, or give up. */
    fun handleError(error: PlaybackException, pos: Long, playWhenReady: Boolean) {
        PlayerLog.w(error) { "player error ${error.errorCodeName} on ${spec?.method}" }
        if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
            launchOpen(pos, playWhenReady = true)
            return
        }
        if (PlayerText.isNetwork(error)) {
            // the loader already retried the same URL; re-resolve it (new session / URL) at the
            // exact position, with backoff, until the give-up window ends
            reconnect(pos, playWhenReady)
            return
        }
        lastFailure = PlayerText.friendly(error)
        if (attemptIndex < attempts.lastIndex) {
            attemptIndex++
            notice("Switching to ${attempts[attemptIndex].method.label.lowercase()}…")
            launchOpen(pos, playWhenReady = true)
        } else {
            fail(lastFailure ?: "Playback failed.")
        }
    }

    /** Re-open the stream at [pos] after a network failure (backoff; error after [NetworkRetry.GIVE_UP_MS]). */
    private fun reconnect(pos: Long, playWhenReady: Boolean) {
        // in the background: no retries, just remember where to re-open (the session holds it)
        if (playback.stopped) { launchOpen(pos, playWhenReady); return }
        val failingFor = network.failingForMs()
        val wait = network.nextDelayMs()
        if (wait == null) {
            setReconnecting(false)
            return fail("Lost the connection to the server.")
        }
        PlayerLog.i { "reconnect #${network.retries} in ${wait}ms at ${pos}ms (failing for ${failingFor}ms)" }
        setReconnecting(true)
        // (the reconnect is the open in flight: a newer open — a reload, a restore — replaces it)
        reconnectJob = launchOpen(pos, playWhenReady, reconnecting = true, delayMs = wait)
    }

    private fun setReconnecting(on: Boolean) {
        if (ui.value.reconnecting != on) ui.update { it.copy(reconnecting = on) }
    }

    /** New audio / subtitle: switch inside the current stream when it can (direct play), else re-plan at [pos]. */
    fun applyOrReload(e: E, pos: Long) {
        val sp = spec ?: return
        val replan = PlaybackDecider.plan(now.decisionInput())
        val sub = now.subtitle
        val inStream = sp.method == PlayMethod.DIRECT_PLAY && replan.first().method == PlayMethod.DIRECT_PLAY &&
            (sub == null || !sub.external || sp.sidecars.any { it.trackId == sub.id })
        if (inStream && e.applyTracks(e.currentTracks, now.audio, sub)) return
        val wasPlaying = e.playWhenReady
        stopPlexTranscode()
        attempts = replan
        attemptIndex = 0
        launchOpen(pos, wasPlaying)
    }

    /** What the next progress report says (null while nothing is open); built now, so positions are current. */
    fun report(playSessionId: String, positionMs: Long, paused: Boolean, buffering: Boolean = false): ReportState? {
        val it0 = now.item ?: return null
        val src = now.source ?: return null
        val sp = spec ?: return null
        return ReportState(
            itemId = it0.item.id,
            mediaSourceId = src.id,
            playSessionId = playSessionId,
            positionMs = positionMs,
            paused = paused,
            method = sp.method,
            audioIndex = now.audio?.serverIndex,
            subtitleIndex = now.subtitle?.serverIndex,
            durationMs = src.durationMs ?: it0.item.durationMs,
            buffering = buffering,
        )
    }

    /** Another server takes over: no stream, no network trouble carried over. */
    fun switchedServer() {
        spec = null
        network.healthy()
        setReconnecting(false)
    }

    /** Plex: end a server transcode we started. */
    fun stopPlexTranscode() {
        val sid = plexStreamSession ?: return
        val s = now.session ?: return
        val c = now.client ?: return
        if (s.server.kind != ServerKind.PLEX) return
        plexStreamSession = null
        PlayerHttp.stopPlexTranscode(c, s, sid)
    }

    companion object {
        fun newId() = UUID.randomUUID().toString().replace("-", "").take(20)
    }
}
