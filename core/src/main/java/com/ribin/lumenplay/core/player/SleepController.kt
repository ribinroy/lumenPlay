package com.ribin.lumenplay.core.player

import com.ribin.lumenplay.core.playback.SleepOption
import com.ribin.lumenplay.core.playback.SleepTimer

/**
 * The sleep timer's running state (its deadline) and per-tick decisions: the fade-out volume,
 * when the chip's minutes change, and when it runs out. Pure (the clock is injected).
 */
class SleepController(private val clock: () -> Long) {
    private var deadline: Long? = null

    /** Start [option] now. Returns its time left (null = off / until the item ends). */
    fun set(option: SleepOption, positionMs: Long, durationMs: Long, speed: Float = 1f): Long? {
        val now = clock()
        deadline = SleepTimer.deadline(option, now)
        return SleepTimer.remainingMs(option, deadline, now, positionMs, durationMs, speed)
    }

    sealed interface Tick {
        /** Ran out (at [volume]): pause and hand back to Home. */
        data class Expired(val volume: Float) : Tick
        /** Still running: set [volume]; publish [leftMs] when [publish] (whole minutes changed, or fading). */
        data class Running(val volume: Float, val leftMs: Long?, val publish: Boolean) : Tick
    }

    /** One tick at [positionMs]; [shownLeftMs] is what the chip shows now. Null when off / already expired. */
    fun tick(option: SleepOption, expired: Boolean, positionMs: Long, durationMs: Long, shownLeftMs: Long?, speed: Float = 1f): Tick? {
        if (option == SleepOption.OFF || expired) return null
        val left = SleepTimer.remainingMs(option, deadline, clock(), positionMs, durationMs, speed)
        if (SleepTimer.expired(option, left)) return Tick.Expired(SleepTimer.volume(left))
        // the chip shows whole minutes: only publish when that changes (or inside the fade)
        val publish = shownLeftMs == null || left == null || shownLeftMs / 60_000L != left / 60_000L || left < SleepTimer.FADE_MS
        return Tick.Running(SleepTimer.volume(left), left, publish)
    }
}
