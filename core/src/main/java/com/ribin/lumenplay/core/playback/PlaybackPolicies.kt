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

    /** The button stays up for the first [BUTTON_WINDOW_MS] (on the clock, at [speed]) of the marker (OSD shows it longer). */
    fun buttonVisible(prompt: SkipPrompt, positionMs: Long, speed: Float = 1f): Boolean =
        !prompt.auto && positionMs - prompt.marker.startMs < PlaybackSpeed.mediaMs(BUTTON_WINDOW_MS, speed)

    fun runsToEnd(m: Marker, durationMs: Long?): Boolean =
        m.final || (durationMs != null && durationMs - m.endMs < 15_000L)

    /** Where to jump. Credits that run to the end → the end (finishing the item). */
    fun target(m: Marker, durationMs: Long?): Long = if (durationMs != null && m.endMs > durationMs) durationMs else m.endMs
}

/**
 * When the "Up Next" countdown appears: at the start of end credits if the server marks them,
 * else [countdownSec] + 20 s before the end (at least 30 s), never in the first half. Those
 * seconds are the clock's: at a playback speed other than 1× the card's point moves with it.
 */
object UpNextPolicy {
    fun triggerAt(durationMs: Long, markers: List<Marker>, countdownSec: Int, speed: Float = 1f): Long {
        val credits = markers.filter { it.kind == MarkerKind.CREDITS && SkipPlanner.runsToEnd(it, durationMs) }
            .minByOrNull { it.startMs }
        val fallback = durationMs - PlaybackSpeed.mediaMs(maxOf(30_000L, (countdownSec + 20) * 1000L), speed)
        val at = credits?.startMs ?: fallback
        return at.coerceIn(durationMs / 2, (durationMs - 1_000L).coerceAtLeast(0L))
    }
}

/**
 * Held seek keys: for the first [RAMP_AFTER_MS] of a continuous hold the key repeats the user's
 * step at a steady [HOLD_STEP_MS] cadence (about as fast as quick tapping, no acceleration);
 * only then the step doubles every [DOUBLING_MS] from 30 s, capped at a twelfth of the title
 * (≥ 5 min), so a 2 h film can still be crossed in seconds while presses and short holds stay
 * precise. Steps of 30 s and more are whole 10 s. Separate presses never ramp ([SeekHold]);
 * rapid taps have their own rule ([TapSeek]).
 * Pure (JVM-tested; shared cases in spec/cases/seek-ramp.json).
 */
object SeekRamp {
    /** How long a seek key must be held continuously before the seek speeds up. */
    const val RAMP_AFTER_MS = 3_000L
    const val DOUBLING_MS = 1_250.0
    /** Before [RAMP_AFTER_MS], a held key repeats the user's step this often. */
    const val HOLD_STEP_MS = 250L
    private const val RAMP_START_MS = 30_000.0
    private const val MIN_CAP_MS = 5 * 60_000L
    private const val NO_DURATION_CAP_MS = 10 * 60_000L

    /** Once ramping, the step rate the discrete curve was tuned for (one step per 150 ms). */
    const val STEP_INTERVAL_MS = 150.0

