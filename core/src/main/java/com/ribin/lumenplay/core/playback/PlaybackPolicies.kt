package com.ribin.lumenplay.core.playback

import com.ribin.lumenplay.core.prefs.PlaybackSettings
import com.ribin.lumenplay.core.prefs.ResumeMode
import com.ribin.lumenplay.core.prefs.SkipMode

/** Where playback starts. */
sealed interface StartDecision {
    data class At(val positionMs: Long) : StartDecision
    /** Show "Resume from X / Start over" first (Settings → Resume = Ask). */
    data class Ask(val resumeMs: Long) : StartDecision
}

/**
 * Resume handling (pure). The route's `pos` is either an explicit position (the caller already
 * chose "Resume" or "Play from start") or [AUTO], which applies Settings → Resume to the
 * server's saved position.
 */
object ResumePolicy {
    /** Route value meaning "use the saved position and the Resume preference". */
    const val AUTO = -1L

    /** Positions closer than this to the start are not worth resuming. */
    const val MIN_RESUME_MS = 10_000L

    fun start(requestedMs: Long, savedMs: Long, durationMs: Long?, mode: ResumeMode): StartDecision {
        if (requestedMs >= 0L) return StartDecision.At(clamp(requestedMs, durationMs))
        val resume = resumable(savedMs, durationMs) ?: return StartDecision.At(0L)
        return when (mode) {
            ResumeMode.RESUME -> StartDecision.At(resume)
            ResumeMode.START_OVER -> StartDecision.At(0L)
            ResumeMode.ASK -> StartDecision.Ask(resume)
        }
    }

    /** The saved position if it is worth resuming (not ~0, not in the last 5 % / 30 s). */
    fun resumable(savedMs: Long, durationMs: Long?): Long? {
        if (savedMs < MIN_RESUME_MS) return null
        val d = durationMs ?: return savedMs
        if (d <= 0L) return savedMs
        if (savedMs >= d - 30_000L || savedMs >= d * 95 / 100) return null
        return savedMs
    }

    private fun clamp(ms: Long, durationMs: Long?): Long {
        val d = durationMs ?: return ms.coerceAtLeast(0L)
        // a position at/after the end would just finish immediately: start over instead
        return if (d > 0 && ms >= d - 5_000L) 0L else ms.coerceAtLeast(0L)
    }
}

/** What the skip button / auto-skip should do right now. */
data class SkipPrompt(val marker: Marker, val auto: Boolean)

/**
 * Intro / credits / recap markers → skip button or auto-skip, honouring Settings → Skip intro
 * / credits / recap (pure). Credits that run to the end hand over to the Up Next countdown
 * when there is a next episode and auto-play is on (Plex behaviour).
 */
object SkipPlanner {
    /** Show the button for at most this long after the marker starts (then it fades out). */
    const val BUTTON_WINDOW_MS = 15_000L

    fun modeFor(kind: MarkerKind, p: PlaybackSettings): SkipMode = when (kind) {
        MarkerKind.INTRO -> p.skipIntro
        MarkerKind.CREDITS -> p.skipCredits
        MarkerKind.RECAP, MarkerKind.PREVIEW -> p.skipRecap
        MarkerKind.COMMERCIAL -> p.skipRecap
    }

    /**
     * The marker covering [positionMs] that should prompt / auto-skip, or null.
     * [hasUpNext]: credits are then left to the Up Next card instead.
     */
    fun active(markers: List<Marker>, positionMs: Long, p: PlaybackSettings, hasUpNext: Boolean, durationMs: Long?): SkipPrompt? {
        val m = markers.firstOrNull { positionMs >= it.startMs && positionMs < it.endMs - 500 } ?: return null
        if (m.kind == MarkerKind.CREDITS && hasUpNext && p.autoPlayNext && runsToEnd(m, durationMs)) return null
        return when (modeFor(m.kind, p)) {
            SkipMode.OFF -> null
            SkipMode.AUTO -> SkipPrompt(m, auto = true)
            SkipMode.BUTTON -> SkipPrompt(m, auto = false)
        }
    }

    /** The button stays up for the first [BUTTON_WINDOW_MS] of the marker (OSD shows it longer). */
    fun buttonVisible(prompt: SkipPrompt, positionMs: Long): Boolean =
        !prompt.auto && positionMs - prompt.marker.startMs < BUTTON_WINDOW_MS

    fun runsToEnd(m: Marker, durationMs: Long?): Boolean =
        m.final || (durationMs != null && durationMs - m.endMs < 15_000L)

    /** Where to jump. Credits that run to the end → the end (finishing the item). */
    fun target(m: Marker, durationMs: Long?): Long = if (durationMs != null && m.endMs > durationMs) durationMs else m.endMs
}

/**
 * When the "Up Next" countdown appears: at the start of end credits if the server marks them,
 * else [countdownSec] + 20 s before the end (at least 30 s), never in the first half.
 */
object UpNextPolicy {
    fun triggerAt(durationMs: Long, markers: List<Marker>, countdownSec: Int): Long {
        val credits = markers.filter { it.kind == MarkerKind.CREDITS && SkipPlanner.runsToEnd(it, durationMs) }
            .minByOrNull { it.startMs }
        val fallback = durationMs - maxOf(30_000L, (countdownSec + 20) * 1000L)
        val at = credits?.startMs ?: fallback
        return at.coerceIn(durationMs / 2, (durationMs - 1_000L).coerceAtLeast(0L))
    }
}

/**
 * Held seek keys accelerate exponentially: the first [RAMP_AFTER_MS] steps by the user's
 * setting, then the step doubles every [DOUBLING_MS] from 30 s, capped at a twelfth of the
 * title (≥ 5 min), so a 2 h film can be crossed in about ten seconds while short holds stay
 * precise. Steps of 30 s and more are whole 10 s. Pure (JVM-tested).
 */
object SeekRamp {
    const val RAMP_AFTER_MS = 600L
    const val DOUBLING_MS = 1_250.0
    private const val RAMP_START_MS = 30_000.0
    private const val MIN_CAP_MS = 5 * 60_000L
    private const val NO_DURATION_CAP_MS = 10 * 60_000L

    /** Steps per second the discrete curve was tuned for (one step per 150 ms). */
    const val STEP_INTERVAL_MS = 150.0

    /**
     * Continuous scrub speed for a held key, in media ms per real ms: the [stepMs] curve
     * spread over its step interval (no 10 s rounding), so holding glides instead of jumping.
     * Never slower than the user's step per interval; capped like [stepMs].
     */
    fun speed(baseMs: Long, heldMs: Long, durationMs: Long): Double {
        val ramp = RAMP_START_MS * Math.pow(2.0, (heldMs - RAMP_AFTER_MS) / DOUBLING_MS)
        val cap = maxOf(if (durationMs > 0) maxOf(MIN_CAP_MS, durationMs / 12) else NO_DURATION_CAP_MS, baseMs).toDouble()
        return ramp.coerceIn(baseMs.toDouble(), cap) / STEP_INTERVAL_MS
    }

    fun stepMs(baseMs: Long, heldMs: Long, durationMs: Long): Long {
        if (heldMs < RAMP_AFTER_MS) return baseMs
        val ramp = RAMP_START_MS * Math.pow(2.0, (heldMs - RAMP_AFTER_MS) / DOUBLING_MS)
        val cap = maxOf(if (durationMs > 0) maxOf(MIN_CAP_MS, durationMs / 12) else NO_DURATION_CAP_MS, baseMs)
        val step = ramp.toLong().coerceIn(baseMs, cap)
        return if (step >= 30_000L) step / 10_000L * 10_000L else step
    }
}
