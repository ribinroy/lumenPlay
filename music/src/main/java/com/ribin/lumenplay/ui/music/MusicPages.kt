package com.ribin.lumenplay.ui.music

import android.view.KeyEvent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.ribin.lumenplay.ui.home.Deferred
import com.ribin.lumenplay.core.music.Album
import com.ribin.lumenplay.core.music.Artist
import com.ribin.lumenplay.core.music.CoverContrast
import com.ribin.lumenplay.core.music.MusicItem
import com.ribin.lumenplay.core.music.MusicPic
import com.ribin.lumenplay.core.music.MusicRef
import com.ribin.lumenplay.core.music.MusicText
import com.ribin.lumenplay.core.music.MusicType
import com.ribin.lumenplay.core.music.NowRow
import com.ribin.lumenplay.core.music.QueueFrom
import com.ribin.lumenplay.core.music.Track
import com.ribin.lumenplay.ui.browse.Caret
import com.ribin.lumenplay.ui.components.AmbientGlow
import com.ribin.lumenplay.ui.components.HeaderLogo
import com.ribin.lumenplay.ui.components.HeaderUser
import com.ribin.lumenplay.ui.components.NavTab
import com.ribin.lumenplay.ui.components.TopNav
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.components.requestWhenAttached
import com.ribin.lumenplay.ui.phone.LocalMusicBarSpace
import com.ribin.lumenplay.ui.phone.LocalPageBackdrop
import com.ribin.lumenplay.ui.phone.LocalScreenBackdrop
import com.ribin.lumenplay.ui.phone.LocalTabBarSpace
import com.ribin.lumenplay.ui.phone.PhoneAmbient
import com.ribin.lumenplay.ui.phone.PhoneHeaderTabs
import com.ribin.lumenplay.ui.phone.ScrollToTopOnReselect
import com.ribin.lumenplay.ui.phone.TOP_BAR_H
import com.ribin.lumenplay.ui.phone.TopBar
import com.ribin.lumenplay.ui.phone.backdropSource
import com.ribin.lumenplay.ui.phone.rememberBackdrop
import com.ribin.lumenplay.ui.phone.rememberDims
import com.ribin.lumenplay.ui.phone.scrolled
import com.ribin.lumenplay.ui.settings.Spinner
import com.ribin.lumenplay.ui.theme.Grid
import com.ribin.lumenplay.ui.theme.LocalLightweight
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType
import com.ribin.lumenplay.ui.theme.Motion
import kotlinx.coroutines.delay

/** Favorite songs shown before "Show all", so the albums and artists below are in reach. */
private const val FEW = 10

// ---- the frame ----

/**
 * What every music page is made of: the chrome, the cover's glow, and one list. [tab]: the Music tab
 * itself; else a page on top of it, under the same menu (phones: Back, search and settings).
 */
