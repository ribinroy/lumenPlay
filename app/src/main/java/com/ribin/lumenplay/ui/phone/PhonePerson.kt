package com.ribin.lumenplay.ui.phone

import com.ribin.lumenplay.ui.components.LocalServerMarks
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.lazy.grid.LazyGridScope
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.ribin.lumenplay.core.library.CardStyle
import com.ribin.lumenplay.core.library.MergedTitle
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.data.TitleIndex
import com.ribin.lumenplay.ui.components.CardColors
import com.ribin.lumenplay.ui.components.LocalArtwork
import com.ribin.lumenplay.ui.components.MenuPlace
import com.ribin.lumenplay.ui.components.ServerMark
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.person.PersonUiState
import com.ribin.lumenplay.ui.person.PersonViewModel
import com.ribin.lumenplay.ui.person.roleLabel
import com.ribin.lumenplay.ui.settings.Spinner
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType
import java.util.Locale

/**
 * A cast / crew member on phones — the TV PersonScreen for touch: the person's block (face,
 * role · marks, name, born / died, biography — tap for all of it, IMDb · TMDb), then their
 * Movies and Shows on every server as the Browse grid's poster cards. A tap opens a title's
 * Details. Data: the TV's PersonViewModel.
 */
@Composable
fun PhonePerson(vm: PersonViewModel, onOpen: (MediaItem) -> Unit, onPlay: (MediaItem, Long) -> Unit) {
    val ui by vm.state.collectAsState()
    val dims = rememberDims()
    val menu = rememberPhoneCardMenu()
    val grid = rememberLazyGridState()
    var tint by remember { mutableStateOf(LumenColors.DefaultAmbient) }
    val ambient by animateColorAsState(tint, tween(600), label = "personAmbient")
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
                    fun LazyGridScope.section(key: String, title: String, titles: List<MergedTitle>) {
                        if (titles.isEmpty()) return
                        item(span = { GridItemSpan(maxLineSpan) }, key = "h:$key") {
                            Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.Bottom) {
                                Txt(title, PT.RowHead)
                                Txt("${titles.size}", PT.RowSub, Modifier.padding(start = 8.dp))
                            }
                        }
                        items(titles, key = { "$key:${it.key}" }) { t ->
                            PhoneCard(
                                t, CardStyle.PORTRAIT, cellW, cellW * 1.5f,
                                onClick = { TitleIndex.put(t); onOpen(t.primary) },
                                marquee = !scrolling,
                                onLongPress = { menu.open(t) },
                            )
                        }
                    }
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(cols),
                        state = grid,
                        contentPadding = PaddingValues(start = dims.gutter, end = dims.gutter, bottom = 24.dp),
                        horizontalArrangement = Arrangement.spacedBy(gap),
                        verticalArrangement = Arrangement.spacedBy(gap + 2.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        item(span = { GridItemSpan(maxLineSpan) }, key = "head") { Head(ui) }
                        section("movies", "Movies", ui.movies)
                        section("shows", "Shows", ui.shows)
                        if (ui.loading && ui.movies.isEmpty() && ui.shows.isEmpty()) items(cols * 2) {
                            Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).background(LumenColors.Card, RoundedCornerShape(14.dp)))
                        }
                        if (!ui.loading && ui.movies.isEmpty() && ui.shows.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }, key = "empty") {
                            Txt(if (ui.error) "Couldn't load their titles" else "No titles with ${ui.name.ifEmpty { "them" }} on your servers", PT.Body, Modifier.padding(vertical = 24.dp), maxLines = 2)
                        }
                        item(span = { GridItemSpan(maxLineSpan) }, key = "bottom") { Box(Modifier.windowInsetsPadding(WindowInsets.navigationBars)) }
                    }
                }
                if (ui.ref == null && ui.loading) Spinner(Modifier.align(Alignment.Center), size = 28.dp)
            }
            // search · settings, top right (over the page, under its sheets)
            PhoneHeaderTabs()
            PhoneCardMenu(menu, MenuPlace.GRID, onPlay = onPlay, onOpen = { TitleIndex.put(it); onOpen(it.primary) })
        }
    }
    // the first title's colour tints the glow, as Home's focused card does
    val first = ui.movies.firstOrNull() ?: ui.shows.firstOrNull()
    first?.key?.let(CardColors::get)?.let { if (it != tint) tint = it }
}

/** The TV person block: face, ROLE · marks, the name, born / died, the biography, links. */
@Composable
private fun Head(ui: PersonUiState) {
    val ctx = LocalContext.current
    val resolver = LocalArtwork.current
    val px = with(LocalDensity.current) { 112.dp.roundToPx() }
    val page = ui.page
    val ref = ui.ref
    val request = remember(page?.photoUrl, page?.photo, ref) {
        val art = page?.photo ?: ref?.photo
        val server = page?.photoServer ?: ref?.server
        resolver.public(ctx, page?.photoUrl ?: ref?.photoUrl, px) ?: if (art != null && server != null) resolver.coil(ctx, server, art, px, px) else null
    }
    var bioOpen by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(14.dp)
    Column(Modifier.windowInsetsPadding(WindowInsets.statusBars).padding(top = TOP_BAR_H, bottom = 6.dp).widthIn(max = 560.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Box(
                Modifier.size(112.dp).clip(shape).background(Brush.linearGradient(listOf(Color(0xFF2A3348), Color(0xFF161B26)))),
                contentAlignment = Alignment.Center,
            ) {
                Txt(ui.name.take(1).uppercase(Locale.getDefault()), LumenType.style(38.sp, FontWeight.ExtraBold, Color(0x99FFFFFF)))
                if (request != null) AsyncImage(request, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
                Box(Modifier.matchParentSize().border(1.dp, LumenColors.Border, shape))
            }
            Column(Modifier.padding(start = 16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Txt(roleLabel(ref), PT.Source)
                    if (LocalServerMarks.current) (page?.servers ?: listOfNotNull(ref?.server)).map { it.kind }.distinct().forEach { ServerMark(it, size = 12.dp) }
                }
                Txt(ui.name, PT.H2, Modifier.padding(top = 6.dp), maxLines = 3)
            }
        }
        ui.lifeLine()?.let { Txt(it, PT.HeroMeta, Modifier.padding(top = 12.dp), maxLines = 3) }
        page?.overview?.let { bio ->
            Txt(
                if (bioOpen) bio else bio.replace('\n', ' '), PT.Overview,
                Modifier.padding(top = 10.dp).press(1f) { bioOpen = !bioOpen },
                maxLines = if (bioOpen) 60 else 4,
            )
        }
        page?.links?.takeIf { it.isNotEmpty() }?.let { links ->
            val uri = LocalUriHandler.current
            Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                links.forEach { l -> Txt(l.label + " ↗", PT.Small.copy(color = LumenColors.Accent), Modifier.press(0.95f) { runCatching { uri.openUri(l.url) } }) }
            }
        }
    }
}
