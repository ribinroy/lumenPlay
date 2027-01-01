package com.ribin.lumenplay.ui.home

import android.view.KeyEvent
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import com.ribin.lumenplay.ui.components.rowTops
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ribin.lumenplay.core.library.CardStyle
import com.ribin.lumenplay.core.library.HomeRow
import com.ribin.lumenplay.core.library.HomeRowKind
import com.ribin.lumenplay.core.prefs.CardArt
import com.ribin.lumenplay.core.library.MergedTitle
import com.ribin.lumenplay.ui.components.CARD_HEIGHT
import com.ribin.lumenplay.ui.components.cardHeight
import com.ribin.lumenplay.ui.components.cardScale
import com.ribin.lumenplay.ui.components.railTopPadding
import com.ribin.lumenplay.ui.components.DetailsSkeleton
import com.ribin.lumenplay.ui.components.SkeletonRail
import com.ribin.lumenplay.ui.components.Rail
import com.ribin.lumenplay.ui.components.RowHeading
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.theme.Grid
import com.ribin.lumenplay.ui.theme.LumenType
import com.ribin.lumenplay.core.time.TimeZones

/**
 * Settings → Display "Card artwork" (library rows as posters or landscape thumbs) and
 * Settings → Home "Hide watched titles in library rows". Continue Watching / Up Next keep
 * their landscape cards and always show their items.
 */
@Composable
internal fun displayRows(rows: List<HomeRow>, art: CardArt, hideWatched: Boolean, pending: Set<String>): List<HomeRow> =
    remember(rows, art, hideWatched, pending) {
        rows.mapNotNull { r ->
            val library = r.kind != HomeRowKind.CONTINUE_WATCHING && r.kind != HomeRowKind.UP_NEXT
            if (!library) return@mapNotNull r
            if (r.key in pending) return@mapNotNull if (art == CardArt.LANDSCAPE) r.copy(style = CardStyle.LANDSCAPE) else r
            val items = if (hideWatched) r.items.filter { !it.primary.played } else r.items
            val style = if (art == CardArt.LANDSCAPE) CardStyle.LANDSCAPE else r.style
            if (items.isEmpty()) null else if (items === r.items && style == r.style) r else r.copy(style = style, items = items)
        }
    }

/** A child recomposition scope: state read inside [content] recomposes only this. */
@Composable
internal fun Deferred(content: @Composable () -> Unit) = content()

/** Details block before any card is focused: greeting + status (LumenTV `Feature` empty state). */
@Composable
internal fun EmptyDetails(loading: Boolean, offline: Boolean) {
    if (loading) { DetailsSkeleton(); return }
    Column {
        Txt(greeting(), LumenType.HeroTitle.copy(fontSize = 32.sp), Modifier.padding(top = 18.dp))
        val hint = when {
            offline -> "Can't reach your server — retrying…"
            else -> "Nothing to show yet"
        }
        Txt(hint, LumenType.Meta, Modifier.padding(top = 8.dp))
    }
}

private fun greeting(): String = when (TimeZones.hour(System.currentTimeMillis())) {
    in 5..11 -> "Good morning"
    in 12..16 -> "Good afternoon"
    else -> "Good evening"
}

/**
 * Skeleton of Home's first three rows: Continue Watching (landscape thumbs; [oneContinueRow] false:
 * Up Next under it, the same), then library rows (posters, or thumbs with Settings → Display →
 * Card artwork = landscape), at CARD_HEIGHT.
 */
@Composable
internal fun HomeSkeletonRows(art: CardArt, oneContinueRow: Boolean) {
    val styles = List(3) { r -> if (r == 0 || (r == 1 && !oneContinueRow) || art == CardArt.LANDSCAPE) CardStyle.LANDSCAPE else CardStyle.PORTRAIT }
    val scale = cardScale()
    val tops = remember(art, oneContinueRow, scale) { rowTops(styles, scale) }
    styles.forEachIndexed { r, style ->
        val landscape = style == CardStyle.LANDSCAPE
        val h = cardHeight(style, scale)
        SkeletonRail(
            headingW = if (r == 0) 128.dp else 96.dp,
            cardW = if (landscape) h * (16f / 9f) else h * (2f / 3f),
            cardH = h,
            count = if (landscape) 5 else 12,
            startX = Grid.EdgeX,
            // RowHeading sits at the row top; Rail's cards 24 dp below (8 + 16 padding)
            modifier = Modifier.offset(y = ROW_ANCHOR + tops[r].dp),
        )
    }
}

