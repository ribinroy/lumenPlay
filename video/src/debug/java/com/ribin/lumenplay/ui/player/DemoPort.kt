package com.ribin.lumenplay.ui.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.watch.PlayerPort
import com.ribin.lumenplay.core.watch.PlayerView
import com.ribin.lumenplay.ui.together.rememberTogether

/**
 * Debug demo mode (nothing plays there): a pretend player the group drives, so the chip, the sheet
 * and the notices can be seen. [positionMs] runs while it plays.
 */
class DemoPort(override val item: MediaItem?, startMs: Long, private val setPlaying: (Boolean) -> Unit, private val say: (String) -> Unit, private val exit: () -> Unit) : PlayerPort {
    private var pos = startMs
    private var since = System.currentTimeMillis()
    private var on = true
    fun positionMs(): Long = if (on) pos + (System.currentTimeMillis() - since) else pos
    override fun view() = PlayerView(null, positionMs().toDouble(), (item?.durationMs ?: 0L).toDouble(), on, ready = true, canRate = true)
    private fun set(play: Boolean) { pos = positionMs(); since = System.currentTimeMillis(); on = play; setPlaying(play) }
    override fun play() = set(true)
    override fun pause() = set(false)
    override fun seek(ms: Long) { pos = ms; since = System.currentTimeMillis() }
    override fun rate(r: Float) = Unit
    override fun notice(text: String) = say(text)
    override fun open(item: MediaItem, startMs: Long) = seek(startMs)
    override fun close() = exit()
}

@Composable
fun rememberDemoPort(item: MediaItem?, start: Boolean, setPlaying: (Boolean) -> Unit, say: (String) -> Unit, exit: () -> Unit): DemoPort {
    val hub = rememberTogether().hub
    val playing by rememberUpdatedState(setPlaying)
    val notice by rememberUpdatedState(say)
    val leave by rememberUpdatedState(exit)
    val port = remember(item?.key) { DemoPort(item, item?.resumePositionMs ?: 0L, { playing(it) }, { notice(it) }, { leave() }) }
    DisposableEffect(port) { hub.attach(port); onDispose { hub.detach(port) } }
    var started by remember { mutableStateOf(false) }
    LaunchedEffect(port) { if (start && !started && item != null) { started = true; hub.create(item, port::positionMs) } }
    return port
}
