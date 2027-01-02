package com.ribin.lumenplay.ui.phone

import com.ribin.lumenplay.ui.music.rememberPageFocus
import com.ribin.lumenplay.ui.music.Tunes
import com.ribin.lumenplay.ui.music.PhoneTunes
import com.ribin.lumenplay.ui.music.LocalMusicUi
import com.ribin.lumenplay.ui.components.LocalServerMarks
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.ribin.lumenplay.core.library.CardStyle
import com.ribin.lumenplay.core.library.MergedTitle
import com.ribin.lumenplay.core.library.PersonRef
import com.ribin.lumenplay.core.library.PersonResult
import com.ribin.lumenplay.core.library.SearchGroups
import com.ribin.lumenplay.core.library.label
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.requests.RequestRules
import com.ribin.lumenplay.ui.components.LocalArtwork
import com.ribin.lumenplay.ui.components.NavTab
import com.ribin.lumenplay.ui.components.navIcon
import com.ribin.lumenplay.ui.components.SourceBadges
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.components.MenuPlace
import com.ribin.lumenplay.ui.search.SearchViewModel
import com.ribin.lumenplay.ui.settings.Spinner
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType
import java.util.Locale

/**
 * Search on phones: the TV's SearchViewModel (debounced, every server at once, merged) behind
 * the phone's own keyboard — a glass search field under the header (web phone mode), then the
 * TV's result rows (Movies, Shows as posters, Episodes as landscape cards, People as faces).
 * A person opens their page.
 */
