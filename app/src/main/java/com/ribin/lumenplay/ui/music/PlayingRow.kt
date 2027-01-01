package com.ribin.lumenplay.ui.music

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import androidx.compose.ui.unit.dp
import com.ribin.lumenplay.core.music.CoverContrast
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
import com.ribin.lumenplay.ui.theme.Motion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** The Music page's row with what plays, as the mini player, Back and Now playing see it. The rules: core's [NowRow]. */
@Stable
internal class RowState(private val page: PageFocus, private val list: LazyListState, private val scope: CoroutineScope) {
    /** The page shows "For you". */
    var forYou by mutableStateOf(false)
    /** It has the focus. */
    var held by mutableStateOf(false)
    /** What had the focus last in the line above it, and its requester. */
    var from by mutableStateOf("")
    val chip = FocusRequester()
    val play = FocusRequester()
    val info = FocusRequester()
    /** "Jump back in"'s first cover. */
    val under = FocusRequester()
    var art: LayoutCoordinates? = null
    /** The song's words, asked for once it is on screen. */
    var words by mutableStateOf<Lyrics?>(null)

    /** Enough of its place is in view; before it is laid out: whether its place is. */
    val near by derivedStateOf {
        val l = list.layoutInfo
        val me = l.visibleItemsInfo.firstOrNull { it.key == KEY }
        if (me == null) list.firstVisibleItemIndex == 0 else NowRow.onScreen(me.offset, me.size, l.viewportStartOffset, l.viewportEndOffset - l.viewportStartOffset)
    }

    /** The focus goes to [key]: its first stop, or play. */
    fun take(key: String = "now-open") { page.last = key; scope.launch { page.requester.requestWhenAttached(20) } }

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
    row.words = runSuspendCatching { ui.music.lyricsOf(now.track) }.getOrNull()
}

/**
 * TVs: what plays, at the top of the Music page: the cover with the names and how far it is (OK opens Now playing),
 * previous / play / next under it, and beside it the line of the lyrics being sung. While it is on screen it
 * stands in for the mini player. Web port: tv/web/src/music/nowRow.ts.
 */
