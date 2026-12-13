package com.ribin.lumenplay.ui.player

import android.view.KeyEvent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.playback.EpisodeShelf
import com.ribin.lumenplay.core.library.CardStyle
import com.ribin.lumenplay.ui.components.Format
import com.ribin.lumenplay.ui.components.PosterCard
import com.ribin.lumenplay.ui.components.SkeletonBlock
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import com.ribin.lumenplay.core.net.runSuspendCatching

/**
 * The player's episode shelf (YouTube-on-TV style): Down from the controls slides a row of the
 * show's episodes up under them — all of them across seasons (a season label where one starts),
 * opened on the playing one ("PLAYING", focused, at the row's left edge; the earlier ones to its
 * left). ←/→ move, OK plays (the current
 * episode is reported and saved first, as Up Next), Up / Back return to the controls. The
 * order and labels come from core [EpisodeShelf] (the web port replays the same spec cases).
 * Same geometry as the web shelf (tv/web/src/styles/shelf.css, px = 2 × dp).
 */
@Immutable
data class ShelfUi(
    /** The show's episodes in series order ([EpisodeShelf.order]). */
    val cards: List<MediaItem> = emptyList(),
    /** Season label per card ([EpisodeShelf.seasonLabels]). */
    val labels: List<String?> = emptyList(),
    /** The playing episode's card in [cards] (highlighted, focused on open). */
    val playing: Int = 0,
    val loading: Boolean = false,
    val failed: Boolean = false,
)

/** Loads the shelf for the playing episode: lazily (first open) or prefetched after playback starts. */
class EpisodeShelfLoader(private val scope: CoroutineScope) {
    private val _state = MutableStateFlow<ShelfUi?>(null)
    /** null = no shelf (not an episode). */
    val state: StateFlow<ShelfUi?> = _state.asStateFlow()
    private var item: MediaItem? = null
    private var fetch: (suspend () -> List<MediaItem>?)? = null
    private var job: Job? = null
    private var prefetchJob: Job? = null

    /** A new title: forget the old shelf; for an episode, prefetch after [prefetchMs]. */
    fun reset(m: MediaItem?, prefetchMs: Long = PREFETCH_MS, fetch: suspend () -> List<MediaItem>?) {
        job?.cancel(); prefetchJob?.cancel()
        if (m == null || m.type != MediaType.EPISODE) { item = null; this.fetch = null; _state.value = null; return }
        item = m
        this.fetch = fetch
        _state.value = ShelfUi(cards = listOf(m), labels = EpisodeShelf.seasonLabels(listOf(m)))
        prefetchJob = scope.launch { delay(prefetchMs); ensure() }
    }

    /** Load now unless loaded / loading (a failure tries again). */
    fun ensure() {
        val m = item ?: return
        val f = fetch ?: return
        val s = _state.value ?: return
        if (s.loading || (s.cards.size > 1 && !s.failed) || job?.isActive == true) return
        _state.value = s.copy(loading = true, failed = false)
        job = scope.launch {
            val eps = runSuspendCatching { f() }.getOrNull()
            if (item?.key != m.key) return@launch
            _state.value = if (eps == null) ShelfUi(listOf(m), EpisodeShelf.seasonLabels(listOf(m)), failed = true)
            else {
                val row = EpisodeShelf.order(eps, m)
                ShelfUi(row.cards, EpisodeShelf.seasonLabels(row.cards), playing = row.playing)
            }
        }
    }

    companion object {
        /** Prefetch this long after a title starts (the shelf opens instantly most of the time). */
        const val PREFETCH_MS = 2_500L
    }
}

/** The shelf's keys, shared by the player and the demo player. */
object ShelfKeys {
    const val CLOSE = -1

    /** D-pad in the open shelf at [index] of [count]: the new index, [CLOSE], or null (nothing). */
    fun move(code: Int, index: Int, count: Int): Int? = when (code) {
        KeyEvent.KEYCODE_DPAD_LEFT -> if (index > 0) index - 1 else null
        KeyEvent.KEYCODE_DPAD_RIGHT -> if (index < count - 1) index + 1 else null
        KeyEvent.KEYCODE_DPAD_UP -> CLOSE
        else -> null
    }

    /** OK on [index]: the episode to play, or null = just close (the playing one, nothing loaded). */
    fun choose(shelf: ShelfUi?, index: Int): MediaItem? =
        if (shelf == null || index == shelf.playing) null else shelf.cards.getOrNull(index)

    /** Where the shelf opens: the playing card. */
    fun start(shelf: ShelfUi?): Int = shelf?.playing ?: 0

    /**
     * The list changed under an open shelf (it loaded while open: the playing card moved from 0 to
     * its place): the focus [at] follows by the playing card's move, kept in the row.
     */
    fun follow(at: Int?, oldPlaying: Int, shelf: ShelfUi?): Int? {
        if (at == null || shelf == null) return at
        return (at + shelf.playing - oldPlaying).coerceIn(0, (shelf.cards.size - 1).coerceAtLeast(0))
    }
}

/** Shelf geometry (960 × 540 canvas dp; the web uses 2 × these in px). */
object ShelfDims {
    /** The control panel rises this much while the shelf is open. */
    const val LIFT = 96f
    const val TOP = 540f - 112f
    const val CARD_W = 128f
    const val CARD_H = 72f
    const val GAP = 12f
    const val LABEL_H = 18f
}

