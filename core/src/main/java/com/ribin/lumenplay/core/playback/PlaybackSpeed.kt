package com.ribin.lumenplay.core.playback

import com.ribin.lumenplay.core.library.TitleIdentity
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType

/**
 * Playback speed (OSD → Speed), pure: the choices, their labels, one step slower / faster, and
 * the maths between media time and the clock. Positions and durations are always media time;
 * at 2× one minute of media passes in 30 s on the clock. The web app mirrors this in
 * `playbackSpeed.ts` (`spec/cases/playback-speed.json` binds both).
 */
object PlaybackSpeed {
    const val NORMAL = 1f
    val OPTIONS: List<Float> = listOf(0.75f, NORMAL, 1.25f, 1.5f, 1.75f, 2f)

    /** "1×", "1.5×", "0.75×" (the chip). */
    fun label(speed: Float): String = "${if (speed % 1f == 0f) speed.toInt().toString() else speed.toString()}×"

    /** The sheet's row: "1× (Normal)", "1.5×". */
    fun rowLabel(speed: Float): String = if (speed == NORMAL) "${label(speed)} (Normal)" else label(speed)

    /** One choice slower ([dir] < 0) or faster; stays at the ends. */
    fun step(speed: Float, dir: Int): Float =
        if (dir < 0) OPTIONS.lastOrNull { it < speed } ?: OPTIONS.first() else OPTIONS.firstOrNull { it > speed } ?: OPTIONS.last()

    /** How long [mediaMs] of media takes on the clock at [speed]. */
    fun wallMs(mediaMs: Long, speed: Float): Long = if (speed == NORMAL) mediaMs else (mediaMs / speed.toDouble()).toLong()

    /** How much media passes in [wallMs] on the clock at [speed]. */
    fun mediaMs(wallMs: Long, speed: Float): Long = if (speed == NORMAL) wallMs else (wallMs * speed.toDouble()).toLong()

    /**
     * The speed [next] starts at after [current] played at [speed]: kept for the same title
     * (another server's copy) and for another episode of the same show; else 1×.
     */
    fun carry(speed: Float, current: MediaItem?, next: MediaItem): Float =
        if (goesOn(current, next)) speed else NORMAL

    /** [next] is the same title or another episode of the show: what was set in the player (speed, quality) stays. */
    fun goesOn(current: MediaItem?, next: MediaItem): Boolean =
        current != null && (current.key == next.key || TitleIdentity.same(current, next) || sameShow(current, next))

    private fun sameShow(a: MediaItem, b: MediaItem): Boolean {
        if (a.type != MediaType.EPISODE || b.type != MediaType.EPISODE) return false
        if (a.server == b.server && a.seriesId != null && b.seriesId != null) return a.seriesId == b.seriesId
        return TitleIdentity.sameName(a.seriesTitle, b.seriesTitle)
    }

    /** Why the speed can't change: [codec] ("TrueHD") only passes through to the TV / receiver as it is. */
    fun blockedReason(codec: String): String = "This device can't change the speed of $codec audio"

    /** Why the speed can't change in a Watch together group (web playerSpeed.ts GROUP_SPEED). */
    const val GROUP = "Everyone watches at 1× while you watch together"
}
