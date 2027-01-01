package com.ribin.lumenplay.ui.music

import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ribin.lumenplay.core.music.CoverContrast
import com.ribin.lumenplay.core.music.NowSong
import com.ribin.lumenplay.core.music.PlayState
import com.ribin.lumenplay.ui.components.CardMenu
import com.ribin.lumenplay.ui.components.SelectKeyState
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.components.requestWhenAttached
import com.ribin.lumenplay.ui.phone.PhoneSheet
import com.ribin.lumenplay.ui.phone.SheetOption
import com.ribin.lumenplay.ui.phone.press
import com.ribin.lumenplay.ui.theme.LocalLightweight
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType
import com.ribin.lumenplay.ui.theme.Motion
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * What music puts over every page: the now-playing bar while something is queued, "Stopped · Undo", the
 * menu and the short words. Made once per layout root, above the pages, so changing pages never rebuilds
 * it. [barOk]: this page has room for the bar (not a video's, and not Now playing). Web port:
 * tv/web/src/music/bar.ts.
 */
@Composable
fun BoxScope.MusicHost(ui: MusicUi, barOk: Boolean, page: Any?, bottom: Dp = 0.dp, away: Float = 0f) {
    val allowed by ui.music.allowed.collectAsState()
    if (!allowed) { SideEffect { ui.bar.shown = false; ui.bar.drop(); if (ui.menu != null) ui.closeMenu() }; return }
    val now by ui.player.now.collectAsState()
    val stopped by ui.music.stopped.collectAsState()
    val on = now != null && barOk
    SideEffect { ui.bar.shown = on; ui.bar.undo = stopped != null && barOk && !on }
    // another page came: the focus is its own
    LaunchedEffect(page) { ui.bar.drop() }
    LaunchedEffect(on, stopped) { if (!on && stopped == null) ui.bar.leave() }
    LaunchedEffect(Unit) { ui.player.skipped.collect { ui.say("Skipped “$it”: it can't be played") } }
    LaunchedEffect(Unit) { ui.player.unreachable.collect { ui.say("Can't reach the server. Play tries again.") } }

    // the song it says stays on it while it leaves
    var last by remember { mutableStateOf<NowSong?>(null) }
    val song = now ?: last
    SideEffect { if (now != null) last = now }
    val light = LocalLightweight.current
    val there by animateFloatAsState(if (on) 1f else 0f, tween(if (light) Motion.T_FADE else if (on) 420 else 340, easing = Motion.EaseOut), label = "musicBar")
    ui.bar.slide = 1f - there
    if (song != null && (on || there > 0f || ui.bar.lent)) {
        if (ui.phone) PhoneBar(ui, song, there, bottom, away) else TvBar(ui, song, there)
    }
    StoppedNote(ui, barOk && stopped != null, bottom, away)
    Said(ui, bottom + if (ui.phone) (if (on) 82.dp else 16.dp) else if (on) 85.dp else 40.dp)

    val menu = ui.menu
    if (!ui.phone) { if (menu != null) CardMenu(null, menu.title, menu.sub, null, menu.options, ui::closeMenu) }
    else PhoneSheet(menu != null, ui.lastMenu?.title.orEmpty(), ui::closeMenu) {
        val m = ui.lastMenu ?: return@PhoneSheet
        m.sub?.let { Txt(it, LumenType.style(14.sp, FontWeight.Medium, LumenColors.Muted)) }
        Column(Modifier.verticalScroll(rememberScrollState())) { m.options.forEach { o -> SheetOption(o.label, null, false, o.action) } }
    }
}

// ---- the TV's ----

private val BarKeys = KeyLook(24.dp, 14.dp, 27.dp, 17.dp, 30.dp, 17.dp)

@Composable
private fun BoxScope.TvBar(ui: MusicUi, song: NowSong, there: Float) {
    val bar = ui.bar
    val spots = bar.spots
    val state by ui.player.state.collectAsState()
    val tint by animateColorAsState(coverColor(song.track.pic, CoverContrast.BAR), tween(550), label = "barTint")
    val scope = rememberCoroutineScope()
    fun focus(key: String) { spots.last = key; scope.launch { spots.requester.requestWhenAttached() } }
    LaunchedEffect(bar.held) { if (bar.held && bar.shown) { spots.last = "play"; if (!spots.requester.requestWhenAttached(20)) bar.leave() } }
    BackHandler(bar.held && bar.shown) { bar.leave() }
    val shape = RoundedCornerShape(13.dp)
    Box(
        Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(93.dp).graphicsLayer { translationY = bar.slide * 75.dp.toPx(); alpha = (there * 2f).coerceAtMost(1f) }
            // the page fades out under the bar
            .drawBehind { drawRect(Brush.verticalGradient(0f to Color(0x0005070D), 0.7f to Color(0xE005070D))) },
    ) {
        Row(
            Modifier.align(Alignment.BottomCenter).padding(start = 14.dp, end = 14.dp, bottom = 12.dp).fillMaxWidth().height(56.dp)
                .background(Color(0xF50D111A), shape)
                .background(Brush.horizontalGradient(0f to tint.copy(alpha = 0.34f), 0.38f to tint.copy(alpha = 0.1f), 0.6f to tint.copy(alpha = 0f)), shape)
                .border(1.dp, Color(0x1AFFFFFF), shape)
                .onPreviewKeyEvent { e ->
                    val ev = e.nativeKeyEvent
                    val seek = spots.last == "seek"
                    when (ev.keyCode) {
                        KeyEvent.KEYCODE_DPAD_UP -> { if (ev.action == KeyEvent.ACTION_DOWN) { if (seek) focus("play") else bar.leave() }; true }
                        KeyEvent.KEYCODE_DPAD_DOWN -> { if (ev.action == KeyEvent.ACTION_DOWN && !seek) focus("seek"); true }
                        else -> false
                    }
                }
                // the page's arrows never come here by themselves, nor do these leave it
                .focusProperties { canFocus = bar.held; onExit = { if (bar.held) cancelFocusChange() } }.focusGroup()
                .padding(start = 8.dp, end = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            var onInfo by remember { mutableStateOf(false) }
            Row(
                Modifier.weight(1f).semantics(mergeDescendants = true) { role = Role.Button }
                    .musicSpot(ui, spots, "info", onPlay = ui.player::toggle, onFocus = { onInfo = it }) { ui.openPlaying() }
                    .height(42.dp).then(if (onInfo) Modifier.background(Color(0x1FFFFFFF), RoundedCornerShape(8.dp)).border(1.5.dp, LumenColors.Rim, RoundedCornerShape(8.dp)) else Modifier),
                verticalAlignment = Alignment.CenterVertically,
            ) { BarSong(ui, song, state, 40.dp, 7.dp, Modifier.weight(1f).padding(horizontal = 10.dp), onInfo) }
            Column(Modifier.width(380.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(Modifier.height(31.dp), verticalAlignment = Alignment.CenterVertically) { TransportKeys(ui, spots, BarKeys, gap = 6.dp, mainGap = 11.dp) }
                SeekLine(ui, spots)
            }
            Row(Modifier.weight(1f), Arrangement.spacedBy(4.dp, Alignment.End), Alignment.CenterVertically) {
                HeartKey(ui, spots, song.track, 24.dp, 14.dp)
                RoundKey(ui, spots, "queue", "Queue", 24.dp, rest = 0.66f, onClick = { ui.openPlaying(queue = true) }) { MIcon(MGlyph.QUEUE, it, 14.dp) }
                RoundKey(ui, spots, "open", "Now playing", 24.dp, rest = 0.66f, onClick = { ui.openPlaying() }) { MIcon(MGlyph.EXPAND, it, 14.dp) }
                RoundKey(ui, spots, "stop", "Stop", 24.dp, Modifier.padding(start = 5.dp), rest = 0.66f, onClick = { ui.stop() }) { MIcon(MGlyph.STOP, it, 14.dp) }
            }
        }
    }
}

/** The song's cover, name and artist; another song's roll in. */
@Composable
private fun BarSong(ui: MusicUi, song: NowSong, state: PlayState, art: Dp, radius: Dp, names: Modifier, lit: Boolean = false) {
    val t = song.track
    SongCover(t.pic, art, song.way, RoundedCornerShape(radius), Modifier.padding(start = 1.dp).onGloballyPositioned { ui.bar.art = it }.graphicsLayer { alpha = if (ui.bar.lent) 0f else 1f }, there = ui.bar.lent)
    Column(names) {
        val failed = state == PlayState.FAILED
        RollText(t.title, song.way, mStyle(ui.phone, 24f, 15f, FontWeight.Bold, LumenColors.Text, 32f, 20f))
        RollText(
            if (failed) "This song can't be played" else t.artist, song.way,
            mStyle(ui.phone, 20f, 13f, FontWeight.Medium, if (failed) LumenColors.Danger else if (lit) LumenColors.Text2 else LumenColors.Muted, 27f, 17f), delayMs = 50,
        )
    }
}

// ---- the phone's ----

private val PhoneBarKeys = KeyLook(46.dp, 24.dp, 46.dp, 28.dp, 46.dp, 31.dp, plainMain = true)

/** A slim bar over the tab bar: a tap opens Now playing, pulled down it stops. */
@Composable
private fun BoxScope.PhoneBar(ui: MusicUi, song: NowSong, there: Float, bottom: Dp, away: Float) {
    val state by ui.player.state.collectAsState()
    val tint by animateColorAsState(coverColor(song.track.pic, CoverContrast.BAR), tween(550), label = "barTint")
    val at = rememberProgress(ui)
    val pull = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(song.entry.id, ui.bar.shown) { if (ui.bar.shown) pull.snapTo(0f) }
    val shape = RoundedCornerShape(15.dp)
    Row(
        Modifier.align(Alignment.BottomCenter).padding(start = 8.dp, end = 8.dp, bottom = bottom + 6.dp).fillMaxWidth()
            .graphicsLayer { translationY = pull.value + (1f - there + away) * (72.dp + bottom).toPx(); alpha = (there * 2f).coerceAtMost(1f) * (1f - away) }
            .pointerInput(Unit) {
                val speed = VelocityTracker()
                detectVerticalDragGestures(
                    onDragStart = { speed.resetTracking() },
                    onDragEnd = {
                        val fast = speed.calculateVelocity().y
                        if (pull.value > 40.dp.toPx() || pull.value > 16.dp.toPx() && fast > 400.dp.toPx()) ui.stop()
                        else scope.launch { pull.animateTo(0f, Motion.springPress()) }
                    },
                    onDragCancel = { scope.launch { pull.animateTo(0f) } },
                ) { c, dy -> c.consume(); speed.addPosition(c.uptimeMillis, c.position.copy(y = c.position.y + pull.value)); scope.launch { pull.snapTo((pull.value + dy).coerceAtLeast(0f)) } }
            }
            .height(58.dp).clip(shape).background(Color(0xF50D111A))
            .background(Brush.horizontalGradient(0f to tint.copy(alpha = 0.34f), 0.38f to tint.copy(alpha = 0.1f), 0.6f to tint.copy(alpha = 0f)))
            .border(1.dp, Color(0x1AFFFFFF), shape)
            .drawBehind { drawRect(LumenColors.Accent, topLeft = Offset(0f, size.height - 2.dp.toPx()), size = Size(size.width * at.share, 2.dp.toPx())) }
            .padding(start = 6.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.weight(1f).semantics { contentDescription = "Now playing" }.press(0.985f) { ui.openPlaying() }, verticalAlignment = Alignment.CenterVertically) {
            BarSong(ui, song, state, 44.dp, 9.dp, Modifier.weight(1f).padding(start = 12.dp, end = 10.dp))
        }
        TransportKeys(ui, ui.bar.spots, PhoneBarKeys, sides = false, back = false)
        RoundKey(ui, ui.bar.spots, "stop", "Stop", 40.dp, rest = 0.66f, onClick = { ui.stop() }) { MIcon(MGlyph.STOP, it, 24.dp) }
    }
}

// ---- what is said ----

/** "Stopped · Undo", for a few seconds. By remote the Undo is at hand at once; any other key goes on with the page. */
@Composable
private fun BoxScope.StoppedNote(ui: MusicUi, on: Boolean, bottom: Dp, away: Float) {
    val a by animateFloatAsState(if (on) 1f else 0f, tween(if (on) 260 else Motion.T_FADE, delayMillis = if (on) 120 else 0, easing = Motion.EaseOut), label = "stopped")
    LaunchedEffect(on) { if (on) { delay(NOTE_MS); ui.music.stoppedSeen() } }
    if (!on && a == 0f) return
    val light = LocalLightweight.current
    val phone = ui.phone
    val held = on && ui.bar.held
    val focus = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    val keys = remember { SelectKeyState() }
    LaunchedEffect(held) { if (held) focus.requestWhenAttached(20) }
    val undo = { ui.undoStop() }
    BackHandler(held) { ui.music.stoppedSeen() }
    Row(
        Modifier.align(Alignment.BottomCenter).padding(bottom = bottom + if (phone) 12.dp else 28.dp)
            .graphicsLayer { alpha = a * (1f - away); translationY = if (light) 0f else (1f - a) * 12.dp.toPx() }
            .background(Color(0xF5141924), CircleShape).border(1.dp, Color(0x1FFFFFFF), CircleShape)
            .padding(start = if (phone) 20.dp else 15.dp, top = if (phone) 5.dp else 4.dp, end = if (phone) 5.dp else 4.dp, bottom = if (phone) 5.dp else 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Txt("Stopped", LumenType.style(if (phone) 14.5.sp else 11.sp, FontWeight.SemiBold, LumenColors.Text))
        Box(
            Modifier.padding(start = if (phone) 14.dp else 11.dp)
                .then(
                    if (phone) Modifier.press(0.95f, onClick = undo)
                    else Modifier.focusProperties { canFocus = held }.focusRequester(focus).onFocusChanged { focused = it.isFocused }.onPreviewKeyEvent { e ->
                        val ev = e.nativeKeyEvent
                        if (keys.handle(ev, undo)) return@onPreviewKeyEvent true
                        val arrow = ev.keyCode in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_RIGHT
                        if (arrow && ev.action == KeyEvent.ACTION_DOWN) ui.music.stoppedSeen()
                        arrow
                    }.focusTarget(),
                )
                .height(if (phone) 40.dp else 26.dp).background(if (focused) Color(0xF0FFFFFF) else Color(0x1FFFFFFF), CircleShape).padding(horizontal = if (phone) 18.dp else 13.dp),
            contentAlignment = Alignment.Center,
        ) { Txt("Undo", LumenType.style(if (phone) 14.5.sp else 11.sp, FontWeight.ExtraBold, if (focused) LumenColors.OnLight else Color.White)) }
    }
}
private const val NOTE_MS = 6000L

/** A short word over the page. */
@Composable
private fun BoxScope.Said(ui: MusicUi, bottom: Dp) {
    val text = ui.note
    var last by remember { mutableStateOf("") }
    SideEffect { if (text != null) last = text }
    LaunchedEffect(ui.noteId) { if (ui.note != null) { delay(2600); ui.said() } }
    val a by animateFloatAsState(if (text != null) 1f else 0f, tween(Motion.T_FADE), label = "said")
    if (text == null && a == 0f) return
    Box(
        Modifier.align(Alignment.BottomCenter).padding(bottom = bottom).offset { IntOffset(0, ((1f - a) * 8.dp.toPx()).roundToInt()) }.graphicsLayer { alpha = a }
            .background(Color(0xF0141924), CircleShape).border(1.dp, Color(0x1FFFFFFF), CircleShape).padding(horizontal = if (ui.phone) 20.dp else 15.dp, vertical = if (ui.phone) 11.dp else 8.dp),
    ) { Txt(text ?: last, LumenType.style(if (ui.phone) 14.sp else 11.sp, FontWeight.SemiBold, LumenColors.Text), maxLines = 2) }
}