private val LabelStyle = LumenType.style(10.sp, FontWeight.Bold, LumenColors.Muted.copy(alpha = 0.7f), letterSpacing = 1.2.sp)
private val HintStyle = LumenType.style(7.5.sp, FontWeight.Bold, LumenColors.Muted.copy(alpha = 0.7f), letterSpacing = 1.sp)

/**
 * The TV shelf, drawn over the OSD's bottom: the glass continuing the risen panel, the season
 * labels and the cards. [progress] 0..1 = closed..open (read in graphicsLayer blocks only), with
 * [shown] the OSD fade. [index] = the focused card while open.
 */
@Composable
fun BoxScope.EpisodeShelfTv(shelf: ShelfUi, open: Boolean, index: Int, playingMs: () -> Long, shown: () -> Float, progress: () -> Float) {
    val layer = Modifier.graphicsLayer {
        val p = progress()
        alpha = shown() * p
        translationY = (1f - p) * ShelfDims.LIFT * density
    }
    Box(Modifier.offset(x = 24.dp, y = ShelfDims.TOP.dp).size(912.dp, 112.dp).then(layer)) {
        // the glass under the cards (the risen panel's own glass ends where this starts)
        Box(Modifier.offset(y = 40.dp).size(912.dp, 84.dp).background(Color(0xEB06080D)))
        when {
            shelf.cards.size <= 1 && shelf.loading -> Row(Modifier.offset(x = 24.dp, y = 6.dp + ShelfDims.LABEL_H.dp)) {
                repeat(4) { SkeletonBlock(Modifier.padding(end = ShelfDims.GAP.dp).size(ShelfDims.CARD_W.dp, ShelfDims.CARD_H.dp), radius = 10.dp) }
            }
            shelf.cards.size <= 1 && shelf.failed -> Txt("Couldn't load the episodes", LumenType.style(12.sp, FontWeight.SemiBold, LumenColors.Muted), Modifier.offset(x = 48.dp, y = 48.dp))
            else -> ShelfRow(shelf, open, index, playingMs)
        }
    }
}

@Composable
private fun ShelfRow(shelf: ShelfUi, open: Boolean, index: Int, playingMs: () -> Long) {
    val list = rememberLazyListState()
    // left-anchored: the focused card sits where the playing one starts (snap on open, glide after)
    LaunchedEffect(index, open) {
        if (!open) return@LaunchedEffect
        if (index == shelf.playing || list.layoutInfo.visibleItemsInfo.isEmpty()) list.scrollToItem(index) else list.animateScrollToItem(index)
    }
    // the playing card's bar shows where playback is now (taken when the shelf opens)
    val playing = remember(shelf.cards.getOrNull(shelf.playing), open) {
        shelf.cards.getOrNull(shelf.playing)?.let { it.copy(resumePositionMs = playingMs().takeIf { p -> p > 0L } ?: it.resumePositionMs) }
    }
    LazyRow(
        Modifier.offset(y = 6.dp).width(912.dp).height(106.dp),
        state = list,
        userScrollEnabled = false,
        contentPadding = PaddingValues(start = 24.dp, end = 912.dp - 24.dp - ShelfDims.CARD_W.dp),
        horizontalArrangement = Arrangement.spacedBy(ShelfDims.GAP.dp),
    ) {
        itemsIndexed(shelf.cards, key = { _, e -> e.key }) { i, e0 ->
            val e = if (i == shelf.playing && playing != null) playing else e0
            Column {
                Txt(shelf.labels.getOrNull(i)?.uppercase(Locale.ROOT) ?: "", LabelStyle, Modifier.height(ShelfDims.LABEL_H.dp))
                PosterCard(
                    item = e, style = CardStyle.LANDSCAPE, height = ShelfDims.CARD_H.dp, showBadge = false,
                    label = e.title.ifBlank { Format.episodeCode(e) ?: "" },
                    subLabel = listOfNotNull(Format.episodeCode(e), Format.runtime(e.durationMs)).joinToString(" · "),
                    previewFocused = open && i == index,
                    tag = if (i == shelf.playing) "PLAYING" else null,
                )
            }
        }
    }
    // the focused card's season, pinned left while its first card has scrolled off
    val pin = run {
        var s = index
        while (s > 0 && shelf.labels.getOrNull(s) == null) s--
        if (s < index) shelf.labels.getOrNull(s) else null
    }
    if (pin != null) Txt(pin.uppercase(Locale.ROOT), LabelStyle, Modifier.offset(x = 24.dp, y = 6.dp).height(ShelfDims.LABEL_H.dp))
}

/**
 * "⌄ EPISODES" small at the left edge under the controls, in line with Sleep (where the shelf's
 * season label opens): the OSD's bottom layer, rises and fades with it; hidden while open.
 */
@Composable
fun BoxScope.EpisodesHint(shown: () -> Float, rise: () -> Float, progress: () -> Float) {
    Row(
        Modifier.offset(x = 48.dp, y = 516.dp).height(18.dp).graphicsLayer {
            alpha = shown() * (1f - progress())
            translationY = rise() * density
        },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(Modifier.padding(end = 3.dp).size(9.dp)) {
            val u = size.width / 24f
            val p = Path().apply { moveTo(6f * u, 9.5f * u); lineTo(12f * u, 15.5f * u); lineTo(18f * u, 9.5f * u) }
            drawPath(p, LumenColors.Muted.copy(alpha = 0.7f), style = Stroke(2.4f * u, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        Txt("EPISODES", HintStyle)
    }
}
