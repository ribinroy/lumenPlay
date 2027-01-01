package com.ribin.lumenplay.ui.phone

import com.ribin.lumenplay.ui.components.Format
import com.ribin.lumenplay.ui.components.LocalServerMarks
import com.ribin.lumenplay.core.favorites.FavoritesPlan
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.layout.layout
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ribin.lumenplay.core.library.BrowseSort
import com.ribin.lumenplay.core.library.CardStyle
import com.ribin.lumenplay.core.library.LibraryFilters
import androidx.compose.foundation.layout.FlowRow
import com.ribin.lumenplay.core.library.label
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.ui.browse.BrowseUiState
import com.ribin.lumenplay.ui.browse.BrowseViewModel
import com.ribin.lumenplay.ui.browse.BrowseKind
import com.ribin.lumenplay.ui.browse.countLabel
import com.ribin.lumenplay.ui.browse.emptyText
import com.ribin.lumenplay.ui.browse.letterSections
import com.ribin.lumenplay.ui.browse.thisYear
import com.ribin.lumenplay.ui.components.ServerMark
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.components.MenuPlace
import com.ribin.lumenplay.data.TitleIndex
import com.ribin.lumenplay.ui.settings.Spinner
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType

/**
 * Movies / Shows on phones: the TV's BrowseViewModel (every library of the kind on every
 * server merged, server-side sort + paging, genres) as a touch grid — the web phone mode's
 * layout (title + count, a row of filter chips, ≥ 3 poster columns) in the TV look (TV cards,
 * TV filter pills, option sheets for Sort and Genre).
 */
@Composable
fun PhoneBrowse(vm: BrowseViewModel, onOpen: (MediaItem) -> Unit, onPlay: (MediaItem, Long) -> Unit) {
    val ui by vm.state.collectAsState()
    val dims = rememberDims()
    var sheet by remember { mutableStateOf<String?>(null) }
    val menu = rememberPhoneCardMenu()
    val grid = rememberLazyGridState()
    // filter / sort / genre changed: back to the top (not when coming back from Details — the
    // grid keeps its place then)
    var seenGeneration by rememberSaveable { mutableIntStateOf(ui.generation) }
    LaunchedEffect(ui.generation) { if (ui.generation != seenGeneration) { seenGeneration = ui.generation; grid.scrollToItem(0) } }
    // pull the grid down to reload it
    val pull = rememberPullRefresh(ui.loading, vm::refresh)
    ScrollToTopOnReselect(ui.kind.tab) { grid.animateScrollToItem(0) }
    // page in as the end comes near (the TV pages on focus; here on scroll)
    LaunchedEffect(grid) {
        snapshotFlow { grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }.collect { last -> vm.onFocus((last - 2).coerceAtLeast(0)) }
    }
    val amb = rememberBackdrop()
    val page = rememberBackdrop()
    Box(Modifier.fillMaxSize().background(LumenColors.Bg)) {
        CompositionLocalProvider(LocalPageBackdrop provides amb, LocalScreenBackdrop provides page) {
            Box(Modifier.fillMaxSize().backdropSource(page)) {
                PhoneAmbient(LumenColors.DefaultAmbient, Modifier.backdropSource(amb))
                BoxWithConstraints(Modifier.fillMaxSize().nestedScroll(pull.connection)) {
                    // two wide posters per row on a phone held upright; elsewhere as many as fit at
                    // about that width (a landscape phone / tablet isn't two giant cards)
                    val gap = dims.cardGap
                    val avail = maxWidth - dims.gutter * 2
                    val cols = gridColumns(avail.value, gap.value)
                    val cellW: Dp = (avail - gap * (cols - 1)) / cols
                    val scrolling = grid.isScrollInProgress
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(cols),
                        state = grid,
                        contentPadding = PaddingValues(start = dims.gutter, end = dims.gutter, bottom = 16.dp + LocalTabBarSpace.current),
                        horizontalArrangement = Arrangement.spacedBy(gap),
                        verticalArrangement = Arrangement.spacedBy(gap + 2.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        item(span = { GridItemSpan(maxLineSpan) }, key = "head") { Head(ui) }
                        item(span = { GridItemSpan(maxLineSpan) }, key = "chips") { Chips(ui, vm, dims.gutter) { sheet = it } }
                        itemsIndexed(ui.titles, key = { _, t -> t.key }) { _, t ->
                            PhoneCard(
                                t, CardStyle.PORTRAIT, cellW, cellW * 1.5f, onClick = { onOpen(t.primary) },
                                // on-screen cards marquee long titles; paused while the grid is scrolling
                                marquee = !scrolling,
                                subLabel = subLabel(t.primary, ui.sort),
                                onLongPress = { menu.open(t) },
                            )
                        }
                        if (ui.loading && ui.titles.isEmpty()) items(cols * 3) {
                            Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).background(LumenColors.Card, RoundedCornerShape(14.dp)))
                        }
                        if (ui.loading && ui.titles.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }, key = "more") {
                            Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { Spinner(size = 20.dp) }
                        }
                        if (!ui.loading && ui.titles.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }, key = "empty") {
                            Txt(
                                when {
                                    ui.kind.isList -> FavoritesPlan.EMPTY
                                    ui.offline -> "Can't reach your servers right now"
                                    ui.libraries.isEmpty() -> "No ${ui.kind.noun} libraries on your servers"
                                    else -> emptyText(ui)
                                },
                                PT.Body, Modifier.padding(vertical = 24.dp), maxLines = 2,
                            )
                        }
                    }
                    PullIndicator(pull, Modifier.windowInsetsPadding(WindowInsets.statusBars).padding(top = TOP_BAR_H))
                }
            }
            TopBar(ui.users, grid::scrolled)
            PhoneSheet(sheet == "sort", "Sort by", { sheet = null }) {
                BrowseSort.entries.forEach { s -> SheetOption(s.label, selected = s == ui.sort) { vm.setSort(s); sheet = null } }
            }
            PhoneSheet(sheet == "genre", "Genre", { sheet = null }) {
                SheetOption("All genres", selected = ui.genre == null) { vm.setGenre(null); sheet = null }
                ui.genres.forEach { g -> SheetOption(g, selected = g.equals(ui.genre, ignoreCase = true)) { vm.setGenre(g); sheet = null } }
            }
            // (kept while the sheet slides away; taken over when it closes, however it does)
            var draft by remember { mutableStateOf(ui.filters) }
            LaunchedEffect(sheet == "filter") { if (sheet == "filter") draft = ui.filters }
            val take = { sheet = null; vm.setFilters(draft) }
            PhoneSheet(sheet == "filter", "Filter ${ui.kind.title}", take) {
                LibraryFilters.sections(draft, remember { thisYear() }).forEach { s ->
                    Txt(s.title, PT.Small, Modifier.padding(top = 12.dp, bottom = 6.dp))
                    ChipOptions(s) { draft = LibraryFilters.pick(draft, it) }
                }
                LibraryFilters.note(draft, ui.kind == BrowseKind.SHOWS, ui.shownServers)?.let { Txt(it, PT.Small, Modifier.padding(top = 12.dp), maxLines = 3) }
                Row(Modifier.padding(top = 18.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!draft.isEmpty) FilterPill("Clear") { draft = LibraryFilters.NONE }
                    FilterPill("Done", selected = true, onClick = take)
                }
            }
            PhoneSheet(sheet == "letter", "Jump to", { sheet = null }) {
                letterSections(ui.letter).forEach { s -> ChipOptions(s) { sheet = null; vm.setLetter(it.ifEmpty { null }) } }
            }
            PhoneCardMenu(menu, MenuPlace.GRID, onPlay = onPlay, onOpen = { TitleIndex.put(it); onOpen(it.primary) })
        }
    }
}

