package com.ribin.lumenplay.ui.music

import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.unit.TextUnit
import android.view.KeyEvent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.requireLayoutCoordinates
import androidx.compose.ui.relocation.BringIntoViewModifierNode
import androidx.compose.ui.relocation.bringIntoView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ribin.lumenplay.core.music.Artist
import com.ribin.lumenplay.core.music.MusicItem
import com.ribin.lumenplay.core.music.MusicRef
import com.ribin.lumenplay.core.music.MusicText
import com.ribin.lumenplay.core.music.Playlist
import com.ribin.lumenplay.core.music.Track
import com.ribin.lumenplay.ui.components.FavoriteBadge
import com.ribin.lumenplay.ui.components.LocalNavSound
import com.ribin.lumenplay.ui.components.SelectKeyState
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.components.drawHeart
import com.ribin.lumenplay.ui.phone.press
import com.ribin.lumenplay.ui.theme.LocalLightweight
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType
import com.ribin.lumenplay.ui.theme.Motion
import kotlinx.coroutines.delay

/** Which part of a music page the remote is on, kept while another page is open. */
@Stable
internal class PageFocus(first: String, val requester: FocusRequester = FocusRequester()) {
    var last by mutableStateOf(first)
    /** On the Music page's line of views, or on Shuffle all beside them. */
    val onChips get() = last.startsWith("chip-") || last == "mix-all"
    fun request() { runCatching { requester.requestFocus() } }
}

@Composable
internal fun rememberPageFocus(first: String): PageFocus =
    rememberSaveable(saver = Saver({ it.last }, { PageFocus(it) })) { PageFocus(first) }

/**
 * A part of a music page that OK, a held OK (or the menu key) and the play key work on; touch on phones.
 * [onPlay]: the play key's own meaning here (the cover under the focus), else OK's.
 */
internal fun Modifier.musicSpot(
    ui: MusicUi, page: PageFocus, key: String, onMenu: (() -> Unit)? = null, onPlay: (() -> Unit)? = null,
    pressScale: Float = 0.97f, onFocus: (Boolean) -> Unit = {}, onPress: (Boolean) -> Unit = {}, onClick: () -> Unit,
): Modifier = if (ui.phone) press(pressScale, onLongClick = onMenu, onClick = onClick) else composed {
    val sound = LocalNavSound.current
    val keys = remember { SelectKeyState() }
    val mine by remember(page, key) { derivedStateOf { page.last == key } }
    var focused by remember { mutableStateOf(false) }
    val play by rememberUpdatedState(onPlay ?: onClick)
    if (focused) DisposableEffect(Unit) {
        val act = { play() }
        ui.music.playKey = act
        onDispose { if (ui.music.playKey === act) ui.music.playKey = null }
    }
    this.then(if (mine) Modifier.focusRequester(page.requester) else Modifier)
        .onFocusChanged {
            val f = it.isFocused
            if (f != focused) { focused = f; onFocus(f); if (f) { page.last = key; sound.play() } else onPress(false) }
        }
        .onKeyEvent { e ->
            val ev = e.nativeKeyEvent
            if (ev.keyCode == KeyEvent.KEYCODE_MENU && onMenu != null) { if (ev.action == KeyEvent.ACTION_UP) onMenu(); true }
            else keys.handle(ev, onClick, onMenu, onPress)
        }
        .focusable()
}

/** Left and Right stay within a row: past its ends they stop, instead of landing in the header or another row. */
internal fun Modifier.staysInRow(): Modifier = focusProperties {
    onExit = { if (requestedFocusDirection == FocusDirection.Left || requestedFocusDirection == FocusDirection.Right) cancelFocusChange() }
}.focusGroup()

/** Up past the first row leads to [nav], the menu. */
internal fun Modifier.upTo(nav: FocusRequester): Modifier = focusProperties {
    onExit = { if (requestedFocusDirection == FocusDirection.Up) nav.requestFocus() }
}.focusGroup()

/**
 * The head of a page, with its buttons: one of them in focus brings all of it into view, so up from the first song
 * the page is at its very top and the fade under the header doesn't lie over the cover. One scroll, not a second
 * after the focus's own. (Web: reveal in tv/web/src/music/shell.ts)
 */