/**
 * A row still loading: focusable at the row's place (so moving onto it works like any row,
 * Up / Down included) until its cards arrive.
 */
@Composable
internal fun PendingRowFocus(
    row: HomeRow,
    r: Int,
    top: Dp,
    height: Dp,
    requester: FocusRequester,
    scrollY: Animatable<Float, *>,
    onKey: (KeyEvent, Int, HomeRow) -> Boolean,
    onFocused: (HomeRow) -> Unit,
) {
    Box(
        Modifier
            .offset(y = ROW_ANCHOR + top)
            .fillMaxWidth()
            .height(height)
            .graphicsLayer { translationY = -scrollY.value }
            .onPreviewKeyEvent { e -> onKey(e.nativeKeyEvent, r, row) }
            .focusRequester(requester)
            .onFocusChanged { if (it.isFocused) onFocused(row) }
            .focusable(),
    )
}

/** A loading row's skeleton: exactly HomeSkeletonRows' rail, at the row's own height. */
@Composable
internal fun PendingRowSkeleton(row: HomeRow, r: Int, top: Dp, scrollY: Animatable<Float, *>) {
    val landscape = row.style == CardStyle.LANDSCAPE
    val h = cardHeight(row.style, cardScale())
    SkeletonRail(
        headingW = if (r == 0) 128.dp else 96.dp,
        cardW = if (landscape) h * (16f / 9f) else h * (2f / 3f),
        cardH = h,
        count = if (landscape) 5 else 12,
        startX = Grid.EdgeX,
        modifier = Modifier.offset(y = ROW_ANCHOR + top).graphicsLayer { translationY = -scrollY.value },
    )
}

/** One Home row (heading + carousel) in its own recomposition scope. */
@Composable
internal fun HomeRowItem(
    row: HomeRow,
    r: Int,
    /** The row's top below the anchor line and its height (poster rows are taller). */
    top: Dp,
    height: Dp,
    /** Reads the row's focused index inside this row's own scope. */
    idxOf: (HomeRow) -> Int,
    active: Boolean,
    loadArt: Boolean,
    state: LazyListState,
    requester: FocusRequester,
    restoreKey: String?,
    enter: Boolean,
    scrollY: Animatable<Float, *>,
    onKey: (KeyEvent, Int, HomeRow) -> Boolean,
    onFocusIndex: (Int, HomeRow, Int, MergedTitle) -> Unit,
    onColor: (String, Color) -> Unit,
    onClick: (MergedTitle) -> Unit,
    onLongPress: (MergedTitle) -> Unit,
) {
    Box(
        Modifier
            .offset(y = ROW_ANCHOR + top)
            .fillMaxWidth()
            .height(height)
            .graphicsLayer { translationY = -scrollY.value }
            .onPreviewKeyEvent { e -> onKey(e.nativeKeyEvent, r, row) },
    ) {
        RowHeading(row.title, row.subtitle, active)
        Rail(
            row = row,
            state = state,
            focusedIndex = idxOf(row),
            active = active,
            rowFocus = requester,
            restoreKey = restoreKey,
            enterAnim = enter,
            dimInactive = false, // dimmed per row by the rows layer (see rowDim)
            loadArt = loadArt,
            // cards start a clear gap (plus the zoom's growth) under the heading
            modifier = Modifier.padding(top = railTopPadding(cardHeight(row.style, cardScale()))),
            onFocusIndex = { i, t -> onFocusIndex(r, row, i, t) },
            onColor = onColor,
            onClick = onClick,
            onLongPress = onLongPress,
        )
    }
}