@Composable
internal fun MusicFrame(
    ui: MusicUi, tint: Color, page: PageFocus, list: LazyListState, tab: Boolean, users: List<HeaderUser> = emptyList(),
    onOpenTab: (NavTab) -> Unit = {}, nav: FocusRequester = remember { FocusRequester() }, tabIs: NavTab = NavTab.MUSIC, content: LazyListScope.(width: Dp) -> Unit,
) {
    val glow = animateColorAsState(tint, tween(600), label = "musicGlow") // (read in the glow's own scope: not the page per frame)
    if (ui.phone) {
        val amb = rememberBackdrop()
        val screen = rememberBackdrop()
        val gutter = rememberDims().gutter
        Box(Modifier.fillMaxSize().background(LumenColors.Bg)) {
            CompositionLocalProvider(LocalPageBackdrop provides amb, LocalScreenBackdrop provides screen) {
                Box(Modifier.fillMaxSize().backdropSource(screen)) {
                    Deferred { PhoneAmbient(glow.value, Modifier.backdropSource(amb)) }
                    BoxWithConstraints(Modifier.fillMaxSize()) {
                        val w = maxWidth - gutter * 2
                        LazyColumn(
                            Modifier.fillMaxSize(), list,
                            contentPadding = PaddingValues(
                                top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + TOP_BAR_H + 2.dp,
                                bottom = bottomSpace() + 24.dp,
                            ),
                        ) { content(w) }
                    }
                }
                if (tab) { ScrollToTopOnReselect(tabIs) { list.animateScrollToItem(0) }; TopBar(users, list::scrolled) } else PhoneHeaderTabs()
            }
        }
        return
    }
    val focus = LocalFocusManager.current
    LaunchedEffect(Unit) { if (!page.requester.requestWhenAttached(40)) { page.last = START; page.requester.requestWhenAttached() } }
    val me = LocalLifecycleOwner.current
    LaunchedEffect(me) { ui.backOn(me) { page.requester.requestWhenAttached(20) } }
    Box(
        Modifier.fillMaxSize().onKeyEvent { e ->
            val ev = e.nativeKeyEvent
            if (ev.action != KeyEvent.ACTION_DOWN || ev.keyCode != KeyEvent.KEYCODE_DPAD_DOWN) return@onKeyEvent false
            // past the last row: the bar, if something plays
            if (!focus.moveFocus(FocusDirection.Down) && ev.repeatCount == 0) ui.bar.takeFromPage()
            true
        },
    ) {
        Deferred { AmbientGlow(glow.value, Modifier.fillMaxSize()) }
        HeaderLogo()
        // a page opened from the tab keeps the tab's menu: Music is the way back to it
        TopNav(NavTab.MUSIC, nav, onSelect = { t -> if (tab && t == NavTab.MUSIC) page.request() else onOpenTab(t) }, onDown = page::request, onFocused = {})
        CompositionLocalProvider(LocalBringIntoViewSpec provides PageScroll) {
            LazyColumn(
                // rows fade out under the header once they scroll below it
                (if (tab) Modifier else Modifier.upTo(nav)).fillMaxSize().padding(top = 56.dp).graphicsLayer { compositingStrategy = if (list.canScrollBackward) CompositingStrategy.Offscreen else CompositingStrategy.Auto }
                    .drawWithCache {
                        val fade = Brush.verticalGradient(0f to Color.Transparent, 1f to Color.Black, endY = 13.dp.toPx())
                        onDrawWithContent { drawContent(); if (list.canScrollBackward) drawRect(fade, blendMode = BlendMode.DstIn) }
                    },
                list, contentPadding = PaddingValues(top = if (tab) 15.dp else 22.dp, bottom = if (ui.bar.shown || ui.bar.rowHere) 85.dp else 40.dp),
            ) { content(Grid.W - Grid.EdgeX * 2) }
        }
    }
}
/** The part a page opens on. */
internal const val START = "start"

@Composable
internal fun bottomSpace(): Dp {
    val tabs = LocalTabBarSpace.current
    return if (tabs > 0.dp) tabs else WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + LocalMusicBarSpace.current
}

internal val MusicUi.edge @Composable get() = if (phone) rememberDims().gutter else Grid.EdgeX

@Composable
private fun Heading(ui: MusicUi, text: String, first: Boolean = false, modifier: Modifier = Modifier) = Txt(
    text, mStyle(ui.phone, 29f, 19f, FontWeight.ExtraBold, LumenColors.Text, 38f, 26f, -0.3f),
    modifier.padding(start = ui.edge, end = ui.edge, top = if (first) 0.dp else if (ui.phone) 28.dp else 18.dp, bottom = if (ui.phone) 12.dp else 7.dp),
)

@Composable
internal fun Words(ui: MusicUi, text: String) = Txt(
    text, mStyle(ui.phone, 26f, 16f, FontWeight.Medium, LumenColors.Muted, 34f, 23f).copy(textAlign = TextAlign.Center),
    Modifier.fillMaxWidth().padding(horizontal = ui.edge, vertical = if (ui.phone) 90.dp else 60.dp), maxLines = 3,
)

/** A spinner, if it takes a moment. */
@Composable
internal fun Waiting(ui: MusicUi) {
    var late by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(400); late = true }
    Box(Modifier.fillMaxWidth().padding(vertical = if (ui.phone) 90.dp else 70.dp).height(30.dp), contentAlignment = Alignment.Center) { if (late) Spinner(size = if (ui.phone) 28.dp else 20.dp) }
}

// ---- rows ----