internal fun Modifier.wholeInView(): Modifier = this then WholeInViewElement

private data object WholeInViewElement : ModifierNodeElement<WholeInViewNode>() {
    override fun create() = WholeInViewNode()
    override fun update(node: WholeInViewNode) = Unit
}
private class WholeInViewNode : Modifier.Node(), BringIntoViewModifierNode {
    override suspend fun bringIntoView(childCoordinates: LayoutCoordinates, boundsProvider: () -> Rect?) {
        bringIntoView {
            if (!isAttached || !childCoordinates.isAttached) return@bringIntoView null
            val me = requireLayoutCoordinates()
            boundsProvider()?.let { Rect(0f, 0f, me.size.width.toFloat(), me.localPositionOf(childCoordinates, it.bottomLeft).y) }
        }
    }
}

/** What has the focus stays between [above] and [below] (shares of the box), so the row after it shows. */
internal class KeepWithin(private val above: Float, private val below: Float) : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        val top = containerSize * above
        val bottom = containerSize * (1f - below)
        return when {
            offset < top -> offset - top
            offset + size > bottom -> minOf(offset + size - bottom, offset - top)
            else -> 0f
        }
    }
}
internal val PageScroll = KeepWithin(0.2f, 0.3f)
internal val RailScroll = KeepWithin(0.055f, 0.055f)

/** A page's parts come in one after the other, the first time it shows something. */
@Composable
internal fun Modifier.comesIn(i: Int, fresh: Boolean): Modifier {
    if (LocalLightweight.current) return this
    val a = remember { Animatable(if (fresh) 0f else 1f) }
    LaunchedEffect(Unit) { if (a.value < 1f) { delay(minOf(i, 6) * 30L); a.animateTo(1f, tween(Motion.T_ENTER, easing = Motion.EaseOut)) } }
    return graphicsLayer { alpha = a.value; translationY = (1f - a.value) * 12.dp.toPx() }
}

// ---- covers ----

internal fun tileText(phone: Boolean, round: Boolean): Dp = if (phone) (if (round) 30.dp else 46.dp) else if (round) 21.dp else 33.dp

/** The web's font sizes: its phone px, or half its TV px. */
internal fun mStyle(phone: Boolean, tv: Float, mobile: Float, weight: FontWeight, color: Color, tvLine: Float = 0f, mobileLine: Float = 0f, spacing: Float = 0f) =
    LumenType.style(
        (if (phone) mobile else tv / 2).sp, weight, color, letterSpacing = (if (phone) spacing else spacing / 2).sp,
        lineHeight = (if (phone) mobileLine else tvLine / 2).let { if (it > 0f) it.sp else TextUnit.Unspecified },
    )

