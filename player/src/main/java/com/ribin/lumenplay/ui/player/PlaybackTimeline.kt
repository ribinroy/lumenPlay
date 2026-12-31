package com.ribin.lumenplay.ui.player

import com.ribin.lumenplay.core.player.NowPlaying
import com.ribin.lumenplay.core.player.SleepController
import com.ribin.lumenplay.core.player.UpNextController
import com.ribin.lumenplay.core.player.PlayerUi
import com.ribin.lumenplay.core.player.UpNextUi
import com.ribin.lumenplay.core.player.PlayerLog
import androidx.media3.common.Player
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.playback.Marker
import com.ribin.lumenplay.core.playback.SkipPlanner
import com.ribin.lumenplay.core.playback.SleepOption
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * What happens along the playing title's timeline, once per ticker step: skip markers (the
 * button, or auto-skip once per marker), the sleep timer (fade-out, then expiry) and the Up
 * Next card / countdown (with the next episode's pre-buffer). State goes into [ui].
 */
class PlaybackTimeline(
    private val ui: MutableStateFlow<PlayerUi>,
    private val now: NowPlaying,
    private val upNext: UpNextController<MediaItem>,
    private val host: Host,
    clock: () -> Long,
) {
    /** The player around the timeline. */
    interface Host {
        val player: Player?

        /** In a Watch together group: nobody is skipped by a setting of one of them (the button, for everyone). */
        val together: Boolean get() = false
        fun durationMs(): Long
        fun seekTo(targetMs: Long)
        fun notice(text: String)
        fun playNext()
        fun prepareNext(n: MediaItem)
        fun cancelPrepared()
        /** The sleep timer ran out: pause and hand back to Home. */
        fun sleepExpire()
    }

    private val sleepTimer = SleepController(clock)
    private val autoSkipped = HashSet<Marker>()

    /** A new title: its markers may auto-skip again. */
    fun newTitle() = autoSkipped.clear()

    fun tick(positionMs: Long, dtMs: Long, playing: Boolean) {
        tickSkip(positionMs)
        tickSleep(positionMs)
        tickUpNext(positionMs, dtMs, playing)
    }

    private fun tickSkip(pos: Long) {
        val it0 = now.item ?: return
        val d = host.durationMs().takeIf { it > 0 }
        val prompt = SkipPlanner.active(it0.markers, pos, now.settings.playback, upNext.next != null, d)
            ?.let { if (it.auto && host.together) it.copy(auto = false) else it }
        if (prompt != null && prompt.auto) {
            if (autoSkipped.add(prompt.marker)) {
                host.seekTo(SkipPlanner.target(prompt.marker, d))
                host.notice("Skipped ${prompt.marker.kind.name.lowercase()}")
            }
            if (ui.value.skip != null) ui.update { it.copy(skip = null) }
            return
        }
        val marker = prompt?.marker
        val inWindow = prompt != null && SkipPlanner.buttonVisible(prompt, pos, ui.value.speed)
        if (marker != ui.value.skip || inWindow != ui.value.skipInWindow) ui.update { it.copy(skip = marker, skipInWindow = inWindow) }
    }

    /** OSD → Sleep: start [option] at [positionMs] (full volume again). */
    fun setSleep(option: SleepOption, positionMs: Long) {
        host.player?.volume = 1f
        val left = sleepTimer.set(option, positionMs, host.durationMs(), ui.value.speed)
        ui.update { it.copy(sleep = option, sleepLeftMs = left, sleepExpired = false) }
        if (option != SleepOption.OFF) {
            host.notice("Sleep timer: ${option.label(ui.value.item?.type == MediaType.EPISODE).lowercase()}")
        }
    }

    /** Fade the audio out over the last 10 s, then pause and hand back to Home. */
    private fun tickSleep(pos: Long) {
        val p = host.player ?: return
        val cur = ui.value
        when (val t = sleepTimer.tick(cur.sleep, cur.sleepExpired, pos, host.durationMs(), cur.sleepLeftMs, cur.speed)) {
            null -> Unit
            is SleepController.Tick.Expired -> {
                p.volume = t.volume
                PlayerLog.i { "sleep timer expired (${cur.sleep}) at ${pos}ms" }
                host.sleepExpire()
            }
            is SleepController.Tick.Running -> {
                p.volume = t.volume
                if (t.publish) ui.update { it.copy(sleepLeftMs = t.leftMs) }
            }
        }
    }

    private fun tickUpNext(pos: Long, dt: Long, playing: Boolean) {
        val playback = now.settings.playback
        val auto = playback.autoPlayNext
        val cur = ui.value.upNext
        val step = upNext.tick(
            positionMs = pos, dtMs = dt, playing = playing, cardShown = cur != null,
            // sleeping at the end of this item: no Up Next countdown (and nothing queued)
            sleepAtEnd = ui.value.sleep == SleepOption.END_OF_ITEM,
            autoPlay = auto, countdownMs = playback.autoPlayCountdownSec * 1000L,
        )
        if (step == UpNextController.Step.Off) {
            if (cur != null) ui.update { it.copy(upNext = null) }
            host.cancelPrepared()
            return
        }
        // in the card's window: queue the next episode behind this one (no-op once queued)
        upNext.next?.let { n -> if (auto) host.prepareNext(n) }
        when (step) {
            is UpNextController.Step.Show -> ui.update { it.copy(upNext = UpNextUi(step.next, step.totalMs, step.totalMs, auto)) }
            is UpNextController.Step.Count -> if (cur != null) ui.update { it.copy(upNext = cur.copy(remainingMs = step.remainingMs)) }
            UpNextController.Step.PlayNext -> host.playNext()
            else -> Unit
        }
    }
}
