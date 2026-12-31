package com.ribin.lumenplay.ui.player

import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.playback.PlaybackSpeed
import com.ribin.lumenplay.core.player.PlayerUi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * The playing title's speed (OSD → Speed): what was chosen, whether the audio allows it, and
 * the phone's hold for 2×. Outlives engines and streams, so an audio switch, a quality change, a
 * reconnect or another server's copy plays on at it; the next episode of the show keeps it, any
 * other title starts at 1× ([PlaybackSpeed.carry]). Trailers have no speed control. In a Watch
 * together group everyone plays at 1×: the control is dimmed, and only the group's own small
 * corrections ([trim]) reach the engine — never the chip, nor what is remembered.
 */
class SpeedControl(
    private val ui: MutableStateFlow<PlayerUi>,
    private val trailer: Boolean,
    /** Set the live engine's speed (none = a no-op; a new engine starts at [effective]). */
    private val apply: (Float) -> Unit,
    private val notice: (String) -> Unit,
    /** The speed the title runs at changed (Up Next's point depends on it). */
    private val changed: () -> Unit,
) {
    private var chosen = PlaybackSpeed.NORMAL
    private var item: MediaItem? = null
    private var blocked: String? = null
    private var held = false
    private var group = false
    private var trim = PlaybackSpeed.NORMAL

    init {
        if (trailer) ui.update { it.copy(speedOffered = false) }
    }

    /** What the engine should play at now. */
    val effective: Float get() = when {
        blocked != null || trailer -> PlaybackSpeed.NORMAL
        group -> trim
        held -> HOLD
        else -> chosen
    }

    fun newTitle(m: MediaItem) {
        chosen = PlaybackSpeed.carry(chosen, item, m)
        item = m
        blocked = null // (its tracks say)
        publish()
    }

    fun set(speed: Float) {
        if (trailer || refused()) return
        chosen = speed
        publish()
    }

    /** < / > on a keyboard: one choice slower / faster, said on screen. */
    fun step(dir: Int) {
        if (trailer || refused()) return
        set(PlaybackSpeed.step(chosen, dir))
        notice("Speed ${PlaybackSpeed.label(chosen)}")
    }

    /** In a group (or not any more): the user's speed goes back to 1× and stays there. */
    fun inGroup(on: Boolean) {
        if (on == group || trailer) return
        group = on
        chosen = PlaybackSpeed.NORMAL
        trim = PlaybackSpeed.NORMAL
        held = false
        publish()
    }

    /** The group catches up / slows down by a few percent. */
    fun trim(rate: Float) {
        if (!group) return
        trim = rate
        apply(effective)
    }

    /** The audio takes a few percent more or less (not [blocked]). */
    val canTrim: Boolean get() = !trailer && blocked == null

    private val reason: String? get() = if (group) PlaybackSpeed.GROUP else blocked

    /** The control is dimmed: say why. True = the speed can't change now. */
    fun refused(): Boolean {
        notice(reason ?: return false)
        return true
    }

    /** The stream's tracks are known: [reason] = why their speed can't change (null = it can). */
    fun onTracks(reason: String?) {
        if (reason != null && blocked == null && chosen != PlaybackSpeed.NORMAL) notice(reason)
        blocked = reason
        publish()
    }

    /** Phone: a finger held on the picture plays at 2× until it lifts. False = it can't now. */
    fun hold(on: Boolean): Boolean {
        if (on && (trailer || group || blocked != null)) return false
        held = on
        apply(effective)
        return true
    }

    /** The player reports the speed it really runs at (the audio path may have fallen back). */
    fun onActual(speed: Float) {
        if (held || group || speed == ui.value.speed) return
        ui.update { it.copy(speed = speed) }
        changed()
    }

    private fun publish() {
        val speed = if (blocked != null) PlaybackSpeed.NORMAL else chosen
        val moved = ui.value.speed != speed
        if (moved || ui.value.speedBlocked != reason) ui.update { it.copy(speed = speed, speedBlocked = reason) }
        apply(effective)
        if (moved) changed()
    }

    companion object {
        const val HOLD = 2f
    }
}
