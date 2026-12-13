package com.ribin.lumenplay.ui.phone

import com.ribin.lumenplay.ui.components.LocalServerMarks
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ribin.lumenplay.core.library.CardStyle
import com.ribin.lumenplay.core.library.MergedTitle
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.data.TitleIndex
import com.ribin.lumenplay.ui.collection.CollectionUiState
import com.ribin.lumenplay.ui.collection.CollectionViewModel
import com.ribin.lumenplay.ui.collection.collectionSubtitle
import com.ribin.lumenplay.ui.components.CardColors
import com.ribin.lumenplay.ui.components.ServerMark
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.components.MenuPlace
import com.ribin.lumenplay.ui.components.dominantColor
import com.ribin.lumenplay.ui.settings.Spinner
import com.ribin.lumenplay.ui.theme.LumenColors

/**
 * A collection (Plex collection / Jellyfin box set) on phones — the TV CollectionScreen for
 * touch: the ambient glow tinted from the collection's art, the TV details block for the
 * collection (source line, title, "4 titles · Plex + Jellyfin", overview), then its titles
 * (release order, merged across servers) as TV poster cards in the Browse grid. A tap opens a
 * title's Details. Data: the TV's CollectionViewModel.
 */
@Composable
fun PhoneCollection(vm: CollectionViewModel, onOpen: (MediaItem) -> Unit, onPlay: (MediaItem, Long) -> Unit) {
    val ui by vm.state.collectAsState()
    val dims = rememberDims()
    val menu = rememberPhoneCardMenu()
    val grid = rememberLazyGridState()
    var tint by remember { mutableStateOf(ui.collection?.key?.let(CardColors::get) ?: LumenColors.DefaultAmbient) }
    val ambient by animateColorAsState(tint, tween(600), label = "collectionAmbient")
    val amb = rememberBackdrop()
    val page = rememberBackdrop()
    Box(Modifier.fillMaxSize().background(LumenColors.Bg)) {
        CompositionLocalProvider(LocalPageBackdrop provides amb, LocalScreenBackdrop provides page) {
            Box(Modifier.fillMaxSize().backdropSource(page)) {
                PhoneAmbient(ambient, Modifier.backdropSource(amb))
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val gap = dims.cardGap
                    val avail = maxWidth - dims.gutter * 2
                    val cols = gridColumns(avail.value, gap.value)
                    val cellW: Dp = (avail - gap * (cols - 1)) / cols
                    val scrolling = grid.isScrollInProgress
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(cols),
                        state = grid,
                        contentPadding = PaddingValues(start = dims.gutter, end = dims.gutter, bottom = 24.dp),
                        horizontalArrangement = Arrangement.spacedBy(gap),
                        verticalArrangement = Arrangement.spacedBy(gap + 2.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        item(span = { GridItemSpan(maxLineSpan) }, key = "head") { Head(ui) { tint = it } }
                        items(ui.titles, key = { it.key }) { t ->
                            PhoneCard(
                                t, CardStyle.PORTRAIT, cellW, cellW * 1.5f,
                                onClick = { TitleIndex.put(t); onOpen(t.primary) },
                                marquee = !scrolling,
                                onLongPress = { menu.open(t) },
                            )
                        }
                        if (ui.loading && ui.titles.isEmpty()) items(cols * 2) {
                            Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).background(LumenColors.Card, RoundedCornerShape(14.dp)))
                        }
                        if (!ui.loading && ui.titles.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }, key = "empty") {
                            Txt(if (ui.error) "Couldn't load this collection" else "This collection is empty", PT.Body, Modifier.padding(vertical = 24.dp), maxLines = 2)
                        }
                        item(span = { GridItemSpan(maxLineSpan) }, key = "bottom") { Box(Modifier.windowInsetsPadding(WindowInsets.navigationBars)) }
                    }
                }
                if (ui.collection == null && ui.loading) Spinner(Modifier.align(Alignment.Center), size = 28.dp)
            }
            // search · settings, top right (over the page, under its sheets)
            PhoneHeaderTabs()
            PhoneCardMenu(menu, MenuPlace.GRID, onPlay = onPlay, onOpen = { TitleIndex.put(it); onOpen(it.primary) })
        }
    }
}

/** The TV collection block: COLLECTION · marks, the title, "N titles · servers", the overview. */
@Composable
private fun Head(ui: CollectionUiState, onTint: (Color) -> Unit) {
    val c: MergedTitle = ui.collection ?: return
    val i = c.primary
    Column(Modifier.windowInsetsPadding(WindowInsets.statusBars).padding(top = TOP_BAR_H, bottom = 14.dp).widthIn(max = 560.dp)) {
        // the collection's art, loaded tiny and off-screen, only to tint the ambient glow (as Home)
        Box(Modifier.size(1.dp)) {
            PhoneArt(i, i.backdrop ?: i.poster, 48.dp, 27.dp, Modifier.size(1.dp)) { bmp ->
                val col = dominantColor(bmp); CardColors.put(c.key, col); onTint(col)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Txt("COLLECTION", PT.Source)
            if (LocalServerMarks.current) c.versions.map { it.server.kind }.distinct().forEach { ServerMark(it, size = 12.dp) }
        }
        Txt(i.title, PT.H1, Modifier.padding(top = 6.dp), maxLines = 3)
        collectionSubtitle(ui, LocalServerMarks.current)?.let { Txt(it, PT.HeroMeta, Modifier.padding(top = 4.dp)) }
        i.overview?.takeIf { it.isNotBlank() }?.let {
            Txt(it.replace('\n', ' '), PT.Overview, Modifier.padding(top = 10.dp), maxLines = 4)
        }
    }
}
