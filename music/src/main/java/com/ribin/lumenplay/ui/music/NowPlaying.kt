package com.ribin.lumenplay.ui.music

import android.content.Context
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isUnspecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ribin.lumenplay.ui.home.Deferred
import com.ribin.lumenplay.core.music.CoverContrast
import com.ribin.lumenplay.core.music.MusicText
import com.ribin.lumenplay.core.music.MusicType
import com.ribin.lumenplay.core.music.NowSong
import com.ribin.lumenplay.core.music.PlayQueue
import com.ribin.lumenplay.core.music.PlayState
import com.ribin.lumenplay.ui.components.AmbientGlow
import com.ribin.lumenplay.ui.components.HeaderLogo
import com.ribin.lumenplay.ui.components.HeaderTabs
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.components.isSelectKey
import com.ribin.lumenplay.ui.components.requestWhenAttached
import com.ribin.lumenplay.ui.phone.CircleBtn
import com.ribin.lumenplay.ui.phone.PhoneAmbient
import com.ribin.lumenplay.ui.phone.PhoneHeaderTabs
import com.ribin.lumenplay.ui.phone.TOP_BAR_H
import com.ribin.lumenplay.ui.theme.Grid
import com.ribin.lumenplay.ui.theme.LocalLightweight
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType
import com.ribin.lumenplay.ui.theme.Motion
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

internal enum class Side { QUEUE, LYRICS }

/** What was last chosen to stand beside the cover. */
private class SideChoice(ctx: Context) {
    private val prefs = ctx.applicationContext.getSharedPreferences("music", Context.MODE_PRIVATE)
    var side: Side
        get() = if (prefs.getString("side", null) == "lyrics") Side.LYRICS else Side.QUEUE
        set(v) = prefs.edit().putString("side", if (v == Side.LYRICS) "lyrics" else "queue").apply()
}

/** How Now playing comes and goes: out of the bar, as a sheet (phones), up a little, or faded in (Lightweight; between pages). */
private enum class Arrive { FLY, SHEET, RISE, FADE }

/** Longer than a finger stays on the bar. */
private const val HOLD_MS = 600_000
private val FlyEase = CubicBezierEasing(0.3f, 0.85f, 0.25f, 1f)
private val RiseEase = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f)
private val SheetIn = CubicBezierEasing(0.2f, 0.85f, 0.25f, 1f)
private val SheetOut = CubicBezierEasing(0.3f, 0f, 0.15f, 1f)

/** One part's way in, 0..1, and out again. */
@Composable
private fun AnimatedVisibilityScope.part(inMs: Int, inEase: Easing, outMs: Int, outEase: Easing = inEase, wait: Int = 0): State<Float> = transition.animateFloat(
    { if (targetState == EnterExitState.Visible) tween(inMs, wait, inEase) else tween(outMs, 0, outEase) }, label = "np",
) { if (it == EnterExitState.Visible) 1f else 0f }

/**
 * Now playing: the cover, the song, one row of controls, and the queue or the lyrics beside it (phones: a
 * sheet over it). [covered]: another page lies on it (it comes back from there, and does not go to the
 * bar). Web port: tv/web/src/music/nowPlaying.ts.
 */