/** An album, artist or playlist as a cover with its name: OK opens it, the play key plays it, held: its menu. */
@Composable
internal fun MusicTile(ui: MusicUi, m: MusicItem, size: Dp, page: PageFocus, key: String, modifier: Modifier = Modifier, sub: String? = null, onOpen: () -> Unit = { ui.open(m) }) {
    ui.watchHearts()
    val phone = ui.phone
    val round = m is Artist
    val on = ui.isOn(m.refs)
    var focused by remember { mutableStateOf(false) }
    var pressed by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (pressed) 0.97f else if (focused) 1.04f else 1f, if (pressed) tween(Motion.T_PRESS) else Motion.springFocus(), label = "tile")
    val rim by animateFloatAsState(if (focused) 1f else 0f, tween(Motion.T_FAST), label = "tileRim")
    val shape = if (round) CircleShape else RoundedCornerShape(if (phone) 10.dp else 9.dp)
    val align = if (round) TextAlign.Center else TextAlign.Start
    Column(
        modifier.width(size).semantics(mergeDescendants = true) { role = Role.Button }
            .musicSpot(ui, page, key, onMenu = { ui.menuOf(m, page::request) }, onPlay = { ui.toggle(m) }, pressScale = 0.96f, onFocus = { focused = it }, onPress = { pressed = it }, onClick = onOpen),
    ) {
        Box(Modifier.size(size)) {
            Box(Modifier.graphicsLayer { scaleX = scale; scaleY = scale }) {
                Cover(m.pic, size, shape, round = round)
                if (!phone) Box(Modifier.size(size).graphicsLayer { alpha = rim }.border(2.dp, LumenColors.Rim, shape))
            }
            if (m !is Playlist && ui.hearted(m.refs)) {
                // a round picture's edge at 45°: 14.64 % in from both sides
                val badge = if (phone) 17.dp else 13.dp
                val at = if (round) size * 0.1464f - badge / 2 else if (phone) 8.dp else 6.dp
                FavoriteBadge(Modifier.align(Alignment.TopEnd).offset(x = -at, y = at), badge)
            }
            if (!phone || !round) PlaySpot(ui, on, focused, round, Modifier.align(Alignment.BottomEnd)) { ui.toggle(m) }
        }
        Txt(m.title, mStyle(phone, 22f, 14.5f, FontWeight.Bold, if (on.here) LumenColors.Accent else LumenColors.Text, 28f, 19f).copy(textAlign = align), Modifier.padding(top = if (phone) 9.dp else 7.dp).fillMaxWidth())
        val line = if (round) "" else sub ?: MusicText.subtitle(m)
        if (line.isNotEmpty()) Txt(line, mStyle(phone, 19f, 13f, FontWeight.Medium, LumenColors.Muted, 25f, 17f), Modifier.padding(top = 0.5.dp).fillMaxWidth())
    }
}

/** The play circle on a cover: there with the focus and while it plays; always, small and dark, for a finger. */
@Composable
private fun PlaySpot(ui: MusicUi, on: On, focused: Boolean, round: Boolean, modifier: Modifier, size: Dp = if (ui.phone) 38.dp else 31.dp, inset: Dp = if (ui.phone) 8.dp else if (round) 3.dp else 6.dp, onClick: () -> Unit) {
    val phone = ui.phone
    val there by animateFloatAsState(if (phone || focused || on.here) 1f else 0f, tween(Motion.T_FAST), label = "playSpot")
    if (there == 0f) return
    val lit = !phone || on.here
    Box(
        modifier.padding(end = inset, bottom = inset)
            .graphicsLayer { alpha = there; val s = 0.9f + 0.1f * there; scaleX = s; scaleY = s }
            .then(if (phone) Modifier.press(0.9f, onClick = onClick).semantics { contentDescription = if (on.sounds) "Pause" else "Play" } else Modifier)
            .size(size).background(if (lit) Color.White else Color(0xB30A0D14), CircleShape),
        contentAlignment = Alignment.Center,
    ) { MToggle(on.sounds, if (lit) LumenColors.OnLight else Color.White, size * (if (phone) 0.58f else 0.55f)) }
}

/** "Jump back in": a cover lying on glass beside its name. */
@Composable
internal fun QuickTile(ui: MusicUi, m: MusicItem, page: PageFocus, key: String, modifier: Modifier) {
    val phone = ui.phone
    val on = ui.isOn(m.refs)
    var focused by remember { mutableStateOf(false) }
    val lit by animateFloatAsState(if (focused) 1f else 0f, tween(Motion.T_FAST), label = "quick")
    val scale by animateFloatAsState(if (focused) 1.015f else 1f, Motion.springFocus(), label = "quickS")
    val h = if (phone) 56.dp else 54.dp
    val shape = RoundedCornerShape(if (phone) 11.dp else 9.dp)
    ui.watchHearts()
    val heart = m !is Playlist && ui.hearted(m.refs)
    Box(modifier.graphicsLayer { scaleX = scale; scaleY = scale }) {
    Row(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) { role = Role.Button }
            .musicSpot(ui, page, key, onMenu = { ui.menuOf(m, page::request) }, onPlay = { ui.toggle(m) }, onFocus = { focused = it }) { ui.open(m) }
            .height(h).clip(shape).background(Color.White.copy(alpha = 0.06f + 0.07f * lit))
            .border(if (focused) 2.dp else 1.dp, lerp(Color(0x0DFFFFFF), LumenColors.Rim, lit), shape),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Cover(m.pic, h, RoundedCornerShape(0.dp))
        Column(Modifier.weight(1f).padding(start = if (phone) 10.dp else 11.dp, end = 8.dp)) {
            val name = mStyle(phone, 22f, 13f, FontWeight.Bold, if (on.here) LumenColors.Accent else LumenColors.Text, 28f, 17f)
            if (phone) Txt(m.title, name, maxLines = 2)
            else { Txt(m.title, name); val line = MusicText.subtitle(m); if (line.isNotEmpty()) Txt(line, mStyle(false, 19f, 13f, FontWeight.Medium, if (focused) LumenColors.Text2 else LumenColors.Muted, 25f)) }
        }
        if (!phone) Box(Modifier.padding(end = if (heart) 25.dp else 13.dp)) { PlaySpot(ui, on, focused, false, Modifier, size = 27.dp, inset = 0.dp) {} }
    }
    if (heart) FavoriteBadge(Modifier.align(Alignment.TopEnd).padding(if (phone) 4.dp else 6.dp), if (phone) 15.dp else 13.dp)
    }
}

