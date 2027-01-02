package com.ribin.lumenplay.ui.music

import android.view.KeyEvent
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.foundation.layout.Spacer
import com.ribin.lumenplay.core.music.MiniPlayerBack
import com.ribin.lumenplay.core.music.NowRow
import com.ribin.lumenplay.ui.theme.Grid
import androidx.compose.ui.composed
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import com.ribin.lumenplay.ui.components.HeaderChrome
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.ribin.lumenplay.core.music.CoverContrast
import com.ribin.lumenplay.core.music.MusicText
import com.ribin.lumenplay.core.music.NowSong
import com.ribin.lumenplay.core.music.PhoneSwipes
import com.ribin.lumenplay.core.music.PlayState
import com.ribin.lumenplay.ui.browse.ChipSheet
import com.ribin.lumenplay.ui.browse.OptionSheet
import com.ribin.lumenplay.ui.browse.letterSections
import com.ribin.lumenplay.ui.components.CardMenu
import com.ribin.lumenplay.ui.components.SelectKeyState
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.components.requestWhenAttached
import com.ribin.lumenplay.ui.phone.ChipOptions
import com.ribin.lumenplay.ui.phone.PhoneSheet
import com.ribin.lumenplay.ui.phone.SheetOption
import com.ribin.lumenplay.ui.phone.press
import com.ribin.lumenplay.ui.theme.LocalLightweight
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType
import com.ribin.lumenplay.ui.theme.Motion
import com.ribin.lumenplay.ui.update.LocalUpdateCard
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * What music puts over every page: the mini player while something is queued (on phones a bar), "Stopped ·
 * Undo", the menu and the short words. Made once per layout root, above the pages, so changing pages never rebuilds
 * it. [barOk]: this page has room for it (not a video's, and not Now playing);
 * [tab]: it is one of the menu's own; [rowPage]: the Music page, whose row with what plays stands in for the mini player. Web port:
 * tv/web/src/music/bar.ts.
 */
@Composable
fun BoxScope.MusicHost(ui: MusicUi, barOk: Boolean, page: Any?, bottom: Dp = 0.dp, away: Float = 0f, tab: Boolean = false, rowPage: Boolean = false) {
    val allowed by ui.music.allowed.collectAsState()
    if (!allowed) { SideEffect { ui.bar.shown = false; ui.bar.drop(); if (ui.menu != null) ui.closeMenu(); if (ui.question != null) ui.closeQuestion() }; return }
    val now by ui.player.now.collectAsState()
    val stopped by ui.music.stopped.collectAsState()
    // the Music page's row says it all while it is on screen
    val rowHere = barOk && rowPage && NowRow.shows(!ui.phone, ui.bar.row?.forYou ?: true, now != null) && (ui.bar.row?.near ?: ui.bar.rowLeft)
    val on = NowRow.mini(now != null, barOk || ui.bar.hand != null, rowHere)
    SideEffect { ui.bar.page = page; ui.bar.shown = on; ui.bar.rowHere = rowHere; ui.bar.undo = stopped != null && barOk && !on }
    // another page came: the focus is its own
    LaunchedEffect(page) {
        val had = ui.bar.held
        ui.bar.drop()
        // (a Down just while the page changed: it mustn't stay on the mini player, which no longer counts as having it)
        if (had) {
            var frames = 20
            while (frames-- > 0 && !ui.bar.inPage && !ui.bar.held) withFrameNanos { }
            if (!ui.bar.inPage && !ui.bar.held) runCatching { ui.bar.pages.requestFocus() }
        }
        if (!ui.bar.offerUndo) { ui.bar.comeBack(page); return@LaunchedEffect }
        // (the page has to have its focus first, to get it back)
        repeat(40) { withFrameNanos { }; if (ui.bar.inPage && ui.bar.undo) { ui.bar.takeFromPage(); ui.bar.offerUndo = false; return@LaunchedEffect } }
        ui.bar.offerUndo = false
    }
    LaunchedEffect(on, stopped) {
        if (on || stopped != null) return@LaunchedEffect
        // (Undo, and the music is back in the row: it has the focus)
        if (rowHere && ui.bar.held) { ui.bar.drop(); ui.bar.row?.take() } else ui.bar.leave()
    }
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
        if (ui.phone) PhoneBar(ui, song, there, bottom, away) else MiniPlayer(ui, song, there, tab)
    }
    StoppedNote(ui, barOk && stopped != null, bottom, away)
    Said(ui, bottom + if (ui.phone) (if (on) 82.dp else 16.dp) else 28.dp)

    val menu = ui.menu
    if (!ui.phone) { if (menu != null) CardMenu(null, menu.title, menu.sub, null, menu.options, ui::closeMenu) }
    else PhoneSheet(menu != null, ui.lastMenu?.title.orEmpty(), ui::closeMenu) {
        val m = ui.lastMenu ?: return@PhoneSheet
        m.sub?.let { Txt(it, LumenType.style(14.sp, FontWeight.Medium, LumenColors.Muted)) }
        m.options.forEach { o -> SheetOption(o.label, null, false, o.action) } // (the sheet scrolls by itself: a second scroll in it crashes)
    }
    val asked = ui.question
    if (!ui.phone) asked?.let { q ->
        if (q.options.isEmpty()) ChipSheet(q.title, letterSections(q.letter), onPick = { ui.closeQuestion(); q.pickLetter(it.ifEmpty { null }) }, onDismiss = ui::closeQuestion)
        else OptionSheet(q.title, q.options, q.selected, onPick = { ui.closeQuestion(); q.pick(it) }, onDismiss = ui::closeQuestion)
    } else PhoneSheet(asked != null, ui.lastQuestion?.title.orEmpty(), ui::closeQuestion) {
        val q = ui.lastQuestion ?: return@PhoneSheet
        if (q.options.isEmpty()) letterSections(q.letter).forEach { s -> ChipOptions(s) { ui.closeQuestion(); q.pickLetter(it.ifEmpty { null }) } }
        q.options.forEachIndexed { i, o -> SheetOption(o, null, i == q.selected) { ui.closeQuestion(); q.pick(i) } }
    }
}