@Composable
fun AnimatedVisibilityScope.NowPlayingScreen(ui: MusicUi, covered: () -> Boolean, onBack: () -> Unit) {
    val light = LocalLightweight.current
    val player = ui.player
    val live by player.now.collectAsState()
    // Stop closes the page: it leaves as it was, not empty
    var last by remember { mutableStateOf(live) }
    SideEffect { if (live != null) last = live }
    val leaving = transition.targetState == EnterExitState.PostExit
    // (the remote's Stop key and the system's don't come by here: the page goes with them too)
    val stopped by ui.music.stopped.collectAsState()
    LaunchedEffect(stopped) { if (stopped != null && last != null) ui.closePlaying() }
    val now = live ?: last.takeIf { leaving }

    // ---- how it comes, and goes ----
    var came by rememberSaveable { mutableStateOf(false) }
    val density = LocalDensity.current
    val arrival = remember {
        when {
            light || came -> Arrive.FADE
            ui.phone -> Arrive.SHEET
            ui.bar.shown || ui.bar.art?.isAttached == true || ui.bar.row?.cover() != null -> Arrive.FLY
            else -> Arrive.RISE
        }
    }
    LaunchedEffect(Unit) { came = true }
    // going back: into the bar if that will be there; under another page it only fades
    val how = if (!leaving) arrival else remember { if (light || covered()) Arrive.FADE else if (ui.phone) Arrive.SHEET else if (player.track != null) Arrive.FLY else Arrive.RISE }
    val fade = part(if (light) 160 else 260, LinearEasing, if (how == Arrive.FADE) 160 else 200)
    val fly = part(400, FlyEase, 340)
    val sheet = part(420, SheetIn, 340, SheetOut)
    // a finger pulls it up from the bar: under it until it is let go and has come to stand
    val hand = remember { ui.bar.hand }
    LaunchedEffect(hand) { if (hand != null) { snapshotFlow { hand.let && hand.at >= 1f && sheet.value >= 1f }.first { it }; hand.held = false } }
    // (and as long as that takes, its arrival isn't over: the page below is kept)
    transition.animateFloat({ if (hand?.held == true) tween(HOLD_MS) else snap() }, label = "npHold") { if (it != EnterExitState.Visible) 0f else if (hand?.held == true) 1f else 2f }
    val name = part(340, RiseEase, 300, wait = 70)
    val line = part(340, RiseEase, 300, wait = 100)
    val keys = part(340, RiseEase, 300, wait = 130)
    val spot = remember(how) { if (how == Arrive.FLY) with(density) { ui.bar.spot(SLIDE.toPx()) } else null }
    // (the bar lies over the page: as the cover gets there, the bar's own takes over)
    // (the card on the Music page lies under it: only once it is there)
    val landed by remember(leaving) { derivedStateOf { leaving && fly.value < if (spot?.card == true) 0.01f else 0.15f } }
    DisposableEffect(how, landed) { ui.bar.lent = how == Arrive.FLY && !landed; onDispose { ui.bar.lent = false } }

    // a phone's page grows out of the bar: its upper edge is the bar's, the bar's cover grows into the large one
    val from = remember(how, leaving) { if (how == Arrive.SHEET && player.track != null && ui.bar.top > 0f) ui.bar.top else null }
    val up: () -> Float = remember(how, leaving, hand) {
        { if (how != Arrive.SHEET) 1f else if (hand?.held != true) sheet.value else if (leaving) minOf(hand.at, sheet.value) else hand.at }
    }
    DisposableEffect(up, from) {
        if (from != null) ui.bar.rising = up
        onDispose { if (ui.bar.rising === up) ui.bar.rising = null }
    }
    val stands by remember(up, leaving) { derivedStateOf { how != Arrive.SHEET || !leaving && up() >= 1f } }
    val topKeys by animateFloatAsState(if (stands) 1f else 0f, tween(if (stands) 220 else 90), label = "npTop")
    var ground by remember { mutableStateOf<LayoutCoordinates?>(null) }

    val page = rememberPageFocus("play")
    val ctx = LocalContext.current
    val choice = remember { SideChoice(ctx) }
    var wish by remember { mutableStateOf(choice.side) }
    val words = rememberWords(ui, now)
    val side = if (wish == Side.LYRICS && (words.lyrics != null || words.waiting)) Side.LYRICS else Side.QUEUE
    fun choose(s: Side) { choice.side = s; wish = s }
    val glow = animateColorAsState(coverColor(now?.track?.pic, CoverContrast.GLOW), tween(600), label = "npGlow")
    val scope = rememberCoroutineScope()
    val queue = remember { QueueState(ui, scope) }

    Box(
        Modifier.fillMaxSize().graphicsLayer {
            when (how) {
                Arrive.SHEET -> translationY = (1f - up()) * (from ?: size.height)
                Arrive.RISE -> { alpha = fade.value; translationY = (1f - line.value) * 11.dp.toPx() }
                Arrive.FADE -> alpha = fade.value
                Arrive.FLY -> Unit
            }
        }.onPlaced { ground = it },
    ) {
        val veil = Modifier.graphicsLayer {
            val u = up()
            alpha = if (how == Arrive.FLY) fade.value else if (from != null) (u * 8f).coerceIn(0f, 1f) else 1f
            if (u < 1f) { clip = true; shape = ((1f - u) * 4f).coerceAtMost(1f).let { RoundedCornerShape(topStart = 18.dp * it, topEnd = 18.dp * it) } }
        }
        Box(veil.fillMaxSize().background(LumenColors.Bg))
        if (ui.phone) Deferred { PhoneAmbient(glow.value, veil) } else {
            Deferred { AmbientGlow(glow.value, veil.fillMaxSize()) }
            Box(veil.fillMaxSize()) { HeaderLogo(); HeaderTabs(downTo = page.requester) }
        }
        if (now == null) {
            Txt(
                "Nothing is playing. Pick an album to start.", mStyle(ui.phone, 26f, 16f, FontWeight.Medium, LumenColors.Muted).copy(textAlign = TextAlign.Center),
                Modifier.align(Alignment.Center).padding(24.dp), maxLines = 2,
            )
        } else {
            fun rise(t: State<Float>) = Modifier.graphicsLayer { if (how == Arrive.FLY) { alpha = t.value; translationY = (1f - t.value) * 13.dp.toPx() } }
            val art: @Composable (Dp) -> Unit = { size -> FlyingCover(ui, now, size, spot, fly) }
            if (ui.phone) PhoneNow(
                ui, now, page, queue, words, side, { choose(it) }, onBack,
                flight = if (from == null) Modifier else Modifier.outOfBar({ ground }, from, up),
                rest = if (from == null) Modifier else Modifier.graphicsLayer { alpha = ((up() - 0.4f) / 0.5f).coerceIn(0f, 1f) },
            )
            else TvNow(ui, now, page, queue, words, side, { choose(it) }, art, rise(name), rise(line), rise(keys), Modifier.graphicsLayer { if (how == Arrive.FLY) { alpha = line.value; translationX = (1f - line.value) * 35.dp.toPx() } })
        }
        // (once the page stands)
        if (ui.phone) Box(Modifier.fillMaxWidth().graphicsLayer { alpha = topKeys }) {
            PhoneHeaderTabs()
            CircleBtn(
                Modifier.align(Alignment.TopStart).padding(start = 16.dp, top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + (TOP_BAR_H - 36.dp) / 2).semantics { contentDescription = "Close" },
                size = 36.dp, onClick = onBack,
            ) { MIcon(MGlyph.DOWN, Color.White, 22.dp) }
        }
    }
}