@Composable
fun PhoneSearch(vm: SearchViewModel, onOpen: (MediaItem) -> Unit, onPlay: (MediaItem, Long) -> Unit, onOpenPerson: (PersonRef) -> Unit = {}) {
    val ui by vm.state.collectAsState()
    val dims = rememberDims()
    val focus = LocalFocusManager.current
    val musicUi = LocalMusicUi.current
    val music = musicUi?.music?.active?.collectAsState()?.value == true
    val open: (MediaItem) -> Unit = { focus.clearFocus(); vm.commitRecent(); onOpen(it) }
    // long-press on a result: the TV card menu as a sheet (the keyboard goes away first)
    val menu = rememberPhoneCardMenu()
    val openMenu: (MergedTitle) -> Unit = { focus.clearFocus(); menu.open(it) }
    val amb = rememberBackdrop()
    val page = rememberBackdrop()
    val list = rememberLazyListState()
    val fieldFocus = remember { FocusRequester() }
    Box(Modifier.fillMaxSize().background(LumenColors.Bg)) {
        CompositionLocalProvider(LocalPageBackdrop provides amb, LocalScreenBackdrop provides page) {
            Box(Modifier.fillMaxSize().backdropSource(page)) {
                PhoneAmbient(LumenColors.DefaultAmbient, Modifier.backdropSource(amb))
                ScrollToTopOnReselect(NavTab.SEARCH) { list.animateScrollToItem(0) }
                // dragging the results puts the keyboard away (as phone apps do)
                val keyboard = LocalSoftwareKeyboardController.current
                LaunchedEffect(list) {
                    list.interactionSource.interactions.collect { if (it is DragInteraction.Start) { keyboard?.hide(); focus.clearFocus() } }
                }
                val named = LocalServerMarks.current // one server connected: the rails' subtitles don't name it
                // a fresh Search opens with the keyboard up, ready to type
                LaunchedEffect(Unit) { if (ui.query.isEmpty()) runCatching { fieldFocus.requestFocus() } }
                LazyColumn(
                    state = list,
                    modifier = Modifier.fillMaxSize().imePadding(),
                    contentPadding = PaddingValues(bottom = 16.dp + LocalTabBarSpace.current),
                ) {
                    item(key = "field") {
                        // (the field's place: it stays over the list, below. The list's first item, always there:
                        // results coming in above others never push the list away from its top)
                        Spacer(Modifier.windowInsetsPadding(WindowInsets.statusBars).height(TOP_BAR_H + FIELD_H))
                        // recent searches right under the field (as on TV, above the keyboard): one tap re-runs one
                        if (ui.query.isEmpty() && ui.recent.isNotEmpty()) {
                            LazyRow(
                                Modifier.padding(top = 12.dp),
                                contentPadding = PaddingValues(horizontal = dims.gutter),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                items(ui.recent.take(8), key = { it }) { q ->
                                    Row(
                                        Modifier.press(0.96f) { vm.setQuery(q) }
                                            .background(LumenColors.Card, RoundedCornerShape(18.dp))
                                            .border(1.dp, LumenColors.Border, RoundedCornerShape(18.dp))
                                            .padding(start = 12.dp, end = 14.dp, top = 8.dp, bottom = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        GlyphIcon(Glyph.REPLAY, LumenColors.Muted, size = 14.dp)
                                        Txt(q, PT.Button.copy(color = LumenColors.Text2, fontWeight = FontWeight.SemiBold), Modifier.padding(start = 8.dp).widthIn(max = 200.dp))
                                    }
                                }
                            }
                        }
                    }
                    val groups: SearchGroups? = ui.results.takeIf { ui.query.trim().length >= 2 }
                    if (groups == null) item(key = "intro") {
                        Column(Modifier.padding(start = dims.gutter, end = dims.gutter, top = 30.dp)) {
                            Txt("Search your libraries", LumenType.style(TvScale.sp(15f), FontWeight.ExtraBold, Color.White))
                            Txt(if (music) "Movies · Shows · People · Artists · Albums · Songs — on every server" else "Movies · Shows · Episodes · People — on every server", PT.HeroMeta, Modifier.padding(top = 6.dp), maxLines = 2)
                        }
                    }
                    if (groups != null) {
                        val servers = (groups.movies + groups.shows + groups.episodes).flatMap { t -> t.versions.map { it.server.kind } }.distinct().sorted().joinToString(" + ") { it.label() }.ifEmpty { null }?.takeIf { named }
                        if (groups.movies.isNotEmpty()) item(key = "movies") { ResultRail("Movies", servers, groups.movies, CardStyle.PORTRAIT, dims, open, openMenu) }
                        if (groups.shows.isNotEmpty()) item(key = "shows") { ResultRail("Shows", servers, groups.shows, CardStyle.PORTRAIT, dims, open, openMenu) }
                        if (groups.episodes.isNotEmpty()) item(key = "episodes") { ResultRail("Episodes", servers, groups.episodes, CardStyle.LANDSCAPE, dims, open, openMenu) }
                        if (groups.people.isNotEmpty()) item(key = "people") { People(groups.people, dims) { focus.clearFocus(); vm.commitRecent(); onOpenPerson(it.primary) } }
                        // what the request server has beyond the libraries
                        if (ui.notOwned.isNotEmpty()) item(key = "requests") { ResultRail(RequestRules.NOT_IN_LIBRARY, "Can be requested", ui.notOwned, CardStyle.PORTRAIT, dims, open, openMenu) }
                        // music last, whenever it comes: what is above it stays where it is
                        if (musicUi != null) Tunes.of(ui.tunes).forEach { row ->
                            item(key = "music-${row.id}") { PhoneTunes(musicUi, row, rememberPageFocus(""), dims.gutter) { focus.clearFocus(); vm.commitRecent() } }
                        }
                        if (groups.isEmpty && ui.notOwned.isEmpty() && ui.tunes.isEmpty && !ui.searching && !ui.requestsSearching && !ui.musicSearching) item(key = "none") {
                            Txt("Nothing matches “${ui.query.trim()}”", PT.Body, Modifier.padding(start = dims.gutter, top = 28.dp), maxLines = 2)
                        }
                    }
                    if (ui.searching || ui.musicSearching && groups != null && groups.isEmpty && ui.notOwned.isEmpty()) item(key = "searching") {
                        Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) { Spinner(size = 20.dp) }
                    }
                }
            }
            // the field stays under the header while the results pass under both: one band for the two
            TopBar(ui.users, list::scrolled, below = FIELD_H)
            SearchField(
                ui.query, if (music) "Movies, shows, people, music" else "Movies, shows, people", vm::setQuery,
                Modifier.windowInsetsPadding(WindowInsets.statusBars).padding(top = TOP_BAR_H, start = dims.gutter, end = dims.gutter).focusRequester(fieldFocus),
                onDone = { focus.clearFocus() },
            )
            PhoneCardMenu(
                menu, MenuPlace.GRID,
                onPlay = { item, pos -> vm.commitRecent(); onPlay(item, pos) },
                onOpen = { open(it.primary) },
            )
        }
    }
}

internal val FIELD_H = TvScale.dp(42f)