/** "Movies" + "18 films · Plex + Jellyfin" (the TV browse header). */
@Composable
private fun Head(ui: BrowseUiState) {
    Column(Modifier.windowInsetsPadding(WindowInsets.statusBars).padding(top = TOP_BAR_H + 4.dp)) {
        Txt(ui.kind.title, PT.H1)
        val count = countLabel(ui)
        val named = LocalServerMarks.current // one server connected: just the count
        val hint = when {
            ui.offline -> "Can't reach your servers — retrying…"
            // Favorites: the servers the favorites are on
            ui.kind.isList -> listOfNotNull(count, ui.titles.flatMap { t -> t.versions.map { it.server.kind } }.distinct().sorted().joinToString(" + ") { it.label() }.ifEmpty { null }?.takeIf { named }).joinToString("  ·  ")
            else -> listOfNotNull(count, ui.libraries.map { it.server.kind.label() }.distinct().joinToString(" + ").ifEmpty { null }?.takeIf { named }).joinToString("  ·  ")
        }
        Txt(hint, PT.HeroMeta, Modifier.padding(top = 4.dp))
    }
}

/** One group of a chip sheet, wrapping. */
@Composable
internal fun ChipOptions(s: LibraryFilters.Companion.Section, onPick: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        s.options.forEach { o -> FilterPill(o.label, selected = o.on) { onPick(o.id) } }
    }
}