/**
 * A phone's cover on its way out of the bar ([barTop]: that one's upper edge) and back: [up] = 0 there, 1 here. [ground]: the
 * page it lies on, which moves too.
 */
private fun Modifier.outOfBar(ground: () -> LayoutCoordinates?, barTop: Float, up: () -> Float): Modifier = composed {
    var to by remember { mutableStateOf(Offset.Unspecified) }
    onPlaced { c -> ground()?.takeIf { it.isAttached }?.let { to = it.localPositionOf(c, Offset.Zero) } }.graphicsLayer {
        val f = 1f - up()
        if (f <= 0f || to.isUnspecified || size.width <= 0f) return@graphicsLayer
        val bar = barCover(barTop)
        val z = 1f + (bar.width / size.width - 1f) * f
        translationX = (bar.center.x - to.x - size.width / 2) * f
        translationY = (bar.center.y - to.y - size.height / 2) * f - barTop * f
        scaleX = z; scaleY = z
        clip = true
        shape = RoundedCornerShape((BAR_ART_RADIUS.toPx() / z) * f + 20.dp.toPx() * (1f - f))
    }
}

/** Where Now playing's cover comes from and goes to. [card]: the Music page's, which shows only a piece of it; [ring]: inside its focus ring. */
internal class CoverSpot(val at: Rect, val card: Boolean = false, val ring: Boolean = false)

/**
 * What is to be seen of the cover ([w] x [h]) on its way: [f] = 1 on the card, where it is [scale] as large, [high] of its
 * height shows and [ring] is kept free around it, 0 = whole. In the cover's own measure; [radius] as on the card and here.
 */
internal fun coverCut(w: Float, h: Float, f: Float, scale: Float, high: Float, ring: Float, radius: Float): RoundRect {
    val side = ring / scale * f
    val top = h * (1 - high) / 2 * f + side
    return RoundRect(side, top, w - side, h - top, CornerRadius(radius + ((radius - ring) / scale - radius) * f))
}

