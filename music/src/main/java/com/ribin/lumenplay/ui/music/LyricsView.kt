package com.ribin.lumenplay.ui.music

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ribin.lumenplay.core.music.Lyrics
import com.ribin.lumenplay.core.music.NowSong
import com.ribin.lumenplay.core.music.PlayState
import com.ribin.lumenplay.core.net.runSuspendCatching
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.theme.LocalLightweight
import com.ribin.lumenplay.ui.theme.Motion
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlin.math.abs

/** The playing song's words, and the list they stand in. */
@Stable
internal class Words {
    var lyrics by mutableStateOf<Lyrics?>(null)
    /** They have been asked for: who chose the lyrics sees no queue meanwhile. */
    var waiting by mutableStateOf(false)
    var list by mutableStateOf(LazyListState())
    /** The line someone went to by the arrows; it is read there, so the song isn't followed for now. */
    var reading by mutableIntStateOf(-1)
    var rested by mutableLongStateOf(0L)
    fun rest() { rested = System.nanoTime() / 1_000_000 + REST_MS }
    fun resting(): Long = rested - System.nanoTime() / 1_000_000
    fun read(i: Int) { reading = i; rest() }
    /** The line being sung: what takes the focus. */
    fun entry(ms: Long): Int = (lyrics?.lineAt(ms) ?: 0).coerceAtLeast(0)
    /** Plain lyrics have no lines to go through: the text scrolls; false = it is at its end. */
    suspend fun scroll(d: Int): Boolean {
        val room = list.layoutInfo.let { it.viewportEndOffset - it.viewportStartOffset }
        return abs(list.animateScrollBy(d * room * 0.4f, tween(260, easing = Motion.EaseOut))) >= 1f
    }
    companion object { const val REST_MS = 4000L }
}

/** Asked for while Now playing is open, after the song itself. */
@Composable
internal fun rememberWords(ui: MusicUi, now: NowSong?): Words {
    val w = remember { Words() }
    LaunchedEffect(now?.entry?.id) {
        w.lyrics = null; w.reading = -1; w.rested = 0; w.list = LazyListState()
        val t = now?.track ?: run { w.waiting = false; return@LaunchedEffect }
        w.waiting = true
        w.lyrics = runSuspendCatching { ui.music.lyricsOf(t) }.getOrNull()
        w.waiting = false
    }
    return w
}

private object Still : BringIntoViewSpec { override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float) = 0f }