/** The TV filter bar as a swipeable row: All · each library (with its mark) | Sort ▾ · Genre ▾ · Filter ▾ (· From ▾ · Clear). */
@Composable
private fun Chips(ui: BrowseUiState, vm: BrowseViewModel, gutter: Dp, onSheet: (String) -> Unit) {
    // a plain scrolling Row: a lazy row would keep "Sort" anchored at the start when the
    // library chips arrive in front of it
    Row(
        Modifier.padding(top = 14.dp, bottom = 6.dp)
            // the grid's side padding would clip the scrolling row short of the screen edges:
            // widen it by the gutter on both sides, then pad inside the scroll (as the rails do)
            .layout { m, c ->
                val g = gutter.roundToPx()
                val w = c.maxWidth + 2 * g
                val p = m.measure(c.copy(minWidth = w, maxWidth = w))
                layout(c.maxWidth, p.height) { p.place(-g, 0) }
            }
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = gutter),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (ui.libraries.size > 1) {
            FilterPill("All", selected = ui.filter == null) { vm.setFilter(null) }
            ui.libraries.forEach { lib ->
                val k = BrowseViewModel.libraryKey(lib)
                FilterPill(lib.title, selected = ui.filter == k, mark = lib.server.kind) { vm.setFilter(k) }
            }
            Box(Modifier.width(1.dp).height(20.dp).background(Color(0x26FFFFFF)))
        }
        FilterPill("Sort", value = ui.sort.label) { onSheet("sort") }
        if (ui.genres.isNotEmpty() || ui.genre != null) FilterPill("Genre", value = ui.genre ?: "All", selected = ui.genre != null) { onSheet("genre") }
        if (!ui.kind.isList && ui.libraries.isNotEmpty()) {
            FilterPill("Filter", value = LibraryFilters.chipValue(ui.filters), selected = !ui.filters.isEmpty) { onSheet("filter") }
            if (ui.sort == BrowseSort.TITLE) FilterPill("From", value = ui.letter ?: "A–Z", selected = ui.letter != null) { onSheet("letter") }
            if (ui.narrowed) FilterPill("Clear") { vm.clearFilters() }
        }
    }
}

/**
 * The TV FilterChip for touch: a glass pill, accent-tinted when [selected]; [mark] prefixes a
 * server mark (library chips); [value] renders "Label  Value ▾" (pickers).
 */
@Composable
fun FilterPill(label: String, selected: Boolean = false, mark: ServerKind? = null, value: String? = null, onClick: () -> Unit) {
    val shape = RoundedCornerShape(99.dp)
    Row(
        Modifier.press(0.95f, onClick = onClick).height(TvScale.dp(30f))
            .backdropBlur(shape)
            .background(if (selected) Color(0x268FB9FF) else LumenColors.Fill, shape)
            .border(1.dp, if (selected) Color(0x8C8FB9FF) else LumenColors.Border, shape)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        if (mark != null && LocalServerMarks.current) ServerMark(mark, size = 12.dp)
        val fg = if (selected) Color.White else Color(0xC7EEF1F6)
        val base = LumenType.style(TvScale.sp(10.5f), FontWeight.SemiBold, fg, letterSpacing = TvScale.sp(0.1f))
        if (value == null) Txt(label, base)
        else {
            Txt(label, base.copy(color = fg.copy(alpha = fg.alpha * 0.62f)))
            Txt(value, base.copy(fontWeight = FontWeight.Bold))
            GlyphIcon(Glyph.CHEVRON_DOWN, fg, size = 12.dp, stroke = 2.dp)
        }
    }
}

/** Card second line, explaining the current sort (the TV's). */
private fun subLabel(item: MediaItem, sort: BrowseSort): String? = when (sort) {
    BrowseSort.RATING -> Format.score(item) ?: baseSub(item)
    BrowseSort.LAST_PLAYED -> item.lastPlayedAtMs?.let { "Played " + ago(System.currentTimeMillis() - it) } ?: baseSub(item)
    else -> baseSub(item)
}

private fun baseSub(item: MediaItem): String? = when {
    item.type == MediaType.SERIES && (item.unwatchedCount ?: 0) > 0 -> "${item.unwatchedCount} unwatched"
    item.year != null -> item.year.toString()
    item.type == MediaType.SERIES -> "Series"
    else -> "Movie"
}

private fun ago(ms: Long): String {
    val d = (ms / 86_400_000L).coerceAtLeast(0)
    return when {
        d == 0L -> "today"
        d == 1L -> "yesterday"
        d < 30 -> "$d days ago"
        d < 365 -> "${d / 30} months ago"
        else -> "${d / 365} years ago"
    }
}


/** Grid columns for [availDp] of width: as many as fit cells ≥ 160 dp, at least 2. Pure: JVM-tested. */
fun gridColumns(availDp: Float, gapDp: Float, minCellDp: Float = Dims.PHONE_POSTER_W): Int =
    maxOf(2, ((availDp + gapDp) / (minCellDp + gapDp)).toInt())
