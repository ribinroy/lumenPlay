package com.ribin.lumenplay.ui.music

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ribin.lumenplay.core.music.MusicPlayer
import com.ribin.lumenplay.core.music.NowSong
import com.ribin.lumenplay.core.music.PhoneSwipes
import com.ribin.lumenplay.core.music.QueueEntry
import com.ribin.lumenplay.ui.theme.LocalLightweight
import com.ribin.lumenplay.ui.theme.Motion
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** A finger on its way, in dp and dp per ms. [off]: the system took it, or somebody else did. */
internal class Lift(val dx: Float, val dy: Float, val vx: Float, val vy: Float, val off: Boolean)

/**
 * One finger, followed until it is lifted ([PhoneSwipes.axis]). [begin]: it moves, and this way: go on? If
 * not, it is left to others, or with [alone] to nobody: what moved is no tap. Put it where nothing moves with
 * the finger. Web port: tv/web/src/music/finger.ts.
 */
internal suspend fun PointerInputScope.detectFinger(
    down: (Offset) -> Boolean = { true }, alone: Boolean = false,
    begin: (PhoneSwipes.Axis, Float, Float) -> Boolean, move: (Float, Float) -> Unit, end: (Lift) -> Unit,
) = awaitEachGesture {
    val first = awaitFirstDown(requireUnconsumed = false)
    if (!down(first.position)) return@awaitEachGesture
    val speed = VelocityTracker().apply { addPosition(first.uptimeMillis, Offset.Zero) }
    var way: PhoneSwipes.Axis? = null
    var mine = false
    var d = Offset.Zero
    fun lift(off: Boolean) { if (mine) { mine = false; val v = speed.calculateVelocity(); end(Lift(d.x, d.y, v.x / 1000f, v.y / 1000f, off)) } }
    try {
        while (true) {
            val c = awaitPointerEvent().changes.firstOrNull { it.id == first.id } ?: break
            val up = c.changedToUpIgnoreConsumed()
            if (up && c.isConsumed) { lift(true); break }
            if (way == null && c.isConsumed) break
            // (a slow frame: it may have moved only as it was lifted)
            val to = (c.position - first.position) / density
            if (!up || to != d) { d = to; speed.addPosition(c.uptimeMillis, d) }
            if (way == null) {
                way = PhoneSwipes.axis(d.x, d.y)
                if (way == null) { if (up) break else continue }
                mine = begin(way, d.x, d.y)
                if (!mine && !alone) break
            }
            c.consume()
            if (mine) move(d.x, d.y)
            if (up) { lift(false); break }
        }
    } finally { lift(true) }
}

/** A finger pulls Now playing up from the bar: [at] = how far it is (0..1), until it stands by itself ([held] = false). */
@Stable
internal class Hand(at: Float) {
    var at by mutableFloatStateOf(at)
    var let by mutableStateOf(false)
    var held by mutableStateOf(true)
    /** What lies over the page below (the bar, the tab bar) goes first. */
    val veil: Float get() = (1f - at * 6f).coerceAtLeast(0f)
}

/** The playing song's cover as one of a row: its neighbours, and how far a finger has it moved ([x], in px). */
@Stable
internal class CoverDeck(private val p: MusicPlayer) {
    var cur by mutableStateOf(p.now.value)
        private set
    var next by mutableStateOf<QueueEntry?>(null)
        private set
    var prev by mutableStateOf<QueueEntry?>(null)
        private set
    /** Goes along with a swipe: a picture keeps its key as it changes from neighbour to cover, so nothing rolls or loads again. */
    var turn by mutableIntStateOf(0)
        private set
    var x by mutableFloatStateOf(0f)
    var moving by mutableStateOf(false)

    init { look() }
    private fun look() {
        val q = p.queue.value
        next = PhoneSwipes.neighbour(q, 1)?.let(q.entries::get)
        prev = PhoneSwipes.neighbour(q, -1)?.let(q.entries::get)
    }
    /** The player says what plays now. */
    fun see(now: NowSong?) { if (now != null && now != cur) cur = now; look() }