private fun LazyListScope.rail(ui: MusicUi, page: PageFocus, title: String, row: String, items: List<MusicItem>, first: Boolean = false, fresh: Boolean = false) {
    if (items.isEmpty()) return
    item("$row-h", "h") { Heading(ui, title, first, glides(ui)) }
    item(row, "rail") { CoverRail(ui, page, row, items, ui.edge, glides(ui), fresh = fresh) }
}

/** TVs: what is under the row with what plays makes room for it. */
@Composable
private fun LazyItemScope.glides(ui: MusicUi): Modifier =
    if (ui.phone || LocalLightweight.current) Modifier else Modifier.animateItem(null, tween(380, easing = Motion.EaseOut), null)

/** Covers side by side. */
@Composable
internal fun CoverRail(ui: MusicUi, page: PageFocus, row: String, items: List<MusicItem>, edge: Dp, modifier: Modifier = Modifier, size: Dp? = null, fresh: Boolean = false, onOpen: (MusicItem) -> Unit = ui::open) {
    val round = items[0] is Artist
    val w = size ?: if (ui.phone) (if (round) 112.dp else 138.dp) else 106.dp
    val list = rememberLazyListState()
    CompositionLocalProvider(LocalBringIntoViewSpec provides RailScroll) {
        LazyRow(
            modifier.fillMaxWidth().then(if (ui.phone) Modifier else Modifier.staysInRow()), list,
            contentPadding = PaddingValues(horizontal = edge, vertical = if (ui.phone) 2.dp else 4.dp), horizontalArrangement = Arrangement.spacedBy(if (ui.phone) 13.dp else 15.dp),
        ) { itemsIndexed(items, key = { _, m -> m.refs[0].key }) { i, m -> MusicTile(ui, m, w, page, "$row-${m.refs[0].key}", Modifier.comesIn(i, fresh), onOpen = { onOpen(m) }) } }
    }
}

private class Cells(val cols: Int, val w: Dp, val gap: Dp, val rowGap: Dp)
/** Covers in a grid: as many as fit, filling the width. */
private fun cells(phone: Boolean, round: Boolean, width: Dp): Cells {
    val gap = if (phone) 14.dp else 15.dp
    val min = if (!phone) 106.dp else if (round) 98.dp else 142.dp
    val cols = maxOf(2, ((width + gap) / (min + gap)).toInt())
    return Cells(cols, (width - gap * (cols - 1)) / cols, gap, if (phone) 16.dp else 13.dp)
}

private fun LazyListScope.grid(ui: MusicUi, page: PageFocus, row: String, items: List<MusicItem>, width: Dp, fresh: Boolean = false, sub: (MusicItem) -> String? = { null }) {
    val c = cells(ui.phone, items[0] is Artist, width)
    val rows = (items.size + c.cols - 1) / c.cols
    items(rows, { "$row-$it" }, { "grid" }) { r ->
        Row(Modifier.padding(start = ui.edge, bottom = c.rowGap).then(if (ui.phone) Modifier else Modifier.staysInRow()), horizontalArrangement = Arrangement.spacedBy(c.gap)) {
            for (i in r * c.cols until minOf(items.size, (r + 1) * c.cols)) MusicTile(ui, items[i], c.w, page, "$row-$i", Modifier.comesIn(i, fresh), sub(items[i]))
        }
    }
}

/** Songs in one or two columns. */
internal fun LazyListScope.songs(ui: MusicUi, page: PageFocus, row: String, n: Int, cols: Int, song: @Composable (i: Int, key: String, modifier: Modifier) -> Unit) {
    items((n + cols - 1) / cols, { "$row-$it" }, { "songs$cols" }) { r ->
        Row(Modifier.padding(start = ui.edge, end = ui.edge, bottom = SONG_GAP).then(if (cols > 1 && !ui.phone) Modifier.staysInRow() else Modifier), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            for (i in r * cols until (r + 1) * cols) if (i < n) song(i, "$row-$i", Modifier.weight(1f)) else Spacer(Modifier.weight(1f))
        }
    }
}

// ---- the tab ----

