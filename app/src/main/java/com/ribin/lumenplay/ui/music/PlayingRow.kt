package com.ribin.lumenplay.ui.music

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ribin.lumenplay.core.music.Lyrics
import com.ribin.lumenplay.core.music.MusicText
import com.ribin.lumenplay.core.music.NowRow
import com.ribin.lumenplay.core.music.NowSong
import com.ribin.lumenplay.core.music.PlayState
import com.ribin.lumenplay.core.net.runSuspendCatching
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.components.requestWhenAttached
import com.ribin.lumenplay.ui.theme.LocalLightweight
import com.ribin.lumenplay.ui.theme.LumenColors
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** The Music page's row with what plays, as the mini player, Back and Now playing see it. The rules: core's [NowRow]. */
@Stable
internal class RowState(private val page: PageFocus, private val list: LazyListState, private val scope: CoroutineScope, large: MutableState<NowRow.Large>) {
    /** The page shows "For you". */
    var forYou by mutableStateOf(false)
    /** It has the focus. */
    var held by mutableStateOf(false)
    /** What had the focus last in the line above it, and its requester. */
    var from by mutableStateOf("")
    val chip = FocusRequester()
    val card = FocusRequester()
    /** "Jump back in"'s first cover. */
    val under = FocusRequester()
    var art: LayoutCoordinates? = null
    /** The song's words, asked for once it is on screen. */
    var words by mutableStateOf<Lyrics?>(null)
    /** What has the large place: the words, or the song's title. */
    var large by large

    /** Enough of its place is in view; before it is laid out: whether its place is. */
    val near by derivedStateOf {
        val l = list.layoutInfo
        val me = l.visibleItemsInfo.firstOrNull { it.key == KEY }
        if (me == null) list.firstVisibleItemIndex == 0 else NowRow.onScreen(me.offset, me.size, l.viewportStartOffset, l.viewportEndOffset - l.viewportStartOffset)
    }

    /** It gets the focus. */
    fun take() { page.last = "now-open"; scope.launch { page.requester.requestWhenAttached(20) } }

    /** Where its cover lies, in the root. */
    fun cover(): Rect? = art?.takeIf { near && it.isAttached && it.size.width > 0 }?.let { c -> Rect(c.positionInRoot(), c.localToRoot(Offset(c.size.width.toFloat(), c.size.height.toFloat()))) }

    companion object { const val KEY = "now" }
}

/** The row came or went ([row]): what is looked at stays where it is, also if that happened while another page was open. */
@Composable
internal fun StaysStill(list: LazyListState, row: Boolean, below: Boolean) {
    var had by rememberSaveable { mutableStateOf(row) }
    val fresh = remember { booleanArrayOf(true) }
    SideEffect {
        val seen = !fresh[0]
        fresh[0] = false
        if (had == row) return@SideEffect
        had = row
        val at = list.firstVisibleItemIndex
        if (!NowRow.still(below, scrolled = at > 0 || list.firstVisibleItemScrollOffset > 0, seen)) return@SideEffect
        val by = if (row) 1 else -1
        if (seen) list.layoutInfo.visibleItemsInfo.firstOrNull { it.key != "top" && it.key != RowState.KEY }?.let { list.requestScrollToItem(it.index + by, -it.offset) }
        else if (at > (if (row) 0 else 1)) list.requestScrollToItem(at + by, list.firstVisibleItemScrollOffset)
    }
}

/** The words of [now]'s song, once it is seen that it plays. Now playing shares them ([com.ribin.lumenplay.music.Music.lyricsOf]). */
@Composable
internal fun AskWords(ui: MusicUi, row: RowState, now: NowSong) = LaunchedEffect(now.entry.id) {
    row.words = null
    snapshotFlow { row.near }.first { NowRow.asks(it, asked = false) }
    val late = launch { delay(WAIT_MS); row.large = NowRow.large(null, row.large, waited = true) }
    val got = runSuspendCatching { ui.music.lyricsOf(now.track) }.getOrNull()?.takeIf { it.timed }
    late.cancel()
    row.words = got
    row.large = NowRow.large(got != null, row.large, waited = false)
}