/** The words; timed ones follow the song, its line in the middle, and a line leads to its place in it. */
@Composable
internal fun LyricsView(ui: MusicUi, page: PageFocus, words: Words) {
    val l = words.lyrics ?: return
    val p = ui.player
    val phone = ui.phone
    val light = LocalLightweight.current
    val list = words.list
    val state by p.state.collectAsState()
    val seeks by p.seeks.collectAsState()
    var on by remember(l) { mutableIntStateOf(l.lineAt(p.positionMs)) }

    suspend fun centre(i: Int, glide: Boolean) {
        val info = list.layoutInfo
        val room = info.viewportEndOffset - info.viewportStartOffset + info.beforeContentPadding
        val it = info.visibleItemsInfo.firstOrNull { v -> v.index == i }
        if (it == null) { list.scrollToItem(i, 0); list.layoutInfo.visibleItemsInfo.firstOrNull { v -> v.index == i }?.let { v -> list.animateScrollBy(v.offset + info.beforeContentPadding + v.size / 2 - room * 0.42f, tween(1)) }; return }
        val by = it.offset + info.beforeContentPadding + it.size / 2f - room * 0.42f
        if (abs(by) >= 1f) list.animateScrollBy(by, tween(if (glide && !light) 600 else 1, easing = Motion.EaseOut))
    }
    if (l.timed) {
        LaunchedEffect(l) { centre(maxOf(0, on), false) }
        LaunchedEffect(l, state, seeks, words.rested) {
            while (true) {
                val i = l.lineAt(p.positionMs)
                val resting = words.resting()
                val moved = i != on
                on = i
                if (resting <= 0 && (moved || words.rested != 0L)) { words.reading = -1; centre(maxOf(0, i), true); if (words.rested != 0L) { words.rested = 0L; return@LaunchedEffect } }
                val next = if (state == PlayState.PLAYING) l.untilNext(p.positionMs) else null
                val wait = if (resting > 0) minOf(resting, next ?: Long.MAX_VALUE) else next
                if (wait == null) awaitCancellation()
                delay(wait + 15)
            }
        }
        LaunchedEffect(words.reading) { if (words.reading >= 0) centre(words.reading, true) }
        LaunchedEffect(list) { list.interactionSource.interactions.collect { if (it is DragInteraction.Start || it is DragInteraction.Stop) words.rest() } }
    }
    var focused by remember { mutableStateOf(false) }
    BoxWithConstraints(
        Modifier.fillMaxSize()
            .then(if (!l.timed && !phone) Modifier.musicSpot(ui, page, "words", onPlay = p::toggle, onFocus = { focused = it }) { p.toggle() }.then(if (focused) Modifier.border(1.5.dp, Color(0x80FFFFFF), RoundedCornerShape(9.dp)) else Modifier) else Modifier)
            .then(
                if (light) Modifier else Modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithCache {
                    val a = (if (phone) 50.dp else 45.dp).toPx() / size.height
                    val b = 1f - (if (phone) 90.dp else 65.dp).toPx() / size.height
                    val fade = Brush.verticalGradient(0f to Color.Transparent, a to Color.Black, b to Color.Black, 1f to Color.Transparent)
                    onDrawWithContent { drawContent(); drawRect(fade, blendMode = BlendMode.DstIn) }
                },
            ),
    ) {
        val pad = if (l.timed) PaddingValues(top = maxHeight * 0.36f, bottom = maxHeight * 0.55f) else PaddingValues(top = 30.dp, bottom = if (phone) 90.dp else 65.dp)
        CompositionLocalProvider(LocalBringIntoViewSpec provides Still) {
            LazyColumn(Modifier.fillMaxSize(), list, contentPadding = pad) {
                items(l.lines.size) { i -> Line(ui, page, l, i, on) { if (it) words.rest() } }
            }
        }
    }
}

@Composable
private fun Line(ui: MusicUi, page: PageFocus, l: Lyrics, i: Int, on: Int, onFocus: (Boolean) -> Unit) {
    val phone = ui.phone
    val x = l.lines[i]
    val side = if (phone) 6.dp else 11.dp
    if (!l.timed) {
        Txt(x.text.ifEmpty { " " }, mStyle(phone, 29f, 18f, FontWeight.SemiBold, Color(0xDBFFFFFF), 42f, 27f), Modifier.padding(horizontal = side + 8.dp, vertical = 1.5.dp).fillMaxWidth(), maxLines = 6)
        return
    }
    val light = LocalLightweight.current
    var focused by remember { mutableStateOf(false) }
    val sung = i == on
    val c by animateColorAsState(if (sung || focused) Color.White else if (i < on) Color(0x99FFFFFF) else Color(0x7AFFFFFF), tween(if (light) 0 else 300), label = "line")
    val s by animateFloatAsState(if (sung) 1f else 0.96f, tween(if (light) 0 else 450, easing = Motion.EaseOut), label = "lineS")
    val shape = RoundedCornerShape(if (phone) 12.dp else 8.dp)
    val gap = x.text.isEmpty()
    Txt(
        x.text.ifEmpty { "♪" }, if (gap) mStyle(phone, 28f, 19f, FontWeight.Bold, c, 46f, 30f) else mStyle(phone, 35f, 23f, FontWeight.Bold, c, 46f, 30f, if (phone) -0.2f else -0.4f),
        Modifier.padding(start = side, end = side, bottom = 4.dp).fillMaxWidth()
            .musicSpot(ui, page, "w-$i", onPlay = ui.player::toggle, onFocus = { focused = it; onFocus(it) }) { ui.player.seek(x.at) }
            .then(if (focused) Modifier.background(Color(0x1AFFFFFF), shape).border(1.5.dp, Color(0xF2FFFFFF), shape) else Modifier)
            .padding(horizontal = if (phone) 10.dp else 8.dp, vertical = if (phone) 7.dp else 4.dp)
            .graphicsLayer { scaleX = s; scaleY = s; transformOrigin = TransformOrigin(0f, 0.5f) },
        maxLines = 4,
    )
}