@Composable
internal fun MusicChip(ui: MusicUi, page: PageFocus, key: String, label: String, on: Boolean, modifier: Modifier = Modifier, value: String? = null, icon: MGlyph? = null, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val fill by animateFloatAsState(if (focused) 1f else 0f, tween(Motion.T_QUICK), label = "mchip")
    val scale by animateFloatAsState(if (focused) 1.06f else 1f, Motion.springPress(), label = "mchipS")
    val act = icon != null // (does something, and isn't one of the choices)
    val fg = lerp(if (on || act) Color.White else Color(0xC7EEF1F6), LumenColors.OnLight, fill)
    Box(
        modifier.graphicsLayer { scaleX = scale; scaleY = scale }.semantics { selected = on }
            .musicSpot(ui, page, key, onFocus = { focused = it }, onClick = onClick)
            .height(if (ui.phone) 38.dp else 22.dp)
            .background(lerp(if (act) Color(0x388FB9FF) else if (on) Color(0x268FB9FF) else LumenColors.Card, Color.White.copy(alpha = 0.94f), fill), CircleShape)
            .border(1.dp, lerp(if (on) Color(0x8C8FB9FF) else LumenColors.Border, Color.Transparent, fill), CircleShape)
            .padding(horizontal = if (ui.phone) 15.dp else 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        val st = LumenType.style(if (ui.phone) 14.5.sp else 10.5.sp, FontWeight.SemiBold, fg, letterSpacing = 0.1.sp)
        if (value == null && icon == null) Txt(label, st)
        else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (ui.phone) 7.dp else 5.dp)) {
            if (icon != null) MIcon(icon, fg, if (ui.phone) 19.dp else 12.5.dp)
            Txt(label, if (value == null) st else st.copy(color = fg.copy(alpha = fg.alpha * 0.62f)))
            if (value != null) { Txt(value, st.copy(fontWeight = FontWeight.Bold)); Caret(fg, Modifier.size(if (ui.phone) 10.dp else 7.dp)) }
        }
    }
}