@Composable
internal fun PlayingRow(ui: MusicUi, page: PageFocus, row: RowState, now: NowSong, hasUnder: Boolean, modifier: Modifier = Modifier) {
    val p = ui.player
    val t = now.track
    val state by p.state.collectAsState()
    val q by p.queue.collectAsState()
    val failed = state == PlayState.FAILED
    val by = if (failed) "This song can't be played" else listOf(MusicText.by(t), t.album.trim()).filter { it.isNotEmpty() }.joinToString(" · ")
    val tint by animateColorAsState(coverColor(t.pic, CoverContrast.BAR), tween(550), label = "rowTint")
    val next = q.nextAt(false)?.takeIf { it != q.at }?.let { q.entries[it].track.title }.orEmpty()
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(9.dp)
    Column(modifier.padding(start = ui.edge, end = ui.edge, bottom = 18.dp).onFocusChanged { row.held = it.hasFocus }) {
        Row(Modifier.padding(bottom = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            Txt("Now playing", mStyle(false, 29f, 19f, FontWeight.ExtraBold, LumenColors.Text, 38f, spacing = -0.3f), Modifier.padding(end = 20.dp))
            Txt(NowRow.words(q.at, NowRow.count(q.entries.size, endless = q.feed != null), next), mStyle(false, 21f, 13f, FontWeight.SemiBold, LumenColors.Muted, spacing = 0.4f).copy(textAlign = TextAlign.End), Modifier.weight(1f))
        }
        Box(
            Modifier.fillMaxWidth().height(104.dp).background(Color(0x990D111A), shape)
                .background(Brush.horizontalGradient(0f to tint.copy(alpha = 0.34f), 0.5f to tint.copy(alpha = 0.16f), 1f to tint.copy(alpha = 0.08f)), shape)
                .border(1.dp, Color(0x12FFFFFF), shape),
        ) {
            Box(
                Modifier.fillMaxSize().semantics(mergeDescendants = true) { role = Role.Button; contentDescription = "Now playing: " + listOf(t.title, by).filter { it.isNotEmpty() }.joinToString(", ") }
                    .focusProperties { up = row.chip; down = row.play; left = FocusRequester.Cancel; right = FocusRequester.Cancel }.focusRequester(row.info)
                    .musicSpot(ui, page, "now-open", onPlay = p::toggle, onFocus = { focused = it }) { ui.openPlaying() }
                    .then(if (focused) Modifier.border(2.dp, LumenColors.Rim, shape) else Modifier),
            ) {
                SongCover(
                    t.pic, 104.dp, now.way, RoundedCornerShape(topStart = 9.dp, bottomStart = 9.dp),
                    Modifier.onGloballyPositioned { row.art = it }.graphicsLayer { alpha = if (ui.bar.lent) 0f else 1f }, there = ui.bar.lent,
                )
                Column(Modifier.padding(start = 122.dp, top = 8.dp).width(291.dp).height(56.dp), Arrangement.Center) {
                    RollText(t.title, now.way, mStyle(false, 32f, 16f, FontWeight.ExtraBold, LumenColors.Text, 42f, spacing = -0.5f))
                    if (by.isNotEmpty()) RollText(by, now.way, mStyle(false, 22f, 13f, FontWeight.Medium, if (failed) LumenColors.Danger else LumenColors.Muted, 30f), delayMs = 50)
                    RunLine(ui)
                }
                row.words?.takeIf { it.timed }.let { SungLine(ui, it, Modifier.align(Alignment.CenterEnd).padding(end = 43.dp).width(372.dp).fillMaxHeight()) }
            }
            val to = Modifier.focusProperties { up = row.info; if (hasUnder) down = row.under }
            Row(Modifier.align(Alignment.BottomStart).padding(start = 117.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                RoundKey(ui, page, "now-prev", "Previous", 27.dp, to.focusProperties { left = FocusRequester.Cancel }, onClick = { p.prev() }) { MIcon(MGlyph.PREV, it, 17.dp) }
                RoundKey(ui, page, "now-play", if (state.on) "Pause" else "Play", 30.dp, Modifier.padding(horizontal = 7.dp).then(to).focusRequester(row.play), main = true, onClick = { p.toggle() }) { c ->
                    Busy(state == PlayState.LOADING) { MToggle(state.on, c, 17.dp) }
                }
                RoundKey(ui, page, "now-next", "Next", 27.dp, to.focusProperties { right = FocusRequester.Cancel }, onClick = { p.next() }) { MIcon(MGlyph.NEXT, it, 17.dp) }
            }
        }
    }
}

/** How far the song is: the line is only drawn anew, the time is said once a second. */
@Composable
private fun RunLine(ui: MusicUi) {
    val at = rememberProgress(ui)
    val time by remember(at) { derivedStateOf { ui.player.durationMs.let { d -> "${MusicText.clock(at.ms.coerceAtMost(maxOf(d, 0L)))} / ${MusicText.clock(d)}" } } }
    Row(Modifier.padding(top = 5.dp).height(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f).height(2.dp).graphicsLayer { }.drawBehind {
            val r = CornerRadius(size.height / 2)
            drawRoundRect(Color(0x38FFFFFF), cornerRadius = r)
            val x = size.width * at.share
            if (x > 0f) drawRoundRect(Color.White, size = Size(maxOf(x, size.height), size.height), cornerRadius = r)
        })
        Txt(time, mStyle(false, 18f, 12f, FontWeight.SemiBold, LumenColors.Muted, 24f).copy(fontFeatureSettings = "tnum"), Modifier.padding(start = 10.dp))
    }
}

/** One line of the lyrics: the old one leaves upwards, the new one comes from below. Nothing happens in between. */
@Composable
private fun SungLine(ui: MusicUi, l: Lyrics?, modifier: Modifier) {
    val p = ui.player
    val light = LocalLightweight.current
    val state by p.state.collectAsState()
    val seeks by p.seeks.collectAsState()
    var on by remember(l) { mutableIntStateOf(l?.lineAt(p.positionMs) ?: -1) }
    LaunchedEffect(l, state, seeks) {
        if (l != null) while (true) {
            on = l.lineAt(p.positionMs)
            val next = if (state == PlayState.PLAYING) l.untilNext(p.positionMs) else null
            delay((next ?: awaitCancellation()) + 15)
        }
    }
    val text = remember(l, on) { NowRow.line(l, p.positionMs) }
    var shown by remember { mutableStateOf(text) }
    var ghost by remember { mutableStateOf("") }
    val t = remember { Animatable(1f) }
    val first = remember { booleanArrayOf(true) }
    LaunchedEffect(l, on) {
        if (first[0] || shown.isEmpty() && text.isEmpty()) { first[0] = false; return@LaunchedEffect }
        t.snapTo(0f)
        ghost = shown
        shown = text
        t.animateTo(1f, tween(if (light) 200 else 360, easing = Motion.EaseOut))
        ghost = ""
    }
    val style = mStyle(false, 38f, 20f, FontWeight.Bold, Color(0xEBFFFFFF), 52f, spacing = -0.4f)
    Box(modifier.clearAndSetSemantics { }, Alignment.CenterStart) {
        if (ghost.isNotEmpty()) Txt(ghost, style, Modifier.graphicsLayer { alpha = 1f - t.value; if (!light) translationY = -22.dp.toPx() * t.value }, maxLines = 2)
        if (shown.isNotEmpty()) Txt(shown, style, Modifier.graphicsLayer { alpha = t.value; if (!light) translationY = 22.dp.toPx() * (1f - t.value) }, maxLines = 2)
    }
}
