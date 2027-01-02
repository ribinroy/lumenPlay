package com.ribin.lumenplay.ui.music

import com.ribin.lumenplay.ui.AppShown
import com.ribin.lumenplay.ui.player.rememberBarGlide
import com.ribin.lumenplay.ui.player.BarTarget
import androidx.compose.runtime.State
import android.os.SystemClock
import android.view.KeyEvent
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ribin.lumenplay.core.music.MusicPlayer
import com.ribin.lumenplay.core.music.MusicText
import com.ribin.lumenplay.core.music.PlayState
import com.ribin.lumenplay.core.music.Repeat
import com.ribin.lumenplay.core.music.Track
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.components.drawHeart
import com.ribin.lumenplay.ui.theme.LocalLightweight
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType
import com.ribin.lumenplay.ui.theme.Motion
import kotlinx.coroutines.delay

/** How the music player's buttons look in one place: the bar's, and Now playing's larger ones. */
internal class KeyLook(val side: Dp, val sideIcon: Dp, val skip: Dp, val skipIcon: Dp, val main: Dp, val mainIcon: Dp, val rest: Float = 0.66f, val plainMain: Boolean = false)

/** One round button. [lit]: it is on (a dot under it); [main]: play. On a TV the focus fills it white. */
@Composable
internal fun RoundKey(
    ui: MusicUi, page: PageFocus, key: String, label: String, size: Dp, modifier: Modifier = Modifier, lit: Boolean = false, main: Boolean = false, plain: Boolean = false,
    rest: Float = 1f, onClick: () -> Unit, icon: @Composable (Color) -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    var pressed by remember { mutableStateOf(false) }
    val fill by animateFloatAsState(if (focused) 1f else 0f, tween(Motion.T_QUICK), label = "rk")
    val scale by animateFloatAsState(if (pressed) 0.96f else if (focused) (if (main) 1.04f else 1.1f) else 1f, if (pressed) tween(Motion.T_PRESS) else Motion.springPress(), label = "rkS")
    val white = main && !plain
    val fg = lerp(if (white) LumenColors.OnLight else if (lit) LumenColors.Accent else if (plain && main) Color.White else LumenColors.Text2.copy(alpha = rest), LumenColors.OnLight, fill)
    Box(
        modifier.graphicsLayer { scaleX = scale; scaleY = scale }.semantics(mergeDescendants = true) { contentDescription = label; role = Role.Button }
            .musicSpot(ui, page, key, onPlay = ui.player::toggle, pressScale = 0.9f, onFocus = { focused = it }, onPress = { pressed = it }, onClick = onClick)
            .size(size).background(if (white) Color.White else Color.White.copy(alpha = 0.94f * fill), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        // play is white anyway: a ring around it
        if (white && fill > 0f) Box(Modifier.size(size + 9.dp).graphicsLayer { alpha = fill }.border(2.dp, Color.White, CircleShape))
        icon(fg)
        if (lit) Box(Modifier.align(Alignment.BottomCenter).offset(y = (-1.5).dp).size(3.dp).background(fg, CircleShape))
    }
}

/** Shuffle · previous · play · next · repeat. */
@Composable
internal fun TransportKeys(ui: MusicUi, page: PageFocus, look: KeyLook, gap: Dp = 0.dp, mainGap: Dp = gap, sides: Boolean = true, back: Boolean = true) {
    val s by ui.player.state.collectAsState()
    val p = ui.player
    if (sides) ShuffleKey(ui, page, look.side, look.sideIcon, look.rest)
    if (back) RoundKey(ui, page, "prev", "Previous", look.skip, Modifier.padding(start = gap), onClick = { p.prev() }) { MIcon(MGlyph.PREV, it, look.skipIcon) }
    RoundKey(ui, page, "play", if (s.on) "Pause" else "Play", look.main, Modifier.padding(horizontal = mainGap), main = true, plain = look.plainMain, onClick = { p.toggle() }) { c ->
        Busy(s == PlayState.LOADING) { MToggle(s.on, c, look.mainIcon) }
    }
    RoundKey(ui, page, "next", "Next", look.skip, onClick = { p.next() }) { MIcon(MGlyph.NEXT, it, look.skipIcon) }
    if (sides) RepeatKey(ui, page, look.side, look.sideIcon, look.rest, Modifier.padding(start = gap))
}

@Composable
internal fun ShuffleKey(ui: MusicUi, page: PageFocus, size: Dp, icon: Dp, rest: Float) {
    val q by ui.player.queue.collectAsState()
    RoundKey(ui, page, "shuffle", if (q.shuffle) "Shuffle is on" else "Shuffle", size, lit = q.shuffle, rest = rest, onClick = { ui.player.setShuffle(!q.shuffle) }) { MIcon(MGlyph.SHUFFLE, it, icon) }
}

@Composable
internal fun RepeatKey(ui: MusicUi, page: PageFocus, size: Dp, icon: Dp, rest: Float, modifier: Modifier = Modifier) {
    val q by ui.player.queue.collectAsState()
    RoundKey(ui, page, "repeat", when (q.repeat) { Repeat.OFF -> "Repeat"; Repeat.ALL -> "Repeat all"; Repeat.ONE -> "Repeat one" }, size, modifier, lit = q.repeat != Repeat.OFF, rest = rest, onClick = { ui.player.cycleRepeat() }) { c ->
        MIcon(MGlyph.REPEAT, c, icon)
        if (q.repeat == Repeat.ONE) Box(Modifier.offset(x = icon * 0.42f, y = -icon * 0.38f).size(9.dp).background(LumenColors.Accent, CircleShape), contentAlignment = Alignment.Center) {
            Txt("1", LumenType.style(6.5.sp, FontWeight.ExtraBold, LumenColors.OnLight, lineHeight = 9.sp))
        }
    }
}

/** Phones: the music's sound off and on; the volume itself is the device's. */
@Composable
internal fun MuteKey(ui: MusicUi, page: PageFocus, size: Dp, icon: Dp, modifier: Modifier = Modifier) {
    val off by ui.player.muted.collectAsState()
    RoundKey(ui, page, "mute", if (off) "Unmute" else "Mute", size, modifier, lit = off, rest = 0.8f, onClick = { ui.player.mute(!off) }) { MIcon(if (off) MGlyph.MUTED else MGlyph.SOUND, it, icon) }
}

/** It breathes while the song is on its way. */
@Composable
internal fun Busy(on: Boolean, content: @Composable () -> Unit) {
    var late by remember { mutableStateOf(false) }
    LaunchedEffect(on) { late = false; if (on) { delay(300); late = true } }
    val a = if (!late || LocalLightweight.current) null else rememberInfiniteTransition(label = "busy").animateFloat(1f, 0.35f, infiniteRepeatable(tween(800), RepeatMode.Reverse), label = "busyA")
    Box(Modifier.graphicsLayer { alpha = a?.value ?: 1f }) { content() }
}

/** The playing song's heart; where there can be none it stays in its place, faint, and says why. */
@Composable
internal fun HeartKey(ui: MusicUi, page: PageFocus, t: Track?, size: Dp, icon: Dp, rest: Float = 0.66f) {
    ui.watchHearts()
    val refs = t?.refs.orEmpty()
    val can = ui.canHeart(refs)
    val on = can && ui.hearted(refs)
    RoundKey(ui, page, "heart", if (on) "Remove from favorites" else "Add to favorites", size, rest = if (can) rest else 0.3f, onClick = { if (can) ui.heart(refs) else if (refs.isNotEmpty()) ui.say(ui.noHeart(refs)) }) { c ->
        Canvas(Modifier.size(icon)) { drawHeart(on, c) }
    }
}

// ---- the seek line ----

/** How far the song is: [ms] for the times, [share] for a line. */
internal class Progress(private val at: State<Double>, private val length: () -> Long) {
    var ms by mutableLongStateOf(0L)
        internal set
    /** 0..1; read it while drawing: it glides to a place someone chose, as the video player's bar does. */
    val share: Float get() = length().let { if (it > 0) (at.value / it).toFloat().coerceIn(0f, 1f) else 0f }
}

/** [held]: where a finger holds the line (ms), -1 = nowhere. */
@Composable
internal fun rememberProgress(ui: MusicUi, held: () -> Long = { -1L }): Progress {
    val p = ui.player
    val now by p.now.collectAsState()
    val state by p.state.collectAsState()
    val seeks by p.seeks.collectAsState()
    var ms by remember { mutableLongStateOf(p.positionMs) }
    var soughtAt by remember { mutableLongStateOf(0L) }
    // another song, or this one over again: a new line, which starts where it is
    var run by remember { mutableIntStateOf(0) }
    var seen by remember { mutableIntStateOf(seeks) }
    val song = now?.entry?.id ?: -1L
    val at = rememberBarGlide { held().let { h -> BarTarget(if (h >= 0) h else ms, song * 100_000 + run, soughtAt, exact = h >= 0) } }
    val progress = remember { Progress(at) { p.durationMs } }
    LaunchedEffect(song, seeks, state) {
        if (seeks != seen) { seen = seeks; if (p.chosen) soughtAt = SystemClock.uptimeMillis() else run++ }
        while (true) {
            ms = p.positionMs
            progress.ms = ms
            if (!state.on) break
            delay(250)
            AppShown.await()
        }
    }
    return progress
}

/** The seek line with its two times; [stacked] (phones): the times under it. Left / Right step through the song; a finger drags or taps. */
@Composable
internal fun SeekLine(ui: MusicUi, page: PageFocus, modifier: Modifier = Modifier, stacked: Boolean = false, timeW: Dp = 37.dp, timeSp: Float = 9f) {
    val p = ui.player
    val now by p.now.collectAsState()
    var held by remember { mutableFloatStateOf(-1f) }
    val at = rememberProgress(ui) { if (held >= 0f) (held * p.durationMs).toLong() else -1L }
    var focused by remember { mutableStateOf(false) }
    val lit by animateFloatAsState(if (focused || held >= 0f) 1f else 0f, tween(Motion.T_FADE), label = "knob")
    val length = now?.let { p.durationMs } ?: 0L
    val time = LumenType.style(timeSp.sp, FontWeight.SemiBold, LumenColors.Muted).copy(fontFeatureSettings = "tnum")
    val begin: @Composable (Modifier, TextAlign) -> Unit = { m, a -> Txt(MusicText.clock(if (held >= 0f) (held * length).toLong() else at.ms.coerceAtMost(maxOf(length, 0L))), time.copy(textAlign = a), m) }
    val end: @Composable (Modifier, TextAlign) -> Unit = { m, a -> Txt(MusicText.clock(length), time.copy(textAlign = a), m) }
    val line: @Composable (Modifier) -> Unit = { m ->
        Canvas(
            m.semantics {
                contentDescription = "Seek"
                progressBarRangeInfo = ProgressBarRangeInfo(if (length > 0) (at.ms.toFloat() / length).coerceIn(0f, 1f) else 0f, 0f..1f)
                setProgress { v -> p.seek((v * length).toLong()); true }
            }.then(
                if (ui.phone) Modifier
                    .pointerInput(length) { detectTapGestures { o -> if (length > 0) p.seek((o.x / size.width).coerceIn(0f, 1f).let { it * length }.toLong()) } }
                    .pointerInput(length) {
                        detectHorizontalDragGestures(
                            onDragStart = { o -> if (length > 0) held = (o.x / size.width).coerceIn(0f, 1f) },
                            // (let go: it stays where the finger left it, nothing to glide to)
                            onDragEnd = { if (held >= 0f) { p.seek((held * length).toLong(), chosen = false); held = -1f } },
                            onDragCancel = { held = -1f },
                        ) { c, _ -> if (held >= 0f) { c.consume(); held = (c.position.x / size.width).coerceIn(0f, 1f) } }
                    }
                else Modifier.onPreviewKeyEvent { e ->
                    val ev = e.nativeKeyEvent
                    val d = when (ev.keyCode) { KeyEvent.KEYCODE_DPAD_LEFT -> -1; KeyEvent.KEYCODE_DPAD_RIGHT -> 1; else -> return@onPreviewKeyEvent false }
                    if (ev.action == KeyEvent.ACTION_DOWN) p.step(d * MusicPlayer.SEEK_MS)
                    true
                }.musicSpot(ui, page, "seek", onPlay = p::toggle, onFocus = { focused = it }) { p.toggle() },
            ),
        ) {
            val h = if (ui.phone) 4.dp.toPx() else 3.dp.toPx()
            // (stacked: room for a finger, over the times too)
            val mid = if (stacked) 15.dp.toPx() else size.height / 2
            val y = mid - h / 2
            val r = CornerRadius(h / 2)
            val x = size.width * at.share
            drawRoundRect(Color(0x33FFFFFF), Offset(0f, y), Size(size.width, h), r)
            if (x > 0f) drawRoundRect(lerp(Color.White, LumenColors.Accent, lit), Offset(0f, y), Size(maxOf(x, h), h), r)
            val k = if (ui.phone) 7.dp.toPx() * (1f + 0.3f * lit) else 6.5.dp.toPx() * lit
            if (k > 0f) drawCircle(Color.White, k, Offset(x, mid))
        }
    }
    if (stacked) Box(modifier.fillMaxWidth().height(50.dp)) {
        line(Modifier.fillMaxWidth().height(48.dp))
        begin(Modifier.align(Alignment.BottomStart), TextAlign.Start)
        end(Modifier.align(Alignment.BottomEnd), TextAlign.End)
    } else Row(modifier.fillMaxWidth().height(14.dp), verticalAlignment = Alignment.CenterVertically) {
        begin(Modifier.width(timeW), TextAlign.End)
        line(Modifier.weight(1f).padding(horizontal = 8.dp).fillMaxSize())
        end(Modifier.width(timeW), TextAlign.Start)
    }
}