    /** On to the neighbour ([dir] as in [PhoneSwipes]), whose cover stays just where it is; [step]: from one cover to the next. */
    fun go(dir: Int, step: Float) {
        val q = p.queue.value
        val i = PhoneSwipes.neighbour(q, dir) ?: return
        p.jump(i, dir)
        val now = p.now.value
        if (now?.entry?.id == q.entries[i].id && moving) { turn += dir; x += dir * step }
        see(now)
    }
}

private const val SETTLE_MS = 300
private val GAP = 24.dp

/**
 * Now playing's cover on a phone: a finger moves it sideways with its neighbours beside it, to another song or
 * back. [room]: as wide as the covers may be seen; [framed]: the names stand beside it, so the row is only
 * seen through the cover's own frame. Web port: tv/web/src/music/deck.ts.
 */
@Composable
internal fun SwipeCover(ui: MusicUi, size: Dp, room: Dp, framed: Boolean) {
    val p = ui.player
    val light = LocalLightweight.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val deck = remember { CoverDeck(p) }
    LaunchedEffect(deck) { combine(p.now, p.queue) { n, _ -> n }.collect { deck.see(it) } }
    val now = deck.cur ?: return
    // (songs skipped past load no neighbours)
    var near by remember { mutableStateOf(false) }
    LaunchedEffect(now.entry.id) { near = false; delay(400); near = true }
    val state by p.state.collectAsState()
    val calm by animateFloatAsState(if (state.on) 1f else 0.94f, tween(if (light) 0 else 500, easing = Motion.EaseOut), label = "npArt")
    val shape = RoundedCornerShape(20.dp)
    val step = with(density) { (if (framed) size else size + maxOf(GAP, (room - size) / 2)).toPx() }
    var place by remember { mutableStateOf<LayoutCoordinates?>(null) }
    Box(
        Modifier.size(size).onPlaced { place = it }.pointerInput(size, step, light) {
            var settling: Job? = null
            var from = 0f
            var song = -1L
            val wide = size.value
            fun settle() { settling = scope.launch { animate(deck.x, 0f, 0f, tween(SETTLE_MS, easing = Motion.EaseOut)) { v, _ -> deck.x = v }; deck.moving = false } }
            detectFinger(
                down = { o ->
                    val c = place
                    c != null && c.isAttached && !PhoneSwipes.atEdge(c.localToRoot(o).x / density.density, generateSequence(c) { it.parentLayoutCoordinates }.last().size.width / density.density)
                },
                begin = { way, dx, _ ->
                    if (way != PhoneSwipes.Axis.X) return@detectFinger false
                    song = deck.cur?.entry?.id ?: -1L
                    if (!light) { settling?.cancel(); from = deck.x - dx * density.density; deck.moving = true }
                    true
                },
                move = { dx, _ ->
                    // (the song ended under the finger: another cover comes in by itself)
                    if (!light && song == deck.cur?.entry?.id) {
                        deck.x = PhoneSwipes.pull((from + dx * density.density).coerceIn(-step, step), wide * density.density, deck.next != null, deck.prev != null)
                    } else if (!light && settling?.isActive != true) settle()
                },
                end = { l ->
                    val to = if (l.off || song != deck.cur?.entry?.id) 0 else PhoneSwipes.cover(l.dx, l.vx, wide, deck.next != null, deck.prev != null)
                    if (to != 0) deck.go(to, step)
                    if (!light) { settling?.cancel(); settle() }
                },
            )
        }.then(if (framed) Modifier.clip(shape) else Modifier),
    ) {
        for (slot in -1..1) key(deck.turn + slot) {
            val pic = when (slot) { 0 -> now.track.pic; 1 -> deck.next?.track?.pic; else -> deck.prev?.track?.pic }
            if (slot == 0 || (near || deck.moving) && (if (slot > 0) deck.next else deck.prev) != null) Box(
                Modifier.graphicsLayer {
                    translationX = deck.x + slot * step
                    scaleX = calm; scaleY = calm
                    alpha = if (slot == 0 || deck.moving) 1f else 0f
                },
            ) { SongCover(pic, size, if (slot == 0) now.way else 0, shape, seed = if (slot == 0) 44.dp else null) }
        }
    }
}