/** The TV's cover; a little smaller while paused. [t]: how far it has come from the bar's ([spot]). */
@Composable
private fun FlyingCover(ui: MusicUi, now: NowSong, size: Dp, spot: CoverSpot?, t: State<Float>) {
    val state by ui.player.state.collectAsState()
    val calm by animateFloatAsState(if (state.on) 1f else 0.94f, tween(if (LocalLightweight.current) 0 else 500, easing = Motion.EaseOut), label = "npArt")
    var mine by remember { mutableStateOf<Rect?>(null) }
    val shape = RoundedCornerShape(CARD_RADIUS)
    val tone = if (spot?.card == true) cardColor(now.track.pic) else Color.Unspecified
    Box(
        Modifier.onPlaced { c ->
            // (the root may be scaled: the TV's canvas)
            val a = c.positionInRoot()
            val b = c.localToRoot(Offset(c.size.width.toFloat(), c.size.height.toFloat()))
            mine = Rect(a, b)
        }.graphicsLayer {
            val s = calm
            scaleX = s; scaleY = s
            val to = mine ?: return@graphicsLayer
            if (spot == null || t.value >= 1f) return@graphicsLayer
            val k = to.width / this.size.width
            val f = 1f - t.value
            translationX = (spot.at.center.x - to.center.x) / k * f
            translationY = (spot.at.center.y - to.center.y) / k * f
            val z = s + (spot.at.width / to.width - s) * f
            scaleX = z; scaleY = z
            if (spot.card) {
                val cut = coverCut(this.size.width, this.size.height, f, spot.at.width / to.width, HIGH / ART, if (spot.ring) 2.dp.toPx() else 0f, CARD_RADIUS.toPx())
                clip = true
                this.shape = object : Shape { override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density) = Outline.Rounded(cut) }
            }
        },
    ) {
        SongCover(now.track.pic, size, now.way, shape, seed = 40.dp)
        // the soft end it has there
        if (spot?.card == true) Box(Modifier.matchParentSize().graphicsLayer { alpha = (1f - t.value).coerceIn(0f, 1f) }.drawBehind { drawRect(melt(tone)) })
    }
}

// ---- on a TV ----

private val NowKeys = KeyLook(30.dp, 18.dp, 30.dp, 18.dp, 44.dp, 26.dp, rest = 0.8f)