// ---- the TV's ----

private val PILL = RoundedCornerShape(22.5.dp)
private val MiniKeys = KeyLook(26.dp, 16.dp, 26.dp, 16.dp, 26.dp, 18.dp, plainMain = true)

/**
 * The mini player: a small pane of glass over the page's corner, tinted by the cover; its right and lower
 * edge are the header's margins. Four stops: cover and names (Now playing), play, next, Stop. What else there is
 * to do is on Now playing. The glass is nearly solid: the words are read over a white poster too.
 */
@Composable
private fun BoxScope.MiniPlayer(ui: MusicUi, song: NowSong, there: Float, tab: Boolean) {
    val bar = ui.bar
    val spots = bar.spots
    val card = LocalUpdateCard.current
    val state by ui.player.state.collectAsState()
    val tint by animateColorAsState(coverColor(song.track.pic, CoverContrast.BAR), tween(550), label = "barTint")
    val at = rememberProgress(ui)
    val pageBack = LocalOnBackPressedDispatcherOwner.current
    LaunchedEffect(bar.held) { if (bar.held && bar.shown) { spots.last = bar.first; if (!spots.requester.requestWhenAttached(20)) bar.leave() } }
    Row(
        Modifier.align(Alignment.BottomEnd).padding(end = Grid.HeaderSide, bottom = Grid.HeaderTop).width(246.dp).height(45.dp)
            .graphicsLayer { translationY = bar.slide * SLIDE.toPx(); alpha = (there * 2f).coerceAtMost(1f) }
            .background(Color(0xF50D111A), PILL)
            .background(Brush.horizontalGradient(0f to tint.copy(alpha = 0.34f), 0.5f to tint.copy(alpha = 0.16f), 1f to tint.copy(alpha = 0.08f)), PILL)
            .border(1.dp, Color(0x2BFFFFFF), PILL)
            .onPreviewKeyEvent { e ->
                val ev = e.nativeKeyEvent
                val down = ev.action == KeyEvent.ACTION_DOWN
                when (ev.keyCode) {
                    KeyEvent.KEYCODE_DPAD_UP -> { if (down) bar.leave(); true }
                    KeyEvent.KEYCODE_DPAD_DOWN -> true
                    // the ends are walls
                    KeyEvent.KEYCODE_DPAD_LEFT -> spots.last == "info"
                    KeyEvent.KEYCODE_DPAD_RIGHT -> spots.last == "stop"
                    // (not a BackHandler: a page opened after it would answer first. Nor left to Compose: that would
                    // give this group the focus)
                    KeyEvent.KEYCODE_BACK -> {
                        if (ev.action == KeyEvent.ACTION_UP && !ev.isCanceled) {
                            if (MiniPlayerBack.to(tab, bar.shown, bar.held) == MiniPlayerBack.To.RETURN) bar.leave() else pageBack?.onBackPressedDispatcher?.onBackPressed()
                        }
                        true
                    }
                    else -> false
                }
            }
            // the page's arrows never come here by themselves, nor do these leave it
            .focusProperties { canFocus = bar.held; onExit = { if (bar.keeps(card)) cancelFocusChange() } }.focusGroup()
            .padding(start = 4.dp, end = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        var onInfo by remember { mutableStateOf(false) }
        // (each stop by itself: a group that can't have the focus still lets a wide row's Down through to what is in it)
        val stop = Modifier.focusProperties { canFocus = bar.held }
        Row(
            Modifier.weight(1f).semantics(mergeDescendants = true) {
                role = Role.Button
                val length = ui.player.durationMs
                progressBarRangeInfo = ProgressBarRangeInfo(if (length > 0) (at.ms.toFloat() / length).coerceIn(0f, 1f) else 0f, 0f..1f)
            }
                .then(stop).musicSpot(ui, spots, "info", onPlay = ui.player::toggle, onFocus = { onInfo = it }) { bar.open(ui::openPlaying) }
                .height(37.dp).then(if (onInfo) Modifier.background(Color(0x24FFFFFF), CircleShape).border(1.5.dp, Color(0xF2FFFFFF), CircleShape) else Modifier)
                .padding(start = 7.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BarSong(
                ui, song, state, 29.dp, 6.5.dp,
                // the line under the names; its share is read while drawing
                Modifier.weight(1f).padding(start = 7.dp).drawBehind {
                    val h = 2.dp.toPx()
                    val r = CornerRadius(h / 2)
                    val y = size.height - h
                    drawRoundRect(Color(0x38FFFFFF), Offset(0f, y), Size(size.width, h), r)
                    val x = size.width * at.share
                    if (x > 0f) drawRoundRect(Color.White, Offset(0f, y), Size(maxOf(x, h), h), r)
                }.padding(bottom = 4.5.dp),
                onInfo,
            )
        }
        Spacer(Modifier.width(5.dp))
        RoundKey(ui, spots, "play", if (state.on) "Pause" else "Play", MiniKeys.main, stop, main = true, plain = true, onClick = { ui.player.toggle() }) { c -> Busy(state == PlayState.LOADING) { MToggle(state.on, c, MiniKeys.mainIcon) } }
        Spacer(Modifier.width(2.dp))
        RoundKey(ui, spots, "next", "Next", MiniKeys.skip, stop, onClick = { ui.player.next() }) { MIcon(MGlyph.NEXT, it, MiniKeys.skipIcon) }
        Spacer(Modifier.width(2.dp))
        RoundKey(ui, spots, "stop", "Stop", MiniKeys.skip, stop, onClick = { ui.stop() }) { MIcon(MGlyph.STOP, it, MiniKeys.skipIcon) }
    }
}

/**
 * On the box all pages lie in: a Down that leads nowhere goes to the mini player. (Home, Browse, Search and
 * the music pages answer their own arrows, and go there themselves.)
 */
internal fun Modifier.leadsToMusic(bar: BarState): Modifier = composed {
    val focus = LocalFocusManager.current
    val view = LocalView.current
    SideEffect { bar.window = view as? RootForTest }
    onKeyEvent { e ->
        val ev = e.nativeKeyEvent
        if (ev.keyCode != KeyEvent.KEYCODE_DPAD_DOWN || ev.action != KeyEvent.ACTION_DOWN || !bar.shown && !bar.undo || bar.held || HeaderChrome.modal > 0) return@onKeyEvent false
        if (!focus.moveFocus(FocusDirection.Down) && ev.repeatCount == 0) bar.takeFromPage()
        true
    }.onFocusChanged { bar.inPage = it.hasFocus }.focusRequester(bar.pages).focusGroup()
}

/** First thing on a tab's page, so whatever opens on it answers Back before this does: Back goes to the mini player, or to the row in its stead. */
@Composable
internal fun BackToMusic(bar: BarState) {
    val to = MiniPlayerBack.to(tab = true, bar.shown, bar.held, open = HeaderChrome.modal > 0, row = bar.rowHere, inRow = bar.row?.held == true)
    BackHandler(to == MiniPlayerBack.To.PLAYER || to == MiniPlayerBack.To.ROW) { if (to == MiniPlayerBack.To.ROW) bar.row?.take() else bar.takeFromPage() }
}

/** The song's cover, name and artist; another song's roll in. */
@Composable
private fun BarSong(ui: MusicUi, song: NowSong, state: PlayState, art: Dp, radius: Dp, names: Modifier, lit: Boolean = false) {
    val t = song.track
    SongCover(t.pic, art, song.way, RoundedCornerShape(radius), Modifier.padding(start = 1.dp).onGloballyPositioned { ui.bar.art = it }.graphicsLayer { alpha = if (ui.bar.lent) 0f else 1f }, there = ui.bar.lent)
    val failed = state == PlayState.FAILED
    val by = if (failed) "This song can't be played" else MusicText.by(t)
    val alone = withoutBy(by)
    val line = if (ui.phone) 17.sp else 11.5.sp
    // (the name alone stands in the middle)
    Row(names, verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).graphicsLayer { translationY = alone.value * line.toPx() / 2 }) {
            RollText(t.title, song.way, mStyle(ui.phone, 21f, 15f, FontWeight.Bold, LumenColors.Text, 27f, 20f))
            RollText(by, song.way, mStyle(ui.phone, 18f, 13f, FontWeight.Medium, if (failed) LumenColors.Danger else if (lit) LumenColors.Text2 else LumenColors.Muted, 23f, 17f), delayMs = 50)
        }
        // silence has a reason: the music is muted (only phones can)
        val muted by ui.player.muted.collectAsState()
        if (muted && ui.phone) MIcon(MGlyph.MUTED, LumenColors.Muted, 17.dp, Modifier.padding(start = 4.dp, end = 6.dp))
    }
}