/** The web phone mode's search field in the TV glass: icon, the query, a clear ×. */
@Composable
internal fun SearchField(query: String, hint: String, onQuery: (String) -> Unit, modifier: Modifier = Modifier, onDone: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val focused by src.collectIsFocusedAsState()
    val shape = RoundedCornerShape(TvScale.dp(14f))
    BasicTextField(
        value = query,
        onValueChange = onQuery,
        singleLine = true,
        interactionSource = src,
        textStyle = LumenType.style(17.sp, FontWeight.SemiBold, LumenColors.Text),
        cursorBrush = SolidColor(LumenColors.Accent),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { onDone() }),
        modifier = modifier.fillMaxWidth(),
        decorationBox = { inner ->
            Row(
                Modifier.fillMaxWidth().height(FIELD_H)
                    .backdropBlur(shape)
                    .background(LumenColors.Fill, shape)
                    .border(if (focused) 2.dp else 1.dp, if (focused) LumenColors.Accent.copy(alpha = 0.7f) else LumenColors.Border, shape)
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Canvas(Modifier.size(20.dp)) { navIcon(NavTab.SEARCH, LumenColors.Muted) }
                Box(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    if (query.isEmpty()) Txt(hint, LumenType.style(17.sp, FontWeight.Medium, Color(0x808A93A6)))
                    inner()
                }
                if (query.isNotEmpty()) Box(Modifier.press(0.9f) { onQuery("") }.padding(4.dp)) { GlyphIcon(Glyph.CLOSE, LumenColors.Accent, size = 18.dp) }
            }
        },
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ResultRail(
    title: String, sub: String?, items: List<MergedTitle>, style: CardStyle, dims: Dims,
    onOpen: (MediaItem) -> Unit, onLongPress: (MergedTitle) -> Unit,
) {
    val state = rememberLazyListState()
    val land = style == CardStyle.LANDSCAPE
    Column(Modifier.padding(top = 18.dp)) {
        Row(Modifier.padding(horizontal = dims.gutter), verticalAlignment = Alignment.Bottom) {
            Txt(title, PT.RowHead)
            sub?.let { Txt(it, PT.RowSub, Modifier.padding(start = 8.dp)) }
        }
        LazyRow(
            state = state,
            contentPadding = PaddingValues(horizontal = dims.gutter, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(dims.cardGap),
        ) {
            items(items, key = { it.key }) { t ->
                PhoneCard(t, style, if (land) dims.landW else dims.posterW, if (land) dims.landH else dims.posterH, onClick = { onOpen(t.primary) }, marquee = !state.isScrollInProgress, onLongPress = { onLongPress(t) })
            }
        }
    }
}

/** The TV people rail: faces with the source marks, the name under each. */
@Composable
private fun People(people: List<PersonResult>, dims: Dims, onOpen: (PersonResult) -> Unit) {
    val ctx = LocalContext.current
    val resolver = LocalArtwork.current
    val px = with(LocalDensity.current) { 120.dp.roundToPx() }
    Column(Modifier.padding(top = 18.dp)) {
        Txt("People", PT.RowHead, Modifier.padding(horizontal = dims.gutter))
        LazyRow(contentPadding = PaddingValues(horizontal = dims.gutter, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(people, key = { it.key }) { p ->
                val ref = p.primary
                val req = remember(p.key) { resolver.public(ctx, ref.photoUrl, px) ?: ref.photo?.let { resolver.coil(ctx, ref.server, it, px, px) } }
                Column(Modifier.width(92.dp).press(0.95f) { onOpen(p) }, horizontalAlignment = Alignment.CenterHorizontally) {
                    Box {
                        Box(
                            Modifier.size(72.dp).clip(CircleShape).background(Brush.linearGradient(listOf(Color(0xFF2A3348), Color(0xFF161B26)))),
                            contentAlignment = Alignment.Center,
                        ) {
                            Txt(p.name.take(1).uppercase(Locale.getDefault()), LumenType.style(24.sp, FontWeight.ExtraBold, Color(0x99FFFFFF)))
                            if (req != null) AsyncImage(req, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
                            Box(Modifier.matchParentSize().border(1.dp, LumenColors.Border, CircleShape))
                        }
                        val kinds = p.refs.map { it.server.kind }.distinct()
                        SourceBadges(kinds.first(), kinds.drop(1), Modifier.align(Alignment.TopEnd), size = 17.dp)
                    }
                    Txt(p.name, PT.CardTitle.copy(textAlign = TextAlign.Center), Modifier.padding(top = 7.dp))
                    p.primary.role?.let { Txt(it, PT.Small.copy(textAlign = TextAlign.Center)) }
                }
            }
        }
    }
}
