package com.ribin.lumenplay.core.player

/**
 * Up Next for the current title: the next item, when its card appears, whether the user
 * dismissed it, and the auto-play countdown. Pure decision logic (the ViewModel shows the
 * card, pre-buffers and moves on); generic over the item so it is testable without a model.
 */
class UpNextController<T : Any> {
    /** The next item (null = none / not known yet). */
    var next: T? = null

    /** Position the card appears at (Long.MAX_VALUE = never). */
    var triggerAtMs: Long = Long.MAX_VALUE
        private set

    /** Back on the card / Up Next declined: no card, no auto-play for this title. */
    var dismissed: Boolean = false
        private set

    private var countdownLeftMs = 0L

    sealed interface Step<out T> {
        /** Not now: no card, nothing queued. */
        data object Off : Step<Nothing>
        /** Nothing to change this tick. */
        data object Hold : Step<Nothing>
        /** Show the card with a full countdown. */
        data class Show<T>(val next: T, val totalMs: Long) : Step<T>
        /** The countdown moved on. */
        data class Count(val remainingMs: Long) : Step<Nothing>
        /** The countdown ran out: move on to [next]. */
        data object PlayNext : Step<Nothing>
    }

    /** A new title: its own trigger point, no next item until looked up, not dismissed. */
    fun reset(triggerAtMs: Long) {
        this.triggerAtMs = triggerAtMs
        next = null
        dismissed = false
    }

    /** The same title's card point moved (another playback speed): dismissal and the countdown stay. */
    fun retrigger(triggerAtMs: Long) {
        this.triggerAtMs = triggerAtMs
    }

    fun dismiss() {
        dismissed = true
    }

    /** A seek to [targetMs]: back before the card's point re-arms it. True when it did. */
    fun seekedTo(targetMs: Long): Boolean {
        if (targetMs >= triggerAtMs) return false
        dismissed = false
        return true
    }

    /**
     * One player tick (every ~250 ms) at [positionMs], [dtMs] since the last one.
     * [cardShown]: the card is up now; [sleepAtEnd]: the sleep timer ends with this item (no
     * Up Next then); [countdownMs] 0 or more: the auto-play countdown length.
     */
    fun tick(positionMs: Long, dtMs: Long, playing: Boolean, cardShown: Boolean, sleepAtEnd: Boolean, autoPlay: Boolean, countdownMs: Long): Step<T> {
        if (sleepAtEnd) return Step.Off
        val n = next
        if (n == null || dismissed || positionMs < triggerAtMs) return Step.Off
        if (!cardShown) {
            countdownLeftMs = countdownMs
            return Step.Show(n, countdownMs)
        }
        if (!autoPlay || !playing) return Step.Hold
        countdownLeftMs -= dtMs
        return if (countdownLeftMs <= 0) Step.PlayNext else Step.Count(countdownLeftMs)
    }
}