// ---- the phone's ----

private val BAR_SIDE = 8.dp
private val BAR_H = 58.dp
private val BAR_ART = 44.dp
internal val BAR_ART_RADIUS = 9.dp
/** Where the cover lies in a phone's bar whose upper edge is at [top], in the root. */
internal fun Density.barCover(top: Float): Rect = Rect(Offset((BAR_SIDE + 7.dp).toPx(), top + ((BAR_H - BAR_ART) / 2).toPx()), Size(BAR_ART.toPx(), BAR_ART.toPx()))

private val PhoneBarKeys = KeyLook(46.dp, 24.dp, 46.dp, 28.dp, 46.dp, 31.dp, plainMain = true)

/** A slim bar over the tab bar, and under it in depth: it comes and goes behind it. A tap opens Now playing, and so does pulling it up; pulled down it stops. */
@Composable
private fun BoxScope.PhoneBar(ui: MusicUi, song: NowSong, there: Float, bottom: Dp, away: Float) {
    val state by ui.player.state.collectAsState()
    val tint by animateColorAsState(coverColor(song.track.pic, CoverContrast.BAR), tween(550), label = "barTint")
    val at = rememberProgress(ui)
    val pull = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val light = LocalLightweight.current
    LaunchedEffect(song.entry.id, ui.bar.shown) { if (ui.bar.shown) pull.snapTo(0f) }
    val shape = RoundedCornerShape(15.dp)
    Row(
        Modifier.zIndex(-1f).align(Alignment.BottomCenter).padding(start = BAR_SIDE, end = BAR_SIDE, bottom = bottom + 6.dp).fillMaxWidth()
            .onPlaced { ui.bar.top = it.positionInRoot().y }
            .pointerInput(light) {
                var hand: Hand? = null
                var up = false
                fun at(dy: Float) = PhoneSwipes.follow(dy, ui.bar.top / density)
                detectFinger(
                    // (a swipe on a button is none of the button's, sideways it is nobody's)
                    alone = true,
                    begin = { way, _, dy -> up = dy < 0; if (way == PhoneSwipes.Axis.Y && up && !light && ui.bar.shown) hand = ui.pullUp(at(dy)); way == PhoneSwipes.Axis.Y },
                    move = { _, dy -> val h = hand; if (h != null) h.at = at(dy) else if (!up) scope.launch { pull.snapTo((dy * density).coerceAtLeast(0f)) } },
                    end = { l ->
                        val h = hand
                        hand = null
                        val open = up && !l.off && PhoneSwipes.opens(l.dy, l.vy)
                        if (h != null) ui.letGo(h, open)
                        else if (up) { if (open && light) ui.openPlaying() }
                        else if (!l.off && (l.dy > 40f || l.dy > 16f && l.vy > 0.4f)) ui.stop()
                        else scope.launch { pull.animateTo(0f, Motion.springPress()) }
                    },
                )
            }
            .graphicsLayer {
                // (Now playing's upper edge is this one's while it rises: they go together)
                val up = ui.bar.rising?.invoke()
                translationY = pull.value + (away + if (up == null) 1f - there else 0f) * (72.dp + bottom).toPx() - (up ?: 0f) * ui.bar.top
                alpha = (there * 2f).coerceAtMost(1f) * (1f - away) * ui.bar.veil
            }
            .height(BAR_H).clip(shape).background(Color(0xF50D111A))
            .background(Brush.horizontalGradient(0f to tint.copy(alpha = 0.34f), 0.38f to tint.copy(alpha = 0.1f), 0.6f to tint.copy(alpha = 0f)))
            .border(1.dp, Color(0x1AFFFFFF), shape)
            .drawBehind { drawRect(LumenColors.Accent, topLeft = Offset(0f, size.height - 2.dp.toPx()), size = Size(size.width * at.share, 2.dp.toPx())) }
            .padding(start = 6.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.weight(1f).semantics { contentDescription = "Now playing" }.press(0.985f) { ui.openPlaying() }, verticalAlignment = Alignment.CenterVertically) {
            BarSong(ui, song, state, BAR_ART, BAR_ART_RADIUS, Modifier.weight(1f).padding(start = 12.dp, end = 10.dp))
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
    // (the music is back: its play has the focus)
    val undo = { ui.bar.first = "play"; ui.undoStop() }
    BackHandler(held) { ui.music.stoppedSeen() }
    Row(
        // (on a TV in the mini player's place)
        (if (phone) Modifier.align(Alignment.BottomCenter).padding(bottom = bottom + 12.dp) else Modifier.align(Alignment.BottomEnd).padding(end = Grid.HeaderSide, bottom = 27.5.dp))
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