/** [only]: no choice of views, this tab is the favorites' own (LumenMusic); [without]: it has one elsewhere. */
@Composable
fun MusicTabScreen(vm: MusicTabViewModel, ui: MusicUi, users: List<HeaderUser>, onOpenTab: (NavTab) -> Unit, only: MusicView? = null, without: MusicView? = null) {
    val s by vm.state.collectAsState()
    ui.watchHearts()
    val page = rememberPageFocus("chip-${s.view.name}")
    val nav = remember { FocusRequester() }
    val list = rememberLazyListState()
    DisposableEffect(Unit) { vm.onScreen(true); onDispose { vm.onScreen(false) } }
    // the first time a view shows something, its parts come in one by one; coming back, they are there
    var came by rememberSaveable { mutableStateOf<String?>(null) }
    val fresh = came != s.view.name
    LaunchedEffect(s.content != null, s.view) { if (s.content != null) { delay(700); came = s.view.name } }
    var at by rememberSaveable { mutableStateOf(s.view.name) }
    LaunchedEffect(s.view) { if (at != s.view.name) { at = s.view.name; list.scrollToItem(0) } }
    LaunchedEffect(list) { snapshotFlow { list.layoutInfo.let { i -> (i.visibleItemsInfo.lastOrNull()?.index ?: 0) >= i.totalItemsCount - 4 } to list.layoutInfo.totalItemsCount }.collect { if (it.first) vm.more() } }
    (s.content as? MusicContent.Songs)?.let { FollowSongs(ui, page, it.list, list) }
    val now by ui.player.now.collectAsState()
    val pic = now?.track?.pic ?: s.content.pic()
    // TVs: what plays has a row of its own at the top of "For you"
    val scope = rememberCoroutineScope()
    val large = rememberSaveable { mutableStateOf(NowRow.Large.WORDS) } // (back from Now playing it stands as it stood)
    val row = remember { RowState(page, list, scope, large) }
    val playing = now.takeIf { NowRow.shows(!ui.phone, s.view == MusicView.START, it != null) }
    DisposableEffect(Unit) { if (!ui.phone) ui.bar.row = row; onDispose { if (ui.bar.row === row) { ui.bar.rowLeft = row.forYou && row.near; ui.bar.row = null } } }
    SideEffect { row.forYou = s.view == MusicView.START }
    StaysStill(list, playing != null, below = !page.onChips && !page.last.startsWith("now-"))
    LaunchedEffect(page, row) { snapshotFlow { page.last }.collect { if (page.onChips) row.from = it } }
    playing?.let { AskWords(ui, row, it) }
    // it went with the focus in it
    LaunchedEffect(playing == null) { if (playing == null && page.last.startsWith("now-")) { page.last = "chip-${s.view.name}"; page.requester.requestWhenAttached(20) } }
    val light = LocalLightweight.current
    MusicFrame(ui, coverColor(pic, CoverContrast.GLOW), page, list, tab = true, users, onOpenTab, nav, if (only == null) NavTab.MUSIC else NavTab.FAVORITES) { width ->
        item("top", "top") {
            // a phone's row is wider than it: the chosen one comes into view
            val places = remember { HashMap<MusicView, Int>() }
            val across = rememberScrollState()
            if (ui.phone) LaunchedEffect(s.view) { withFrameNanos { }; places[s.view]?.let { across.animateScrollTo((it - across.viewportSize / 2).coerceIn(0, across.maxValue)) } }
            val views = MusicView.entries.filter { v -> v != without && (v != MusicView.FAVORITES || vm.hasHearts()) && (v != MusicView.FOLDERS || vm.hasFolders()) }
            // Up from the row goes back to where Down came from
            val from = row.from.takeIf { f -> f == "mix-all" || views.any { f == "chip-${it.name}" } } ?: "chip-${s.view.name}"
            val back = { key: String -> if (key == from) Modifier.focusRequester(row.chip) else Modifier }
            val chips: @Composable () -> Unit = {
                views.forEach { v -> MusicChip(ui, page, "chip-${v.name}", v.label, v == s.view, if (ui.phone) Modifier.onPlaced { places[v] = it.positionInParent().x.toInt() + it.size.width / 2 } else back("chip-${v.name}")) { vm.choose(v) } }
            }
            if (ui.phone) Column(Modifier.padding(top = 10.dp, bottom = 20.dp)) {
                Row(Modifier.padding(start = ui.edge, end = ui.edge, bottom = if (only == null) 12.dp else 0.dp).fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Txt(only?.label ?: "Music", mStyle(true, 44f, 28f, FontWeight.ExtraBold, LumenColors.Text, 60f, 36f, -0.4f))
                    if (only == null) ShuffleAll(ui, page)
                }
                if (only == null) Row(Modifier.horizontalScroll(across).padding(horizontal = ui.edge, vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { chips() }
            } else Row(Modifier.padding(start = ui.edge, end = ui.edge, bottom = 15.dp).fillMaxWidth().height(30.dp).staysInRow().focusProperties { up = nav }, verticalAlignment = Alignment.CenterVertically) {
                Txt("Music", mStyle(false, 44f, 28f, FontWeight.ExtraBold, LumenColors.Text, 60f, spacing = -0.8f), Modifier.padding(end = 18.dp))
                ShuffleAll(ui, page, Modifier.padding(end = 13.dp).then(back("mix-all")))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { chips() }
                Spacer(Modifier.weight(1f))
                s.count?.let { Txt(it, mStyle(false, 21f, 13f, FontWeight.SemiBold, LumenColors.Muted, spacing = 0.4f)) }
            }
        }
        if (playing != null) item(RowState.KEY, "now") {
            PlayingRow(ui, page, row, playing, hasUnder = (s.content as? MusicContent.Start)?.played?.isNotEmpty() == true, if (light) Modifier else Modifier.animateItem(tween(260), null, tween(160)))
        }
        when (val c = s.content) {
            null -> item("wait") { Waiting(ui) }
            is MusicContent.Words -> item("words") { Words(ui, c.text) }
            is MusicContent.Start -> {
                if (c.played.isNotEmpty()) {
                    val cols = if (ui.phone) 2 else 3
                    item("quick-h", "h") { Heading(ui, "Jump back in", first = true, glides(ui)) }
                    val quick = c.played.take(6)
                    items((quick.size + cols - 1) / cols, { "quick-$it" }, { "quick" }) { r ->
                        val up = if (playing != null && r == 0) Modifier.focusProperties { up = row.card } else Modifier
                        Row(glides(ui).padding(start = ui.edge, end = ui.edge, bottom = 8.dp).then(if (ui.phone) Modifier else Modifier.staysInRow()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (i in r * cols until (r + 1) * cols) if (i < quick.size) QuickTile(ui, quick[i], page, "quick-$i", Modifier.weight(1f).comesIn(i, fresh).then(up).then(if (i == 0) Modifier.focusRequester(row.under) else Modifier)) else Spacer(Modifier.weight(1f))
                        }
                    }
                }
                rail(ui, page, "Recently added", "added", c.added, c.played.isEmpty(), fresh)
                rail(ui, page, "Your playlists", "lists", c.lists, fresh = fresh)
                rail(ui, page, "Artists", "artists", c.artists, fresh = fresh)
            }
            is MusicContent.Hearts -> {
                if (c.songs.isNotEmpty()) {
                    item("fav-h") { FavoriteSongsHead(ui, page, c.songs) }
                    val short = c.songs.size > FEW + 2 && !s.allSongs
                    songs(ui, page, "fav", if (short) FEW else c.songs.size, if (ui.phone && width < 700.dp) 1 else 2) { i, key, m ->
                        SongRow(ui, c.songs[i], "${i + 1}", page, key, m, art = true) { ui.player.play(c.songs, i, from = QueueFrom.Favorites) }
                    }
                    if (short) item("fav-all") {
                        Row(Modifier.padding(start = ui.edge, top = 8.dp)) { MusicChip(ui, page, "fav-all", "Show all ${c.songs.size}", false) { page.last = "fav-$FEW"; vm.showAllSongs() } }
                    }
                }
                rail(ui, page, "Albums", "favalb", c.albums, c.songs.isEmpty(), fresh)
                rail(ui, page, "Artists", "favart", c.artists, fresh = fresh)
            }
            is MusicContent.Songs -> allSongs(ui, page, c.list)
            is MusicContent.Files -> folder(ui, page, c.files, emptyList(), vm::again)
            is MusicContent.Grid -> grid(ui, page, c.view.name, c.items, width, fresh)
        }
    }
    // "Show all": the first of the songs that came gets the focus
    if (!ui.phone) LaunchedEffect(s.allSongs) { if (s.allSongs && page.last == "fav-$FEW") page.requester.requestWhenAttached(20) }
}

/** Random songs of everything, whichever list is open. */
@Composable
private fun ShuffleAll(ui: MusicUi, page: PageFocus, modifier: Modifier = Modifier) = MusicChip(ui, page, "mix-all", "Shuffle all", false, modifier, icon = MGlyph.SHUFFLE, onClick = ui::shuffleAll)

private fun MusicContent?.pic(): MusicPic? = when (this) {
    is MusicContent.Start -> (played.firstOrNull() ?: added.firstOrNull() ?: lists.firstOrNull())?.pic
    is MusicContent.Songs -> list[0]?.pic
    is MusicContent.Hearts -> songs.firstOrNull()?.pic ?: albums.firstOrNull()?.pic ?: artists.firstOrNull()?.pic
    else -> null
}

@Composable
private fun FavoriteSongsHead(ui: MusicUi, page: PageFocus, songs: List<Track>) {
    val ms = remember(songs) { songs.sumOf { it.durationMs } }
    Row(Modifier.padding(start = ui.edge, end = ui.edge, bottom = if (ui.phone) 10.dp else 9.dp).fillMaxWidth().then(if (ui.phone) Modifier else Modifier.staysInRow()), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Txt("Songs", mStyle(ui.phone, 29f, 19f, FontWeight.ExtraBold, LumenColors.Text, 38f, 26f, -0.3f))
            Txt(MusicText.songs(songs.size) + if (ms > 0) " · ${MusicText.longTime(ms)}" else "", mStyle(ui.phone, 21f, 13f, FontWeight.Medium, LumenColors.Muted))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(if (ui.phone) 10.dp else 9.dp)) {
            PlayButton(ui, page, "fav-play", ui.isOn(QueueFrom.Favorites), compact = true) { ui.player.play(songs, 0, false, QueueFrom.Favorites) }
            ShuffleButton(ui, page, "fav-mix", compact = true) { ui.player.play(songs, null, true, QueueFrom.Favorites) }
        }
    }
}

// ---- an album, a playlist, an artist ----

@Composable
fun MusicItemScreen(vm: MusicItemViewModel, ui: MusicUi, onOpenTab: (NavTab) -> Unit = {}) {
    val s by vm.state.collectAsState()
    val page = rememberPageFocus(START)
    val list = rememberLazyListState()
    val item = s.item
    val refs = item?.refs ?: listOf(vm.ref)
    val from = if (vm.type == MusicType.PLAYLIST) QueueFrom.List(vm.ref) else null
    val artist = vm.type == MusicType.ARTIST
    fun start(shuffle: Boolean) {
        if (!artist && s.tracks.isNotEmpty()) ui.player.play(s.tracks, if (shuffle) null else 0, shuffle, from)
        else if (item != null) ui.start(item, shuffle)
    }
    // several discs: a small heading in front of each
    val rows = remember(s.tracks) {
        val discs = vm.type == MusicType.ALBUM && s.tracks.any { (it.disc ?: 1) != (s.tracks[0].disc ?: 1) }
        buildList { s.tracks.forEachIndexed { i, t -> if (discs && (i == 0 || t.disc != s.tracks[i - 1].disc)) add(-(t.disc ?: 1)); add(i) } }
    }
    MusicFrame(ui, coverColor(item?.pic, CoverContrast.GLOW), page, list, tab = false, onOpenTab = onOpenTab) { width ->
        item("head", "head") { Head(ui, page, vm.type, item, s, refs, width, ::start) }
        val words = s.words
        when {
            !s.loaded -> item("wait") { Waiting(ui) }
            words != null -> item("words") { Words(ui, words) }
            artist -> {
                if (s.tracks.isNotEmpty()) {
                    item("top-h", "h") { Heading(ui, "Top songs", first = true) }
                    songs(ui, page, "top", s.tracks.size, if (ui.phone) 1 else 2) { i, key, m ->
                        SongRow(ui, s.tracks[i], "${i + 1}", page, key, m, art = true, artist = item?.title) { ui.player.play(s.tracks, i) }
                    }
                }
                if (s.albums.isNotEmpty()) {
                    item("alb-h", "h") { Heading(ui, "Albums", first = s.tracks.isEmpty()) }
                    grid(ui, page, "alb", s.albums, width) { (it as Album).year?.toString() }
                }
            }
            else -> {
                val list1 = vm.type == MusicType.PLAYLIST
                items(rows.size, { "song-$it" }, { if (rows[it] < 0) "disc" else "song" }) { k ->
                    val i = rows[k]
                    if (i < 0) Txt(
                        "DISC ${-i}", mStyle(ui.phone, 20f, 12f, FontWeight.Bold, LumenColors.Muted2, spacing = if (ui.phone) 1.2f else 1.6f),
                        Modifier.padding(start = ui.edge + if (ui.phone) 4.dp else 13.dp, top = if (ui.phone) 18.dp else 12.dp, bottom = 6.dp),
                    ) else {
                        val t = s.tracks[i]
                        SongRow(
                            ui, t, "${if (list1) i + 1 else t.index ?: (i + 1)}", page, "song-$i", Modifier.padding(start = ui.edge, end = ui.edge, bottom = SONG_GAP).fillMaxWidth(),
                            art = list1, album = list1, artist = (item as? Album)?.artist,
                        ) { ui.player.play(s.tracks, i, from = from) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Head(ui: MusicUi, page: PageFocus, type: MusicType, item: MusicItem?, s: MusicItemState, refs: List<MusicRef>, width: Dp, start: (Boolean) -> Unit) {
    val phone = ui.phone
    val round = type == MusicType.ARTIST
    val centred = phone && width < 560.dp
    val on = ui.isOn(refs)
    val art: @Composable (Dp) -> Unit = { size -> Cover(item?.pic, size, if (round) CircleShape else RoundedCornerShape(if (phone) 16.dp else 11.dp), round = round) }
    val text: @Composable (Modifier) -> Unit = { m ->
        Column(m, horizontalAlignment = if (centred) Alignment.CenterHorizontally else Alignment.Start) {
            if (!phone) Txt(type.name, mStyle(false, 20f, 10f, FontWeight.Bold, LumenColors.Accent, spacing = 2.4f))
            val long = (item?.title?.length ?: 0) > 22
            Txt(
                item?.title.orEmpty(),
                (if (long) mStyle(phone, 58f, 26f, FontWeight.ExtraBold, LumenColors.Text, 68f, 32f, if (phone) -0.4f else -1f) else mStyle(phone, 78f, 26f, FontWeight.ExtraBold, LumenColors.Text, 88f, 32f, if (phone) -0.4f else -1.8f))
                    .copy(textAlign = if (centred) TextAlign.Center else TextAlign.Start),
                Modifier.padding(top = if (phone) 0.dp else 4.dp), maxLines = if (phone) 3 else 2,
            )
            Facts(ui, page, item, s)
            Row(Modifier.padding(top = if (phone) 18.dp else 14.dp).then(if (phone) Modifier else Modifier.staysInRow()), horizontalArrangement = Arrangement.spacedBy(if (phone) 10.dp else 9.dp)) {
                val w = if (phone) Modifier.width(if (centred) ((width - 20.dp - 50.dp) / 2).coerceAtMost(220.dp) else 150.dp) else Modifier
                PlayButton(ui, page, START, on, w) { start(false) }
                ShuffleButton(ui, page, "mix", w) { start(true) }
                if (type != MusicType.PLAYLIST) HeartButton(ui, page, "heart", refs)
            }
        }
    }
    if (centred) Column(Modifier.fillMaxWidth().padding(start = ui.edge, end = ui.edge, top = 14.dp, bottom = 22.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        art((width * 0.6f).coerceAtMost(260.dp))
        text(Modifier.padding(top = 20.dp).fillMaxWidth())
    } else Row((if (phone) Modifier else Modifier.wholeInView()).fillMaxWidth().padding(start = ui.edge, end = ui.edge, top = if (phone) 10.dp else 0.dp, bottom = 24.dp), verticalAlignment = Alignment.Bottom) {
        art(if (phone) 190.dp else 170.dp)
        text(Modifier.weight(1f).padding(start = if (phone) 24.dp else 26.dp))
    }
}

/** "Artist · 2021 · 12 songs · 48 min": an album's artist leads to them. */
@Composable
private fun Facts(ui: MusicUi, page: PageFocus, item: MusicItem?, s: MusicItemState) {
    val phone = ui.phone
    val st = mStyle(phone, 24f, 14f, FontWeight.Medium, LumenColors.Muted, 36f, 22f)
    val bits = buildList {
        (item as? Album)?.year?.let { add("$it") }
        if (item is Artist) { if (s.loaded && s.words == null) add(if (s.albums.size == 1) "1 album" else "${s.albums.size} albums") }
        else if (s.tracks.isNotEmpty()) { add(MusicText.songs(s.tracks.size)); s.tracks.sumOf { it.durationMs }.let { if (it > 0) add(MusicText.longTime(it)) } }
    }
    Row(Modifier.padding(top = if (phone) 5.dp else 6.dp).height(if (phone) 22.dp else 18.dp), verticalAlignment = Alignment.CenterVertically) {
        (item as? Album)?.takeIf { MusicText.by(it).isNotEmpty() }?.let { a ->
            var focused by remember { mutableStateOf(false) }
            val name = st.copy(fontWeight = FontWeight.Bold, color = if (focused) LumenColors.OnLight else Color.White)
            val to = a.artistRef
            if (to == null) Txt(a.artist, name)
            // (the white pill reaches past the name on both sides, which stays in line with the title)
            else Box(
                Modifier.offset(x = if (phone) 0.dp else (-6).dp).musicSpot(ui, page, "by", onFocus = { focused = it }) { ui.open(MusicType.ARTIST, to) }
                    .background(Color.White.copy(alpha = if (focused) 0.94f else 0f), RoundedCornerShape(6.dp)).padding(horizontal = if (phone) 0.dp else 6.dp),
            ) { Txt(a.artist, name) }
            if (bits.isNotEmpty() && (phone || to == null)) Dot(phone)
            else if (bits.isNotEmpty()) Box(Modifier.offset(x = (-6).dp)) { Dot(false) }
        }
        bits.forEachIndexed { i, b -> if (i > 0) Dot(phone); Txt(b, st) }
    }
}