    /**
     * Continuous scrub speed for a held key, in media ms per real ms: the user's step per
     * [HOLD_STEP_MS] until [RAMP_AFTER_MS], then the [stepMs] curve spread over its step interval
     * (no 10 s rounding), so holding glides instead of jumping. Capped like [stepMs].
     */
    fun speed(baseMs: Long, heldMs: Long, durationMs: Long): Double {
        if (heldMs < RAMP_AFTER_MS) return baseMs.toDouble() / HOLD_STEP_MS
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

/**
 * Tells a held seek key from separate presses using key-repeat information only — never the
 * time between presses. A key-down that is not a repeat is a fresh press: exactly one step of the
 * user's setting, and the hold clock restarts, so quick double / triple presses add up linearly.
 * Repeats in the same direction continue the hold ([heldMs] grows; [SeekRamp] speeds up only
 * after [SeekRamp.RAMP_AFTER_MS]). A release ([keyUp]) ends it; a key-down of the other
 * direction starts over. Android feeds `KeyEvent.repeatCount > 0`; tv/web (port in
 * tv/web/src/policies.ts) feeds `KeyboardEvent.repeat` or "no key-up since the last key-down".
 */
class SeekHold {
    private var dir = 0
    private var startAt = 0L
    private var lastStepAt = 0L

    /**
     * A seek key-down in direction [dir] (−1 / +1). True when it continues a hold; false for a
     * fresh press (the caller moves once by the user's step).
     */
    fun keyDown(dir: Int, repeat: Boolean, now: Long): Boolean {
        if (repeat && dir == this.dir) return true
        // a fresh press, or a repeat of the other direction / with no press seen: start over
        this.dir = dir
        startAt = now
        lastStepAt = now
        return false
    }

    /** The key came up: the hold and its acceleration end. */
    fun keyUp() { dir = 0 }

    /** How long the current seek key has been held down continuously (0 when released). */
    fun heldMs(now: Long): Long = if (dir != 0) now - startAt else 0L

    /**
     * Discrete stepping (tv/web): how far this key-down moves. A fresh press = [baseMs]; a repeat
     * = [baseMs] at most every [SeekRamp.HOLD_STEP_MS] until [SeekRamp.RAMP_AFTER_MS], then
     * [SeekRamp.stepMs] at most every [SeekRamp.STEP_INTERVAL_MS]; 0 = too soon after the last
     * step (key-repeat rates differ between remotes and keyboards).
     */
    fun press(dir: Int, repeat: Boolean, now: Long, baseMs: Long, durationMs: Long): Long {
        if (!keyDown(dir, repeat, now)) return baseMs
        val held = heldMs(now)
        val every = if (held < SeekRamp.RAMP_AFTER_MS) SeekRamp.HOLD_STEP_MS else SeekRamp.STEP_INTERVAL_MS.toLong()
        if (now - lastStepAt < every) return 0L
        lastStepAt = now
        return SeekRamp.stepMs(baseMs, held, durationMs)
    }
}

/**
 * Rapid tapping of a seek key seeks further the more you tap: presses 1–4 of a streak move the
 * user's step (10 s by default), and every 4 further presses the step doubles (5–8 → 20 s,
 * 9–12 → 40 s, 13–16 → 80 s, 17–20 → 160 s, …), capped at [CAP_MS] (never below the user's step). A streak is
 * fresh presses ([SeekHold]: not key repeats) in the same direction, each within [GAP_MS] of the
 * previous one; the other direction, a longer pause, a hold or any other key starts over.
 * Held keys are untouched ([SeekRamp]). Pure (JVM-tested; shared cases in spec/cases/tap-seek.json;
 * TypeScript twin in tv/web/src/policies.ts).
 */
object TapSeek {
    /** The longest gap between two key-downs that still continues a streak. */
    const val GAP_MS = 600L
    /** The largest step a streak reaches (5 min). */
    const val CAP_MS = 5 * 60_000L

    /** The step of the [press]-th (1-based) press of a streak, for the user's [baseMs] step. */
    fun stepMs(baseMs: Long, press: Int): Long {
        val doublings = ((maxOf(press, 1) - 1) / 4).coerceAtMost(20) // (2^20 × any step is past the cap)
        return minOf(baseMs shl doublings, maxOf(CAP_MS, baseMs))
    }
}

/** Counts a rapid-tap streak of seek presses ([TapSeek]). */
class TapStreak {
    private var dir = 0
    private var count = 0
    private var lastAt = 0L

    /** A fresh seek press in direction [dir] (−1 / +1) at [now]: its 1-based place in the streak. */
    fun press(dir: Int, now: Long): Int {
        count = if (dir == this.dir && count > 0 && now - lastAt in 0..TapSeek.GAP_MS) count + 1 else 1
        this.dir = dir
        lastAt = now
        return count
    }

    /** How far the press moves: [TapSeek.stepMs] of its place in the streak. */
    fun step(dir: Int, now: Long, baseMs: Long): Long = TapSeek.stepMs(baseMs, press(dir, now))

    /** A hold or another key: the next press starts a new streak. */
    fun reset() { dir = 0; count = 0 }
}