// ---- songs ----

internal fun songHeight(phone: Boolean) = if (phone) 56.dp else 34.dp
/** Between two songs of a list: the focused one stands clear of its neighbours. */
internal val SONG_GAP = 6.dp

/**
 * A song in a list: its number (the play glyph with the focus, the moving bars while it plays), its names,
 * its heart if given, its length. [album]: with the album's column (TV playlists); [artist]: left out where
 * it is the page's own; [blank]: the song is still being read; [twins]: its copies on other servers are looked for.
 */
@Composable
internal fun SongRow(
    ui: MusicUi, t: Track, n: String, page: PageFocus, key: String, modifier: Modifier = Modifier,
    art: Boolean = false, album: Boolean = false, artist: String? = null, blank: Boolean = false, wide: Boolean = false, twins: Boolean = true, onPlay: () -> Unit,
) {
    ui.watchHearts()
    if (twins) LaunchedEffect(t) { ui.music.twins.want(t) }
    val phone = ui.phone
    val on = ui.isOn(t)
    var focused by remember { mutableStateOf(false) }
    val go = { if (blank) Unit else if (on.here) ui.player.toggle() else onPlay() }
    val menu = { if (!blank) ui.menuOf(t, onPlay, page::request) }
    val shape = RoundedCornerShape(if (phone) 11.dp else 7.dp)
    val soft = if (focused) LumenColors.Text2 else LumenColors.Muted
    Row(
        modifier.semantics(mergeDescendants = true) { role = Role.Button }
            .musicSpot(ui, page, key, onMenu = menu, pressScale = 0.985f, onFocus = { focused = it }, onClick = go)
            .height(songHeight(phone)).clip(shape)
            .then(if (focused) Modifier.background(Color(0x1FFFFFFF)).border(1.5.dp, LumenColors.Rim, shape) else Modifier)
            .padding(start = 4.dp, end = if (phone) 0.dp else 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!phone || !art) Box(Modifier.padding(end = if (phone) 6.dp else 0.dp).width(if (phone) 34.dp else if (wide) 42.dp else 32.dp), contentAlignment = Alignment.Center) {
            when {
                focused && !blank -> MToggle(on.sounds, Color.White, 15.dp)
                on.here -> Equaliser(on.sounds, if (phone) 20.dp else 12.dp)
                else -> Txt(n, mStyle(phone, 22f, 14f, FontWeight.SemiBold, LumenColors.Muted))
            }
        }
        if (art) {
            val s = if (phone) 42.dp else 26.dp
            Box(Modifier.padding(end = if (phone) 12.dp else 10.dp), contentAlignment = Alignment.Center) {
                Cover(t.pic, s, RoundedCornerShape(if (phone) 7.dp else 4.5.dp), dim = phone && on.here)
                if (phone && on.here) Equaliser(on.sounds, 20.dp)
            }
        }
        if (blank) Column(Modifier.weight(1f)) {
            Box(Modifier.fillMaxWidth(0.34f).height(if (phone) 11.dp else 7.dp).background(Color(0x14FFFFFF), CircleShape))
            Box(Modifier.padding(top = if (phone) 8.dp else 5.dp).fillMaxWidth(0.2f).height(if (phone) 9.dp else 6.dp).background(Color(0x0DFFFFFF), CircleShape))
        } else Column(Modifier.weight(if (album && !phone) 1.5f else 1f)) {
            Txt(t.title, mStyle(phone, 24f, 15f, FontWeight.SemiBold, if (on.here) LumenColors.Accent else LumenColors.Text, 30f, 20f))
            val by = MusicText.by(t)
            if (by.isNotEmpty() && by != artist) Txt(by, mStyle(phone, 19f, 13f, FontWeight.Medium, soft, 24f, 17f))
        }
        if (album && !phone && !blank) Txt(t.album, mStyle(false, 21f, 13f, FontWeight.Medium, soft), Modifier.weight(1f).padding(start = 15.dp))
        if (ui.hearted(t.refs)) Canvas(Modifier.padding(start = if (phone) 7.dp else 8.dp).size(if (phone) 17.dp else 13.dp)) { drawHeart(true, LumenColors.Favorite) }
        else if (album && !phone) Spacer(Modifier.width(21.dp)) // (the album column stays one)
        Txt(if (t.durationMs > 0) MusicText.clock(t.durationMs) else "", mStyle(phone, 21f, 13f, FontWeight.Medium, soft).copy(textAlign = TextAlign.End, fontFeatureSettings = "tnum"), Modifier.width(if (phone) 46.dp else 45.dp))
        if (phone) Box(Modifier.press(0.9f, onClick = menu).size(38.dp, 44.dp).semantics { contentDescription = "More" }, contentAlignment = Alignment.Center) { MIcon(MGlyph.MORE, LumenColors.Text2.copy(alpha = 0.6f), 20.dp) }
    }
}