@Composable
private fun TvNow(
    ui: MusicUi, now: NowSong, page: PageFocus, queue: QueueState, words: Words, side: Side, choose: (Side) -> Unit,
    art: @Composable (Dp) -> Unit, name: Modifier, line: Modifier, keys: Modifier, panel: Modifier,
) {
    val p = ui.player
    val scope = rememberCoroutineScope()
    val state by p.state.collectAsState()
    val q by p.queue.collectAsState()
    val timed = words.lyrics?.timed == true
    fun to(key: String) { page.last = key; scope.launch { page.requester.requestWhenAttached(12) } }
    fun toRow(i: Int, jump: Boolean = false) {
        val e = q.entries.getOrNull(i) ?: return
        page.last = "q-${e.id}"
        scope.launch { if (jump) queue.toCurrent(); page.requester.requestWhenAttached(12) }
    }
    fun toSide() { if (side == Side.LYRICS) { if (timed) to("w-${words.entry(p.positionMs)}") else to("words") } else toRow(q.at, jump = true) }
    val head = if (words.lyrics != null) (if (side == Side.LYRICS) "tab-words" else "tab-queue") else "clear"
    LaunchedEffect(Unit) {
        if (!page.requester.requestWhenAttached(30)) { page.last = "play"; page.requester.requestWhenAttached() }
    }
    // the focused song was removed, or the lyrics went with their song: what stands there now takes the focus
    LaunchedEffect(q.entries, side, words.lyrics) {
        val k = page.last
        if (k.startsWith("q-") && (side != Side.QUEUE || q.entries.none { "q-${it.id}" == k })) { if (side == Side.QUEUE && q.entries.isNotEmpty()) toRow(queue.lastRow.coerceIn(q.entries.indices)) else to("play") }
        else if ((k.startsWith("w-") || k == "words") && (side != Side.LYRICS || words.lyrics == null && !words.waiting)) to("play")
        else if (k.startsWith("tab-") && words.lyrics == null) to("play")
    }
    val by = if (state == PlayState.FAILED) "This song can't be played" else MusicText.by(now.track)
    val alone = withoutBy(by)
    LaunchedEffect(by.isEmpty()) { if (by.isEmpty() && page.last == "artist") to("title") }
    BackHandler(queue.carrying) { queue.cancel() }

    /** Where the arrows lead, by name: across to the queue and back, never by what happens to lie that way. */
    fun move(dx: Int, dy: Int): Boolean {
        val k = page.last
        val row = listOf("heart", "shuffle", "prev", "play", "next", "repeat", "stop")
        val tabs = listOfNotNull("tab-queue".takeIf { words.lyrics != null }, "tab-words".takeIf { words.lyrics != null }, "clear".takeIf { side == Side.QUEUE })
        when {
            k in row -> if (dx != 0) { val i = row.indexOf(k) + dx; if (i > row.lastIndex) toSide() else if (i >= 0) to(row[i]) } else if (dy < 0) to("seek")
            k == "seek" -> if (dx == 0) to(if (dy > 0) "play" else if (by.isEmpty()) "title" else "artist") else return false
            k == "artist" -> if (dx > 0) toSide() else if (dy != 0) to(if (dy < 0) "title" else "seek")
            k == "title" -> if (dx > 0) toSide() else if (dy > 0) to(if (by.isEmpty()) "seek" else "artist") else if (dy < 0) return false
            k in tabs -> if (dx != 0) { val i = tabs.indexOf(k) + dx; if (i < 0) to("play") else if (i < tabs.size) to(tabs[i]) } else if (dy > 0) toSide() else return false
            k.startsWith("q-") -> {
                val i = q.entries.indexOfFirst { "q-${it.id}" == k }
                if (dx < 0) to("play") else if (dy < 0 && i <= 0) to(head) else if (dy != 0 && i + dy in q.entries.indices) { queue.lastRow = i + dy; toRow(i + dy) }
            }
            k.startsWith("w-") -> {
                val i = k.drop(2).toInt()
                if (dx < 0) to("play") else if (dy < 0 && i <= 0) to(head) else if (dy != 0 && i + dy in words.lyrics?.lines.orEmpty().indices) { words.read(i + dy); to("w-${i + dy}") }
            }
            k == "words" -> if (dx < 0) to("play") else if (dy != 0) scope.launch { if (!words.scroll(dy) && dy < 0) to(head) }
            else -> return false
        }
        return true
    }

    Row(
        Modifier.fillMaxSize().padding(start = Grid.EdgeX, end = Grid.EdgeX, top = 60.dp, bottom = 28.dp).onPreviewKeyEvent { e ->
            val ev = e.nativeKeyEvent
            val dx = if (ev.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) -1 else if (ev.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) 1 else 0
            val dy = if (ev.keyCode == KeyEvent.KEYCODE_DPAD_UP) -1 else if (ev.keyCode == KeyEvent.KEYCODE_DPAD_DOWN) 1 else 0
            val down = ev.action == KeyEvent.ACTION_DOWN
            if (queue.carrying) return@onPreviewKeyEvent when {
                dy != 0 -> { if (down) queue.step(dy); true }
                dx != 0 -> true
                isSelectKey(ev.keyCode) -> queue.onDropKey(ev)
                else -> false
            }
            if (dx == 0 && dy == 0) false else if (down) move(dx, dy) else false
        },
    ) {
        Column(Modifier.weight(1f).fillMaxHeight().padding(end = 36.dp), Arrangement.Center, Alignment.CenterHorizontally) {
            art(265.dp)
            Column(Modifier.padding(top = 17.dp).width(350.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                // (the title stays where it is; what is under the names closes up)
                val up = Modifier.graphicsLayer { translationY = -alone.value * 20.sp.toPx() }
                Column(name.fillMaxWidth()) {
                    NameLine(ui, page, "title", now.track.title, now.way, mStyle(false, 44f, 24f, FontWeight.ExtraBold, LumenColors.Text, 58f, spacing = -0.8f), 0) { now.track.albumRef?.let { ui.open(MusicType.ALBUM, it) } }
                    NameLine(
                        ui, page, "artist", by, now.way,
                        mStyle(false, 27f, 16f, FontWeight.Medium, if (state == PlayState.FAILED) LumenColors.Danger else LumenColors.Muted, 40f), 50,
                    ) { now.track.artistRef?.let { ui.open(MusicType.ARTIST, it) } }
                }
                SeekLine(ui, page, up.then(line).padding(top = 9.dp), timeSp = 10f)
                Row(up.then(keys).padding(top = 8.dp).fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    HeartKey(ui, page, now.track, 30.dp, 16.5.dp, rest = 0.8f)
                    TransportKeys(ui, page, NowKeys)
                    // (as wide as the heart: play stays in the middle)
                    RoundKey(ui, page, "stop", "Stop", 30.dp, rest = 0.8f, onClick = { ui.stop() }) { MIcon(MGlyph.STOP, it, 18.dp) }
                }
            }
        }
        val shape = RoundedCornerShape(16.dp)
        Box(panel.width(390.dp).fillMaxHeight().background(Color(0x0DFFFFFF), shape).border(1.dp, Color(0x14FFFFFF), shape)) {
            Row(Modifier.padding(start = 17.dp, end = 13.dp, top = 10.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                SideTabs(ui, page, words, side, choose)
                Txt(
                    if (queue.carrying) "▲ ▼ move · OK drop · Back cancel" else if (side == Side.QUEUE && !q.isEmpty) q.place else "",
                    mStyle(false, 20f, 13f, FontWeight.SemiBold, LumenColors.Muted), Modifier.weight(1f).padding(start = 8.dp),
                )
                if (side == Side.QUEUE) TextKey(ui, page, "clear", "Clear", 10f) { ui.stop() }
            }
            Box(Modifier.padding(start = 7.dp, end = 7.dp, top = 40.dp, bottom = 7.dp)) {
                if (side == Side.LYRICS) LyricsView(ui, page, words) else QueueList(ui, page, queue)
            }
        }
    }
}

/** A name that leads somewhere: white with the focus. */
@Composable
private fun NameLine(ui: MusicUi, page: PageFocus, key: String, text: String, way: Int, style: TextStyle, delayMs: Long, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    RollText(
        text, way, if (focused) style.copy(color = LumenColors.OnLight) else style,
        Modifier.fillMaxWidth().musicSpot(ui, page, key, onPlay = ui.player::toggle, onFocus = { focused = it }, onClick = onClick),
        line = Modifier.background(Color.White.copy(alpha = if (focused) 0.94f else 0f), RoundedCornerShape(7.dp)).padding(horizontal = 9.dp), align = Alignment.Center, delayMs = delayMs,
    )
}

@Composable
internal fun TextKey(ui: MusicUi, page: PageFocus, key: String, text: String, sizeSp: Float, chosen: Boolean? = null, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val phone = ui.phone
    val fg = if (focused) LumenColors.OnLight else if (chosen == true) Color.White else LumenColors.Muted
    Box(
        Modifier.semantics { contentDescription = text }.musicSpot(ui, page, key, onPlay = ui.player::toggle, onFocus = { focused = it }, onClick = onClick)
            .background(if (focused) Color(0xF0FFFFFF) else if (chosen == true) Color(0x1AFFFFFF) else Color.Transparent, CircleShape)
            .padding(horizontal = if (phone) 13.dp else 9.dp, vertical = if (phone) 8.dp else 4.dp),
    ) { Txt(text, LumenType.style(sizeSp.sp, if (chosen != null) FontWeight.ExtraBold else FontWeight.Bold, fg)) }
}

/** "Queue", and "Lyrics" beside it while the song has them. */
@Composable
internal fun SideTabs(ui: MusicUi, page: PageFocus, words: Words, side: Side, choose: (Side) -> Unit) {
    val sp = if (ui.phone) 17f else 12.5f
    if (words.lyrics == null) { Txt("Queue", LumenType.style(if (ui.phone) 20.sp else 14.sp, FontWeight.ExtraBold, LumenColors.Text, letterSpacing = (-0.15).sp)); return }
    Row(Modifier.offset(x = (-6).dp), Arrangement.spacedBy(3.dp)) {
        TextKey(ui, page, "tab-queue", "Queue", sp, side == Side.QUEUE) { choose(Side.QUEUE) }
        TextKey(ui, page, "tab-words", "Lyrics", sp, side == Side.LYRICS) { choose(Side.LYRICS) }
    }
}

// ---- on a phone ----

private val PhoneKeys = KeyLook(48.dp, 27.dp, 60.dp, 37.dp, 76.dp, 45.dp, rest = 0.8f)
private val PhoneKeysLow = KeyLook(48.dp, 27.dp, 52.dp, 33.dp, 62.dp, 38.dp, rest = 0.8f)

@Composable
private fun BoxScope.PhoneNow(
    ui: MusicUi, now: NowSong, page: PageFocus, queue: QueueState, words: Words, side: Side, choose: (Side) -> Unit,
    onBack: () -> Unit, flight: Modifier, rest: Modifier,
) {
    val state by ui.player.state.collectAsState()
    var open by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val pull = remember { Animatable(0f) }
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val foot = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    BoxWithConstraints(
        Modifier.fillMaxSize().padding(top = top + TOP_BAR_H, bottom = foot + 14.dp)
            // pulled down it closes, as it came
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragEnd = { if (pull.value > 110.dp.toPx()) onBack(); scope.launch { pull.animateTo(0f, Motion.springPress()) } },
                    onDragCancel = { scope.launch { pull.animateTo(0f) } },
                ) { c, dy -> c.consume(); scope.launch { pull.snapTo((pull.value + dy).coerceAtLeast(0f)) } }
            }.graphicsLayer { translationY = pull.value * 0.6f },
    ) {
        val w = maxWidth
        val h = maxHeight
        val low = w > h && h < 300.dp
        val keys = if (low) PhoneKeysLow else PhoneKeys
        val names: @Composable (Modifier) -> Unit = { m ->
            val failed = state == PlayState.FAILED
            val by = if (failed) "This song can't be played" else MusicText.by(now.track)
            val alone = withoutBy(by)
            val up = Modifier.graphicsLayer { translationY = -alone.value * 23.sp.toPx() }
            Column(m.widthIn(max = 480.dp).fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        RollText(now.track.title, now.way, mStyle(true, 44f, 24f, FontWeight.ExtraBold, LumenColors.Text, 58f, 32f, -0.3f), Modifier.fillMaxWidth().musicSpot(ui, page, "title") { now.track.albumRef?.let { ui.open(MusicType.ALBUM, it) } })
                        RollText(
                            by, now.way, mStyle(true, 27f, 16f, FontWeight.Medium, if (failed) LumenColors.Danger else LumenColors.Muted, 40f, 23f),
                            Modifier.fillMaxWidth().musicSpot(ui, page, "artist") { now.track.artistRef?.let { ui.open(MusicType.ARTIST, it) } }, delayMs = 50,
                        )
                    }
                    MuteKey(ui, page, 48.dp, 25.dp, Modifier.offset(x = 11.dp))
                    if (words.lyrics != null) RoundKey(ui, page, "open-words", "Lyrics", 48.dp, Modifier.offset(x = 11.dp), rest = 0.8f, onClick = { choose(Side.LYRICS); open = true }) { MIcon(MGlyph.WORDS, it, 27.dp) }
                }
                // over the line what belongs to the song and the queue; under it only previous, play, next
                Row(up.padding(top = if (low) 0.dp else 10.dp).fillMaxWidth().layout { m, c ->
                    // (the icons, not their round ground, stand on the line's ends)
                    val out = 11.dp.roundToPx()
                    val r = m.measure(c.copy(minWidth = c.maxWidth + 2 * out, maxWidth = c.maxWidth + 2 * out))
                    layout(c.maxWidth, r.height) { r.place(-out, 0) }
                }, verticalAlignment = Alignment.CenterVertically) {
                    ui.watchHearts()
                    if (ui.canHeart(now.track.refs)) HeartKey(ui, page, now.track, keys.side, 25.dp, rest = 0.8f)
                    RoundKey(ui, page, "open-queue", "Queue", keys.side, rest = 0.8f, onClick = { choose(Side.QUEUE); open = true }) { MIcon(MGlyph.QUEUE, it, 27.dp) }
                    Spacer(Modifier.weight(1f))
                    ShuffleKey(ui, page, keys.side, keys.sideIcon, keys.rest)
                    RepeatKey(ui, page, keys.side, keys.sideIcon, keys.rest)
                }
                SeekLine(ui, page, up.padding(top = if (low) 0.dp else 2.dp), stacked = true, timeSp = 12.5f)
                Row(up.padding(top = if (low) 0.dp else 6.dp).fillMaxWidth(), Arrangement.Center, Alignment.CenterVertically) { TransportKeys(ui, page, keys, mainGap = 26.dp, sides = false) }
            }
        }
        if (w > h) Row(Modifier.fillMaxSize().padding(horizontal = 26.dp), Arrangement.spacedBy(34.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
            val size = minOf(h * 0.9f, w * 0.4f)
            SwipeCover(ui, size, size, framed = true, flight)
            // (the largest text sizes would push the controls out of a window this low)
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides if (low) Density(d.density, minOf(d.fontScale, 1.15f)) else d) { names(Modifier.weight(1f, fill = false).then(rest)) }
        } else SubcomposeLayout(Modifier.fillMaxSize()) { c ->
            // the cover takes what the names and the controls leave, whatever the text size
            val edge = 26.dp.roundToPx()
            val loose = Constraints(maxWidth = c.maxWidth - 2 * edge)
            val n = subcompose("names") { names(rest) }.first().measure(loose)
            val size = minOf(w - 52.dp, h * 0.52f, (c.maxHeight - n.height).toDp() - 24.dp).coerceAtLeast(96.dp)
            val a = subcompose("cover") { SwipeCover(ui, size, w, framed = false, flight) }.first().measure(loose)
            val gap = ((c.maxHeight - n.height - a.height) / 3).coerceAtLeast(0)
            layout(c.maxWidth, c.maxHeight) { a.place((c.maxWidth - a.width) / 2, gap); n.place((c.maxWidth - n.width) / 2, a.height + 2 * gap) }
        }
    }

    // the queue or the lyrics: a sheet over the page
    val up by animateFloatAsState(if (open) 1f else 0f, tween(if (LocalLightweight.current) 0 else 340, easing = Motion.EaseOut), label = "npSheet")
    BackHandler(open) { if (queue.carrying) queue.cancel() else open = false }
    LaunchedEffect(open) { if (open && side == Side.QUEUE) queue.toCurrent() }
    if (up > 0f) {
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = up }.background(Color(0x9904060A)).pointerInput(Unit) { detectTapGestures { open = false } })
        val shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
        Box(
            Modifier.align(Alignment.BottomCenter).padding(top = top + 44.dp).widthIn(max = 640.dp).fillMaxSize().graphicsLayer { translationY = (1f - up) * size.height }
                .background(Color(0xFF141925), shape).pointerInput(Unit) { detectTapGestures { } },
        ) {
            val q by ui.player.queue.collectAsState()
            Row(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 12.dp).pointerInput(Unit) {
                    var sum = 0f
                    detectVerticalDragGestures(onDragStart = { sum = 0f }, onDragEnd = { if (sum > 50.dp.toPx()) open = false }) { c, dy -> c.consume(); sum += dy }
                },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SideTabs(ui, page, words, side) { choose(it) }
                Txt(if (side == Side.QUEUE && !q.isEmpty) q.place else "", LumenType.style(13.sp, FontWeight.SemiBold, LumenColors.Muted), Modifier.weight(1f).padding(start = 10.dp))
                if (side == Side.QUEUE) TextKey(ui, page, "clear", "Clear", 14f) { ui.stop() }
                RoundKey(ui, page, "shut", "Close", 44.dp, rest = 0.8f, onClick = { open = false }) { MIcon(MGlyph.DOWN, it, 25.dp) }
            }
            Box(Modifier.padding(start = 8.dp, end = 8.dp, top = 62.dp)) { if (side == Side.LYRICS) LyricsView(ui, page, words) else QueueList(ui, page, queue) }
        }
    }
}

/** "3 of 12"; an endless queue has no number. */
private val PlayQueue.place: String get() = feed.let { if (it == null) "${at + 1} of ${entries.size}" else if (it.mix) "Shuffling all songs" else "All songs" }
