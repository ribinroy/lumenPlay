package com.ribin.lumenplay.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ribin.lumenplay.core.library.HomeRow
import com.ribin.lumenplay.core.library.MergedTitle
import com.ribin.lumenplay.ui.theme.Grid
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType
import com.ribin.lumenplay.ui.theme.Motion

/**
 * Turns off Compose's automatic "bring focused child into view" scrolling: carousels
 * scroll themselves (left-anchored, springRow), so the two never fight.
 */
@OptIn(ExperimentalFoundationApi::class)
val NoAutoScroll: BringIntoViewSpec = object : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = 0f
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun NoAutoBringIntoView(content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalBringIntoViewSpec provides NoAutoScroll, content = content)

/**
 * Left-anchored carousel (LumenTV `Rail`): the focused card rests at the 48 dp anchor;
 * cards to its left slide off under the row-area edge fade; at the end of the list the
 * scroll clamps and the highlight drifts right. Scrolling uses springRow and retargets on
 * every key repeat. The chime is played BEFORE the scroll starts. Each row keeps its own
 * [focusedIndex] (owned by the caller), and [rowFocus] sits on that card so Up/Down and
 * Back can restore it.
 */
@Composable
fun Rail(
    row: HomeRow,
    state: LazyListState,
    focusedIndex: Int,
    active: Boolean,
    rowFocus: FocusRequester,
    restoreKey: String?,
    enterAnim: Boolean,
    modifier: Modifier = Modifier,
    /**
     * Dim the cards of an inactive row (alpha 0.72) per card. Home passes false and dims
     * whole rows itself inside its already-offscreen rows layer (same pixels, no per-card
     * offscreen layers).
     */
    dimInactive: Boolean = true,
    /** false = cards show their skeleton and fetch no art yet (see PosterCard.loadArt). */
    loadArt: Boolean = true,
    onFocusIndex: (Int, MergedTitle) -> Unit,
    onColor: (String, Color) -> Unit,
    onClick: (MergedTitle) -> Unit,
    onLongPress: (MergedTitle) -> Unit,
) {
    // every per-card callback goes through updated-state holders, so the card lambdas only
    // capture (index, title) and stay equal across recompositions → untouched cards skip
    val onFocusIndexNow by rememberUpdatedState(onFocusIndex)
    val onColorNow by rememberUpdatedState(onColor)
    val onClickNow by rememberUpdatedState(onClick)
    val onLongPressNow by rememberUpdatedState(onLongPress)
    val enterAnimOnce = remember { enterAnim }
    FollowFocus(state, focusedIndex)
    // Items read the focused index / active flag through State, so their content lambdas
    // capture nothing that changes per move: a move re-runs only the two items whose
    // "current" flag flips (it re-ran every composed item before).
    val focusedNow = rememberUpdatedState(focusedIndex)
    val activeNow = rememberUpdatedState(active)
    NoAutoBringIntoView {
        LazyRow(
            state = state,
            modifier = modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            // focused card's unscaled left edge = 48 dp; vertical room for the 1.1× zoom
            contentPadding = PaddingValues(start = Grid.EdgeX, end = Grid.EdgeX, top = RAIL_PAD_TOP, bottom = 20.dp),
        ) {
            itemsIndexed(row.items, key = { _, t -> t.key }, contentType = { _, _ -> row.style }) { i, t ->
                val last = row.items.lastIndex
                val isCurrent by remember(i, last) { derivedStateOf { i == focusedNow.value.coerceAtMost(last) } }
                val dimmedNow by remember { derivedStateOf { dimInactive && !activeNow.value } }
                PosterCard(
                    item = t.primary,
                    style = row.style,
                    height = cardHeight(row.style, cardScale()),
                    alsoOn = t.alsoOnKinds,
                    watchedOn = t.watchedOn,
                    modifier = if (isCurrent) Modifier.focusRequester(rowFocus) else Modifier,
                    dimmed = dimmedNow,
                    initiallyFocused = restoreKey != null && restoreKey == t.key,
                    enterDelayMs = if (enterAnimOnce) (i.coerceAtMost(6) * 30) else -1,
                    loadArt = loadArt,
                    onFocused = { onFocusIndexNow(i, t) },
                    onColor = { c -> onColorNow(t.key, c) },
                    onClick = { onClickNow(t) },
                    onLongPress = { onLongPressNow(t) },
                )
            }
        }
    }
}

/** RowHeading's height (one 12.5 sp line). */
val ROW_HEADING_H = 17.dp
/** Clear space between a row's heading and the TOP of its focused card's 1.1× zoom. */
val HEADING_GAP = 13.dp
/** Rail's content padding above the cards (zoom headroom inside the LazyRow). */
private val RAIL_PAD_TOP = 16.dp

/**
 * Where a heading + carousel row's cards start (from the row top, heading at the top): the
 * heading, [HEADING_GAP], then the 5 % the focused card grows upwards — at every card size.
 */
fun railCardTop(cardH: Dp): Dp = ROW_HEADING_H + HEADING_GAP + cardH * 0.05f
/** The Rail's top padding in such a row. */
fun railTopPadding(cardH: Dp): Dp = railCardTop(cardH) - RAIL_PAD_TOP
/** Height of such a row: up to its cards' top, the cards, 18 dp under them. */
fun railRowPitch(cardH: Dp): Dp = railCardTop(cardH) + cardH + 18.dp

/**
 * Row heading (mock `.row h3`): bright when the row is focused, 50 % otherwise; the
 * subtitle (`em`) 80 % / 45 %. Colour tweens over 180 ms.
 */
@Composable
fun RowHeading(title: String, subtitle: String?, active: Boolean, modifier: Modifier = Modifier) {
    val head by animateColorAsState(if (active) Color.White else LumenColors.Text2.copy(alpha = 0x80 / 255f), tween(Motion.T_DIM), label = "rowHead")
    val sub by animateColorAsState(if (active) LumenColors.Muted.copy(alpha = 0xCC / 255f) else LumenColors.Muted.copy(alpha = 0x73 / 255f), tween(Motion.T_DIM), label = "rowSub")
    Row(modifier.padding(start = Grid.EdgeX), verticalAlignment = Alignment.Bottom) {
        Txt(title, LumenType.RowHeading.copy(color = head))
        if (!subtitle.isNullOrBlank()) Txt(subtitle, LumenType.RowSub.copy(color = sub), Modifier.padding(start = 8.dp, bottom = 0.5.dp))
    }
}

/**
 * A rail's own scroll: the focused item comes to rest at the anchor (springRow), the chime
 * before it. The first time it is placed there without either.
 */
@Composable
internal fun FollowFocus(state: LazyListState, focusedIndex: Int) {
    val sound = LocalNavSound.current
    val armed = remember { booleanArrayOf(false) }
    LaunchedEffect(focusedIndex) {
        if (armed[0]) {
            sound.play()
            val info = state.layoutInfo.visibleItemsInfo.firstOrNull { it.index == focusedIndex }
            if (info != null) runCatching { state.animateScrollBy(info.offset.toFloat(), Motion.springRow()) }
            else runCatching { state.animateScrollToItem(focusedIndex) }
        } else {
            armed[0] = true
            if (state.firstVisibleItemIndex != focusedIndex || state.firstVisibleItemScrollOffset != 0) {
                runCatching { state.scrollToItem(focusedIndex) }
            }
        }
    }
}
