package com.ribin.lumenplay.ui.music

import kotlinx.coroutines.currentCoroutineContext
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.withFrameNanos
import android.view.KeyEvent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.ribin.lumenplay.core.music.MusicText
import com.ribin.lumenplay.core.music.QueueEntry
import com.ribin.lumenplay.ui.components.SelectKeyState
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.components.drawHeart
import com.ribin.lumenplay.ui.theme.LocalLightweight
import com.ribin.lumenplay.ui.theme.LumenColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * The queue's list, and a song on its way to another place in it: carried by the arrows (TV) or dragged by
 * its handle (phones). The other rows make room as it goes; the queue itself changes once, when it is dropped.
 */
@Stable
internal class QueueState(private val ui: MusicUi, private val scope: CoroutineScope) {
    val list = LazyListState()
    /** The song in hand, and the rows as they stand with it. */
    var hand by mutableStateOf<Long?>(null)
        private set
    var order by mutableStateOf<List<QueueEntry>?>(null)
        private set
    /** Where the finger holds its top edge, in the list; NaN: carried, it lies in its place. */
    var top by mutableFloatStateOf(Float.NaN)
        private set
    private var from = -1
    /** The row the focus was on last, for when its song goes. */
    var lastRow = 0
    val carrying: Boolean get() = hand != null
    private val dropKey = SelectKeyState()

    fun take(id: Long, at: Float = Float.NaN) {
        val e = ui.player.queue.value.entries
        from = e.indexOfFirst { it.id == id }
        if (from < 0 || e.size < 2) return
        order = e; hand = id; top = at
    }
    private fun place(to: Int) {
        val o = order ?: return
        val i = o.indexOfFirst { it.id == hand }
        if (i < 0 || to !in o.indices || to == i) return
        // (the list holds on to its first row by name: with that one moving it would scroll along)
        list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
        order = o.toMutableList().apply { add(to, removeAt(i)) }
    }
    fun step(d: Int) {
        val i = order?.indexOfFirst { it.id == hand } ?: return
        place(i + d)
        scope.launch { show(i + d) }
    }
    private suspend fun show(i: Int) {
        val info = list.layoutInfo
        val row = info.visibleItemsInfo.firstOrNull()?.size ?: return
        val it = info.visibleItemsInfo.firstOrNull { v -> v.index == i }
        val room = info.viewportEndOffset - info.viewportStartOffset
        if (it == null) { if (i in 0 until info.totalItemsCount) list.scrollToItem(maxOf(0, i - 2)); return }
        if (it.offset < row) list.scrollBy((it.offset - row).toFloat()) else if (it.offset + row * 2 > room) list.scrollBy((it.offset + row * 2 - room).toFloat())
    }
    fun drop() {
        val to = order?.indexOfFirst { it.id == hand } ?: -1
        val was = from
        // the queue changed under it: nothing to drop into
        val same = ui.player.queue.value.entries.getOrNull(was)?.id == hand
        end()
        if (same && to >= 0 && to != was) ui.player.move(was, to)
    }
    fun cancel() = end()
    private fun end() { hand = null; order = null; top = Float.NaN; from = -1 }
    /** OK while carrying: drops as it comes up, like every OK. */
    fun onDropKey(ev: KeyEvent): Boolean = dropKey.handle(ev, ::drop)

    /** The finger moved by [dy]: past the middle of a neighbour they change places. */
    fun drag(dy: Float) {
        if (hand == null || top.isNaN()) return
        top += dy
        settle()
    }
    fun settle() {
        val o = order ?: return
        val items = list.layoutInfo.visibleItemsInfo
        val i = o.indexOfFirst { it.id == hand }
        val size = items.firstOrNull()?.size ?: return
        val mid = top + size / 2f
        val over = items.firstOrNull { mid >= it.offset && mid < it.offset + it.size + 4 } ?: if (mid < (items.first().offset)) items.first() else return
        if (over.index != i && over.index in o.indices) place(over.index)
    }
    /** Close to an edge the list runs on. */
    suspend fun run() {
        while (currentCoroutineActive()) {
            withFrameNanos { }
            if (hand == null || top.isNaN()) return
            val info = list.layoutInfo
            val size = info.visibleItemsInfo.firstOrNull()?.size ?: continue
            val room = info.viewportEndOffset
            val near = size * 0.8f
            val by = if (top < near) -(near - top) / near else if (top + size > room - near) (top + size - (room - near)) / near else 0f
            if (by != 0f && list.scrollBy(by.coerceIn(-1f, 1f) * size * 0.16f) != 0f) settle()
        }
    }
    private suspend fun currentCoroutineActive() = currentCoroutineContext().isActive

    suspend fun toCurrent() {
        if (carrying) return
        val at = ui.player.queue.value.at
        if (at < 0) return
        val room = list.layoutInfo.let { it.viewportEndOffset - it.viewportStartOffset }
        list.scrollToItem(at, -(room * 0.15f).toInt())
    }
}

@Composable
internal fun QueueList(ui: MusicUi, page: PageFocus, state: QueueState) {
    val p = ui.player
    val q by p.queue.collectAsState()
    val play by p.state.collectAsState()
    val now by p.now.collectAsState()
    val rows = state.order ?: q.entries
    // the queue changed under the one in hand; another song: back to where it plays
    LaunchedEffect(q.entries) { if (state.carrying) state.cancel() }
    LaunchedEffect(now?.entry?.id) { if (ui.phone || !page.last.startsWith("q-")) state.toCurrent() }
    val playing = q.current?.id
    val at = rows.indexOfFirst { it.id == playing }
    val foot = if (ui.phone) WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 24.dp else 25.dp
    CompositionLocalProvider(LocalBringIntoViewSpec provides QueueScroll) {
        LazyColumn(Modifier.fillMaxSize().clip(RoundedCornerShape(if (ui.phone) 0.dp else 9.dp)), state.list, contentPadding = PaddingValues(bottom = foot)) {
            itemsIndexed(rows, key = { _, e -> e.id }, contentType = { _, _ -> "q" }) { i, e ->
                QueueRow(ui, page, state, e, now = i == at, past = i < at, sounds = i == at && play.on)
            }
        }
    }
}
private val QueueScroll = KeepWithin(0.13f, 0.2f)