private const val WAIT_MS = 700L
internal val ART = 235.dp
internal val HIGH = 144.dp
internal val CARD_RADIUS = 13.dp
private val FAINT = Color(0xB8FFFFFF)

/**
 * TVs: what plays, at the top of the Music page: one card, and one button: OK opens Now playing. In the cover's own
 * colour, the cover melting into it; large on it the line of the lyrics being sung, the coming one small under it
 * (songs without: their title), below the names and how far it is. While it is on screen it stands in for the
 * mini player. Web port: tv/web/src/music/nowRow.ts.
 */
@Composable
internal fun PlayingRow(ui: MusicUi, page: PageFocus, row: RowState, now: NowSong, hasUnder: Boolean, modifier: Modifier = Modifier) {
    val p = ui.player
    val t = now.track
    val state by p.state.collectAsState()
    val q by p.queue.collectAsState()
    val failed = state == PlayState.FAILED
    val paused = state == PlayState.PAUSED
    val by = if (failed) "This song can't be played" else listOf(MusicText.by(t), t.album.trim()).filter { it.isNotEmpty() }.joinToString(" · ")
    val tone = animateColorAsState(cardColor(t.pic), tween(550), label = "rowTone")
    val next = q.nextAt(false)?.takeIf { it != q.at }?.let { q.entries[it].track.title }.orEmpty()
    // (the names stand large while there are no words to follow, else small at the foot: they only fade from one to the other)
    val worded = animateFloatAsState(if (row.large == NowRow.Large.WORDS) 1f else 0f, tween(300, easing = LinearEasing), label = "rowWords")
    val wide by remember { derivedStateOf { worded.value < 0.5f } }
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(CARD_RADIUS)
    val byColor = if (failed) Color(0xFFFFB3AD) else FAINT
    Column(modifier.padding(start = ui.edge, end = ui.edge, bottom = 18.dp).onFocusChanged { row.held = it.hasFocus }) {
        Row(Modifier.padding(bottom = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            Txt("Now playing", mStyle(false, 29f, 19f, FontWeight.ExtraBold, LumenColors.Text, 38f, spacing = -0.3f), Modifier.padding(end = 20.dp))
            Txt(NowRow.words(q.at, NowRow.count(q.entries.size, endless = q.feed != null), next), mStyle(false, 21f, 13f, FontWeight.SemiBold, LumenColors.Muted, spacing = 0.4f).copy(textAlign = TextAlign.End), Modifier.weight(1f))
        }
        Box(
            Modifier.fillMaxWidth().height(HIGH)
                .semantics(mergeDescendants = true) { role = Role.Button; contentDescription = "Now playing: " + listOf(t.title, by, if (paused) "paused" else "").filter { it.isNotEmpty() }.joinToString(", ") }
                .focusProperties { up = row.chip; if (hasUnder) down = row.under; left = FocusRequester.Cancel; right = FocusRequester.Cancel }.focusRequester(row.card)
                .musicSpot(ui, page, "now-open", onPlay = p::toggle, onFocus = { focused = it }) { ui.openPlaying() }
                .clip(shape).drawBehind { drawRect(tone.value) },
        ) {
            Box(Modifier.size(ART, HIGH).clipToBounds()) {
                SongCover(
                    t.pic, ART, now.way, RectangleShape,
                    Modifier.wrapContentHeight(unbounded = true).onGloballyPositioned { row.art = it }.graphicsLayer { alpha = if (ui.bar.lent) 0f else 1f }, there = ui.bar.lent,
                )
            }
            // the colour over the cover, not a mask in it: drawn once, and again only when the colour changes
            Box(Modifier.size(ART, HIGH).graphicsLayer { }.drawBehind { drawRect(melt(tone.value)) })
            Column(Modifier.padding(start = TEXT, top = 15.dp).width(574.dp).height(64.dp).graphicsLayer { alpha = 1f - worded.value }, Arrangement.Center) {
                RollText(t.title, now.way, mStyle(false, 54f, 27f, FontWeight.ExtraBold, Color.White, 72f, spacing = -1f))
                if (by.isNotEmpty()) RollText(by, now.way, mStyle(false, 27f, 14f, FontWeight.Medium, byColor, 42f), delayMs = 50)
            }
            Column(Modifier.padding(start = TEXT, top = 93.dp).width(200.dp).height(38.dp).graphicsLayer { alpha = worded.value }, Arrangement.Center) {
                RollText(t.title, now.way, mStyle(false, 28f, 14f, FontWeight.ExtraBold, Color.White, 40f, spacing = -0.3f))
                if (by.isNotEmpty()) RollText(by, now.way, mStyle(false, 21f, 11f, FontWeight.Medium, byColor, 32f), delayMs = 50)
            }
            RunLine(ui, paused, Modifier.padding(start = if (wide) TEXT else 490.dp, end = 30.dp, top = 106.dp).graphicsLayer { alpha = abs(2 * worded.value - 1) })
            SungLines(ui, row.words, Modifier.padding(start = TEXT, top = 11.dp).width(574.dp))
            if (focused) Box(Modifier.matchParentSize().border(2.dp, LumenColors.Rim, shape))
        }
    }
}

private val TEXT = 260.dp

/** From the cover at the left into [c]. */
internal fun melt(c: Color) = Brush.horizontalGradient(
    0.426f to c.copy(alpha = 0f), 0.532f to c.copy(alpha = 0.1f), 0.638f to c.copy(alpha = 0.29f), 0.745f to c.copy(alpha = 0.54f), 0.851f to c.copy(alpha = 0.78f), 0.936f to c.copy(alpha = 0.94f), 1f to c,
)

/** How far the song is: the line is only drawn anew, the time is said once a second. [paused]: a quiet sign beside it. */
@Composable
private fun RunLine(ui: MusicUi, paused: Boolean, modifier: Modifier) {
    val at = rememberProgress(ui)
    val time by remember(at) { derivedStateOf { MusicText.clock(at.ms.coerceAtMost(maxOf(ui.player.durationMs, 0L))) } }
    val all by remember(at) { derivedStateOf { at.ms; MusicText.clock(ui.player.durationMs) } }
    val style = mStyle(false, 19f, 12f, FontWeight.SemiBold, FAINT, 26f).copy(fontFeatureSettings = "tnum")
    Column(modifier) {
        Box(Modifier.fillMaxWidth().height(3.dp).graphicsLayer { }.drawBehind {
            val r = CornerRadius(size.height / 2)
            drawRoundRect(Color(0x3DFFFFFF), cornerRadius = r)
            val x = size.width * at.share
            if (x > 0f) drawRoundRect(Color.White, size = Size(maxOf(x, size.height), size.height), cornerRadius = r)
        })
        Row(Modifier.fillMaxWidth().padding(top = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            Txt(time, style)
            if (paused) MIcon(MGlyph.PAUSE, Color.White, 11.dp, Modifier.padding(start = 5.dp))
            Spacer(Modifier.weight(1f))
            Txt(all, style)
        }
    }
}

/**
 * A line of the lyrics on its way: 0 = it comes, 1 = small under the one being sung, 2 = that one, 3 = gone upwards.
 * It is laid out large and only scaled, so it breaks the same small and large.
 */
@Stable
private class Say(val text: String, at: Float, var above: Say?) {
    val at = Animatable(at)
    /** It takes two lines: no room for a coming one under it. */
    var tall by mutableStateOf(false)
}

/** The lines that stand and move together; another song's, or another place's, fade in over them. */
@Stable
private class Says(now: String, next: String) {
    val lines = mutableStateListOf<Say>()
    val alpha = Animatable(0f)
    init { lines += Say(now, 2f, null); if (next.isNotEmpty()) lines += Say(next, 1f, lines[0]) }
}

/** The line being sung, and small under it the coming one, which moves up and grows when its time comes. Nothing happens in between. */
@Composable
private fun SungLines(ui: MusicUi, l: Lyrics?, modifier: Modifier) {
    val p = ui.player
    val calm = LocalLightweight.current
    val state by p.state.collectAsState()
    val seeks by p.seeks.collectAsState()
    val scope = rememberCoroutineScope()
    val groups = remember { mutableStateListOf<Says>() }
    val at = remember { object { var l: Lyrics? = null; var on = NONE; var seeks = 0 } }
    fun fade(now: String, next: String) {
        groups.toList().forEach { g -> scope.launch { g.alpha.animateTo(0f, tween(220, easing = LinearEasing)); groups -= g } }
        if (now.isNotEmpty()) Says(now, next).let { g -> groups += g; scope.launch { g.alpha.animateTo(1f, tween(280, easing = LinearEasing)) } }
    }
    fun grow(next: String) {
        val g = groups.lastOrNull() ?: return
        fun Say.goes(to: Float) = scope.launch { this@goes.at.animateTo(to, tween(430, easing = GROW)); if (to == 3f) { g.lines -= this@goes; above = null } }
        val now = g.lines.getOrNull(g.lines.lastIndex - 1) ?: return
        val coming = g.lines.last()
        now.goes(3f)
        coming.goes(2f)
        if (next.isNotEmpty()) Say(next, 0f, coming).let { g.lines += it; it.goes(1f) }
    }
    LaunchedEffect(l, state, seeks) {
        while (true) {
            val i = l?.lineAt(p.positionMs) ?: NONE
            val how = if (l !== at.l) NowRow.Move.FADE else NowRow.moves(at.on, i, jumped = seeks != at.seeks)
            at.l = l; at.on = i; at.seeks = seeks
            val (now, next) = NowRow.lines(l, p.positionMs)
            if (how == NowRow.Move.GROW && !calm) grow(next) else if (how != NowRow.Move.STILL) fade(now, next)
            val wait = if (state == PlayState.PLAYING) l?.untilNext(p.positionMs) else null
            delay((wait ?: awaitCancellation()) + 15)
        }
    }
    val style = mStyle(false, 54f, 27f, FontWeight.ExtraBold, Color.White, 64f, spacing = -1f)
    Box(modifier.clearAndSetSemantics { }) {
        groups.forEach { g ->
            key(g) {
                g.lines.forEach { s ->
                    key(s) {
                        BasicText(s.text, Modifier.graphicsLayer {
                            val v = s.at.value
                            val rest = if (s.above?.tall == true) 0f else 0.6f
                            val big = (v - 1f).coerceIn(0f, 1f)
                            transformOrigin = TransformOrigin(0f, 0f)
                            compositingStrategy = CompositingStrategy.ModulateAlpha // (the text stays text: sharp at every size)
                            translationY = (if (v < 1f) 56f - 20f * v else if (v < 2f) 36f * (1f - big) else -29f * (v - 2f)).dp.toPx()
                            (SMALL + (1f - SMALL) * big).let { scaleX = it; scaleY = it }
                            alpha = g.alpha.value * (if (v < 1f) rest * v else if (v < 2f) rest + (1f - rest) * big else (1f - 1.8f * (v - 2f)).coerceAtLeast(0f))
                        }, style = style, maxLines = 2, overflow = TextOverflow.Ellipsis, onTextLayout = { s.tall = it.lineCount > 1 })
                    }
                }
            }
        }
    }
}

private const val NONE = -2
private const val SMALL = 0.5556f
private val GROW = CubicBezierEasing(0.3f, 0.1f, 0.2f, 1f)
