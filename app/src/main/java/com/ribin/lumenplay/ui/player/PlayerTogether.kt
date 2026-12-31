package com.ribin.lumenplay.ui.player

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.watch.PlayerPort
import com.ribin.lumenplay.core.watch.PlayerView
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType
import com.ribin.lumenplay.ui.theme.Motion
import com.ribin.lumenplay.ui.together.TogetherRow
import com.ribin.lumenplay.ui.together.TogetherRules
import com.ribin.lumenplay.ui.together.rememberTogether

// Watch together in the player (web playerTogether.ts + playerPanels.ts openTogether).

/** Is the stream there and running (or able to): what a group waits for. */
internal fun ExoPlayer.standsReady(): Boolean =
    (playbackState == Player.STATE_READY || playbackState == Player.STATE_ENDED) &&
        playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE

/**
 * Can the speed change by a few percent to catch up? Not while the TV / receiver decodes the audio
 * itself ([passthrough]: the formats handed over as they are) — the group corrects by seeking then.
 */
internal fun speedCanChange(audioMime: String?, passthrough: Set<String>): Boolean = passthrough.none { f ->
    when (f) {
        "ac3" -> audioMime == "audio/ac3"
        "eac3" -> audioMime?.startsWith("audio/eac3") == true || audioMime == "audio/ac4"
        "dts" -> audioMime == "audio/vnd.dts" || audioMime == "audio/vnd.dts.hd" // (DTS-HD's core)
        "dtshd" -> audioMime?.startsWith("audio/vnd.dts") == true
        "truehd" -> audioMime == "audio/true-hd"
        else -> false
    }
}

/** OSD → Together: who's in the group + leave, or start / join. [row] = the focused action (people take no focus). */
@Composable
fun BoxScope.TogetherPanel(open: Boolean, rows: List<TogetherRow>, row: Int, pressed: Boolean) {
    val p by animateFloatAsState(if (open) 1f else 0f, tween(if (open) 200 else 160, easing = if (open) Motion.EaseOut else Motion.EaseIn), label = "togetherPanel")
    if (p <= 0.001f) return
    val people = rows.filter { it.pick == null }
    Box(Modifier.matchParentSize().graphicsLayer { alpha = p }.background(OsdGlass.Scrim))
    Column(
        Modifier.align(Alignment.BottomStart).padding(start = 48.dp, bottom = 84.dp).width(300.dp)
            .graphicsLayer { alpha = p; translationY = (1f - p) * 24.dp.toPx() }
            .background(OsdGlass.Fill, OsdGlass.Shape).border(1.dp, OsdGlass.Rim, OsdGlass.Shape)
            .padding(horizontal = 14.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Txt(togetherHeading(people.size), LumenType.Label, Modifier.padding(start = 8.dp, bottom = 8.dp))
        people.forEach { m ->
            Box(Modifier.fillMaxWidth().height(26.dp).padding(horizontal = 12.dp), contentAlignment = Alignment.CenterStart) {
                Txt(m.label, LumenType.style(12.sp, FontWeight.SemiBold, LumenColors.Text.copy(alpha = 0.78f)))
            }
        }
        rows.filter { it.pick != null }.forEachIndexed { i, r -> SheetRow(r.label, r.tag, focused = i == row, pressed = pressed && i == row) }
        if (people.isEmpty()) Txt(
            TogetherRules.HINT, LumenType.style(11.sp, FontWeight.Medium, LumenColors.Muted2, lineHeight = 15.5.sp),
            Modifier.padding(start = 8.dp, end = 8.dp, top = 8.dp), maxLines = 4,
        )
    }
}

fun togetherHeading(people: Int): String = if (people > 0) "WATCHING TOGETHER · $people" else "WATCH TOGETHER"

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