@Composable
private fun LazyItemScope.QueueRow(ui: MusicUi, page: PageFocus, state: QueueState, e: QueueEntry, now: Boolean, past: Boolean, sounds: Boolean) {
    ui.watchHearts()
    val t = e.track
    LaunchedEffect(t) { ui.music.twins.want(t) }
    val phone = ui.phone
    val p = ui.player
    val held = state.hand == e.id
    val dragged = held && !state.top.isNaN()
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(if (phone) 11.dp else 7.dp)
    fun place() = p.queue.value.entries.indexOfFirst { it.id == e.id }
    val go = { place().let { if (it == p.queue.value.at) p.toggle() else if (it >= 0) p.jump(it) } }
    val menu = { ui.menuOfEntry(e.id, page::request, if (phone) null else ({ state.take(e.id) })) }
    val lit = focused || held
    Row(
        // (the one under the finger follows that, not its place)
        (if (dragged || LocalLightweight.current) Modifier else Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null, placementSpec = spring(0.85f, Spring.StiffnessMediumLow, IntOffset(1, 1))))
            .zIndex(if (held) 1f else 0f)
            .padding(bottom = SONG_GAP)
            .graphicsLayer {
                if (dragged) state.list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == e.id }?.let { translationY = state.top - it.offset }
                if (held) { shadowElevation = 12.dp.toPx(); this.shape = shape; clip = false }
            }
            .semantics(mergeDescendants = true) { role = Role.Button }
            .musicSpot(ui, page, "q-${e.id}", onMenu = menu, pressScale = 0.985f, onFocus = { focused = it; if (it) state.lastRow = place() }, onClick = go)
            .fillMaxWidth().height(if (phone) 56.dp else 38.dp).clip(shape)
            .background(if (held) Color(0xFF262D3C) else if (focused) Color(0x1FFFFFFF) else Color.Transparent)
            .then(if (focused && !held) Modifier.border(1.5.dp, LumenColors.Rim, shape) else if (held) Modifier.border(1.dp, Color(0x29FFFFFF), shape) else Modifier)
            .padding(start = if (phone) 6.dp else 2.dp, end = if (phone) 0.dp else 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!phone) Box(Modifier.width(20.dp), contentAlignment = Alignment.Center) { if (lit) MIcon(MGlyph.GRIP, if (held) LumenColors.Accent else LumenColors.Muted.copy(alpha = 0.75f), 15.dp) }
        Box(Modifier.padding(end = if (phone) 12.dp else 10.dp).graphicsLayer { alpha = if (past && !lit) 0.5f else 1f }, contentAlignment = Alignment.Center) {
            Cover(t.pic, if (phone) 42.dp else 26.dp, RoundedCornerShape(if (phone) 7.dp else 4.5.dp), dim = now || focused && !held)
            if (focused && !held) MToggle(sounds, Color.White, 15.dp) else if (now) Equaliser(sounds, if (phone) 20.dp else 12.dp)
        }
        Column(Modifier.weight(1f)) {
            Txt(t.title, mStyle(phone, 24f, 15f, if (past) FontWeight.Medium else FontWeight.SemiBold, if (now) LumenColors.Accent else if (past) LumenColors.Muted else LumenColors.Text, 30f, 20f))
            val by = MusicText.by(t)
            if (by.isNotEmpty()) Txt(by, mStyle(phone, 19f, 13f, FontWeight.Medium, if (focused) LumenColors.Text2 else LumenColors.Muted, 24f, 17f))
        }
        if (ui.hearted(t.refs)) Canvas(Modifier.padding(start = 8.dp).size(if (phone) 17.dp else 13.dp)) { drawHeart(true, LumenColors.Favorite) }
        if (!phone) Txt(MusicText.clock(t.durationMs), mStyle(false, 21f, 13f, FontWeight.Medium, if (focused) LumenColors.Text2 else LumenColors.Muted).copy(textAlign = TextAlign.End, fontFeatureSettings = "tnum"), Modifier.width(45.dp))
        else {
            val openMenu by rememberUpdatedState(menu)
            Box(Modifier.semantics { contentDescription = "More" }.pointerInput(Unit) { detectTapGestures { openMenu() } }.size(38.dp, 44.dp), contentAlignment = Alignment.Center) { MIcon(MGlyph.MORE, LumenColors.Text2.copy(alpha = 0.6f), 20.dp) }
            Box(
                Modifier.size(42.dp, 56.dp).semantics { contentDescription = "Move" }.pointerInput(e.id) {
                    detectDragGestures(
                        onDragStart = { _ -> state.list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == e.id }?.let { state.take(e.id, it.offset.toFloat()) } },
                        onDragEnd = state::drop, onDragCancel = state::cancel,
                    ) { c, d -> c.consume(); state.drag(d.y) }
                },
                contentAlignment = Alignment.Center,
            ) { MIcon(MGlyph.GRIP, if (held) LumenColors.Accent else LumenColors.Muted.copy(alpha = 0.6f), 22.dp) }
        }
    }
    if (dragged) LaunchedEffect(Unit) { state.run() }
}