private val EQ_MS = intArrayOf(620, 470, 760, 540)
private val EQ_REST = floatArrayOf(0.42f, 0.8f, 0.55f, 0.3f)

/** The moving bars of the playing song; they stand still while it is paused, and in Lightweight mode. */
@Composable
internal fun Equaliser(moving: Boolean, size: Dp, color: Color = LumenColors.Accent) {
    val heights = if (!moving || LocalLightweight.current) null else rememberInfiniteTransition(label = "eq").let { t ->
        EQ_MS.map { ms -> t.animateFloat(0.2f, 1f, infiniteRepeatable(tween(ms, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "eqBar") }
    }
    Canvas(Modifier.size(size)) {
        val w = this.size.width / 6f
        for (i in 0 until 4) {
            val h = this.size.height * (heights?.get(i)?.value ?: EQ_REST[i])
            drawRoundRect(color, Offset(i * (this.size.width - w) / 3f, this.size.height - h), Size(w, h), CornerRadius(w / 2))
        }
    }
}

// ---- buttons ----

/** The pages' buttons: the app's pill ([accent]: lit, for Play), with music's glyphs. [faint]: there is no doing it; it says why. */
@Composable
internal fun MusicButton(
    ui: MusicUi, page: PageFocus, key: String, label: String, modifier: Modifier = Modifier, accent: Boolean = false, faint: Boolean = false, iconOnly: Boolean = false,
    compact: Boolean = false, onClick: () -> Unit, icon: @Composable (Color) -> Unit, word: (@Composable (Color) -> Unit)? = null,
) {
    val phone = ui.phone
    var focused by remember { mutableStateOf(false) }
    var pressed by remember { mutableStateOf(false) }
    val fill by animateFloatAsState(if (focused) 1f else 0f, tween(Motion.T_QUICK), label = "mbFill")
    val scale by animateFloatAsState(if (pressed) 0.96f else if (focused) 1.05f else 1f, if (pressed) tween(Motion.T_PRESS) else Motion.springPress(), label = "mbScale")
    val fg = lerp(if (accent) LumenColors.OnLight else Color(0xFFE6EAF2), LumenColors.OnLight, fill)
    val shape = RoundedCornerShape(if (phone) 12.dp else 10.dp)
    Row(
        modifier.graphicsLayer { scaleX = scale; scaleY = scale }
            .semantics(mergeDescendants = true) { contentDescription = label; role = Role.Button }
            .musicSpot(ui, page, key, onFocus = { focused = it }, onPress = { pressed = it }, onClick = onClick)
            .height(if (!phone) 38.dp else if (compact) 42.dp else 46.dp)
            .background(lerp(if (accent) LumenColors.Accent else LumenColors.Fill, Color.White, fill), shape)
            .then(if (accent) Modifier else Modifier.border(1.dp, lerp(LumenColors.Border, Color.White, fill), shape))
            .padding(horizontal = if (iconOnly) 14.dp else if (phone) 16.dp else 15.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
    ) {
        Row(Modifier.graphicsLayer { alpha = if (faint) 0.32f else 1f }, verticalAlignment = Alignment.CenterVertically) {
            icon(fg)
            if (!iconOnly) Box(Modifier.padding(start = if (phone) 7.dp else 5.dp)) { if (word != null) word(fg) else Txt(label, buttonText(phone, fg)) }
        }
    }
}
private fun buttonText(phone: Boolean, c: Color) = if (phone) LumenType.style(15.sp, FontWeight.Bold, c) else LumenType.Button.copy(color = c)

/** The big Play: pause while what it starts plays, and on with it from there. The two words lie on each other, so it keeps its width. */
@Composable
internal fun PlayButton(ui: MusicUi, page: PageFocus, key: String, on: On, modifier: Modifier = Modifier, compact: Boolean = false, onPlay: () -> Unit) {
    val m by animateFloatAsState(if (on.sounds) 1f else 0f, tween(if (LocalLightweight.current) 0 else Motion.T_FADE), label = "word")
    MusicButton(ui, page, key, if (on.sounds) "Pause" else "Play", modifier, accent = true, compact = compact, onClick = { if (on.here) ui.player.toggle() else onPlay() }, icon = { c ->
        // "Play" is the shorter word: glyph and word stand half the difference further in
        MToggle(on.sounds, c, if (ui.phone) 21.dp else 16.dp, Modifier.graphicsLayer { translationX = 5.dp.toPx() * (1f - m) })
    }) { c ->
        Txt("Pause", buttonText(ui.phone, c), Modifier.graphicsLayer { alpha = m })
        Txt("Play", buttonText(ui.phone, c), Modifier.graphicsLayer { alpha = 1f - m; translationX = 6.dp.toPx() * (1f - m) })
    }
}

@Composable
internal fun ShuffleButton(ui: MusicUi, page: PageFocus, key: String, modifier: Modifier = Modifier, compact: Boolean = false, onClick: () -> Unit) =
    MusicButton(ui, page, key, "Shuffle", modifier, compact = compact, onClick = onClick, icon = { c -> MIcon(MGlyph.SHUFFLE, c, if (ui.phone) 21.dp else 16.dp) })

/** The heart beside Play. Where there can be none (Plex only, or switched off) it stays, faint, and says why. */
@Composable
internal fun HeartButton(ui: MusicUi, page: PageFocus, key: String, refs: List<MusicRef>) {
    ui.watchHearts()
    val can = ui.canHeart(refs)
    val on = can && ui.hearted(refs)
    val label = if (on) "Favorited" else "Favorite"
    MusicButton(ui, page, key, label, faint = !can, iconOnly = ui.phone, onClick = { if (can) ui.heart(refs) else ui.say(ui.noHeart(refs)) }, icon = { c ->
        Canvas(Modifier.size(if (ui.phone) 21.dp else 16.dp)) { drawHeart(on, c) }
    })
}

/** A dot between two facts. */
@Composable
internal fun Dot(phone: Boolean) = Box(Modifier.padding(horizontal = if (phone) 7.dp else 6.dp).size(2.5.dp).drawBehind { drawCircle(LumenColors.Muted.copy(alpha = 0.6f)) })
