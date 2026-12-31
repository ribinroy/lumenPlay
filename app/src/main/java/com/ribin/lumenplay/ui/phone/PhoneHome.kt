package com.ribin.lumenplay.ui.phone

import com.ribin.lumenplay.ui.components.LocalServerMarks
import com.ribin.lumenplay.ui.components.FittedMeta
import com.ribin.lumenplay.ui.components.metaParts
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.input.nestedscroll.nestedScroll
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.ribin.lumenplay.core.library.CardStyle
import com.ribin.lumenplay.core.library.HomeRow
import com.ribin.lumenplay.core.library.MergedTitle
import com.ribin.lumenplay.core.library.label
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.requests.fromRequests
import com.ribin.lumenplay.ui.components.CardColors
import com.ribin.lumenplay.ui.components.LocalSignedOutServers
import com.ribin.lumenplay.ui.components.SignedOutBanner
import com.ribin.lumenplay.ui.together.TogetherBanner
import com.ribin.lumenplay.ui.together.TogetherSheet
import com.ribin.lumenplay.ui.together.bannerAction
import com.ribin.lumenplay.ui.together.joinRows
import com.ribin.lumenplay.ui.together.rememberTogether
import com.ribin.lumenplay.ui.components.Format
import com.ribin.lumenplay.ui.components.MenuPlace
import com.ribin.lumenplay.ui.components.NavTab
import com.ribin.lumenplay.ui.components.ProgressBar
import com.ribin.lumenplay.ui.components.TitleOrLogo
import com.ribin.lumenplay.core.library.TitleLogo
import com.ribin.lumenplay.ui.components.LogoServerBadge
import com.ribin.lumenplay.ui.components.Txt
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.coerceAtMost
import com.ribin.lumenplay.ui.components.dominantColor
import com.ribin.lumenplay.ui.components.BACKDROP_W
import com.ribin.lumenplay.ui.components.TitleBackdrop
import com.ribin.lumenplay.ui.home.HomeViewModel
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.Motion

/**
 * Home on phones — the TV Home's look with phone behaviour: the header, the details block (source
 * + tech chips, title, meta with progress, overview) and the ambient glow follow the card a rail
 * was last swiped to (or last touched), the rows are free-scrolling rails. A tap on a card opens
 * its Details at once (no select-then-open focus step); a long-press opens the card menu; pull
 * the rows down to reload. Data: the TV's HomeViewModel.
 */
@Composable
fun PhoneHome(vm: HomeViewModel, onOpen: (MediaItem) -> Unit, onPlay: (MediaItem, Long) -> Unit, onOpenServers: () -> Unit = {}) {
    val ui by vm.state.collectAsState()
    val dims = rememberDims()
    LifecycleResumeEffect(vm) { vm.refreshIfStale(60_000L); onPauseOrDispose { } }
    val rows = ui.snapshot?.rows.orEmpty().filter { it.key in ui.pending || it.items.isNotEmpty() }
    var selRow by rememberSaveable { mutableStateOf<String?>(null) }
    var selKey by rememberSaveable { mutableStateOf<String?>(null) }
    val all = rows.filter { it.key !in ui.pending }
    val selected: MergedTitle? = all.firstOrNull { it.key == selRow }?.items?.firstOrNull { it.key == selKey }
        ?: all.firstOrNull()?.items?.firstOrNull()
    var tint by remember { mutableStateOf(LumenColors.DefaultAmbient) }
    val selectedNow by rememberUpdatedState(selected)
    // long-press on a card: the TV card menu as a sheet
    val menu = rememberPhoneCardMenu()
    val follow: (String, String) -> Unit = { r, k -> selRow = r; selKey = k }
    val pull = rememberPullRefresh(ui.loading, vm::refresh)
    val together = rememberTogether()
    val group by together.hub.state.collectAsState()
    var groupsOpen by remember { mutableStateOf(false) }

    val amb = rememberBackdrop()
    val page = rememberBackdrop()
    Box(Modifier.fillMaxSize().background(LumenColors.Bg)) {
        CompositionLocalProvider(LocalPageBackdrop provides amb, LocalScreenBackdrop provides page) {
            Box(Modifier.fillMaxSize().backdropSource(page)) {
                PhoneAmbient(tint, Modifier.backdropSource(amb))
                // the selected title's fanart behind the header + details block (TV TitleBackdrop)
                TitleBackdrop({ selectedNow }, Modifier.align(Alignment.TopEnd).widthIn(max = BACKDROP_W).fillMaxWidth().aspectRatio(16f / 9f))
                Column(Modifier.fillMaxSize()) {
                    Spacer(Modifier.windowInsetsPadding(WindowInsets.statusBars).height(TOP_BAR_H))
                    // a signed-out server: "sign in again" (opens Settings → Servers on its card)
                    SignedOutBanner(
                        LocalSignedOutServers.current,
                        onSignIn = { vm.requestSignIn(it.kind); onOpenServers() },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = dims.gutter).padding(top = 4.dp, bottom = 8.dp),
                        touch = true,
                    )
                    // a Watch together group is open on a Jellyfin server
                    if (LocalSignedOutServers.current.isEmpty()) TogetherBanner(
                        group, { bannerAction(together, group) { groupsOpen = true } },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = dims.gutter).padding(top = 4.dp, bottom = 8.dp),
                        touch = true,
                    )
                    // the details block (TV DetailsBlock): fixed height, follows the selection
                    Box(Modifier.fillMaxWidth().height(if (dims.heroOverview) 172.dp else 104.dp).press(1f) { selected?.let { onOpen(it.primary) } }) {
                        AnimatedContent(
                            selected,
                            transitionSpec = {
                                (fadeIn(tween(Motion.T_UI)) + slideInHorizontally(tween(260, easing = Motion.EaseOut)) { it / 16 }) togetherWith
                                    fadeOut(tween(Motion.T_FAST))
                            },
                            contentKey = { it?.key },
                            label = "details",
                        ) { s -> if (s != null) DetailsBlock(s, dims) { c -> if (s.key == selected?.key) tint = c } }
                    }
                    // the rows scroll under the block; a short fade at the top edge (TV rows area mask)
                    val list = rememberLazyListState()
                    ScrollToTopOnReselect(NavTab.HOME) { list.animateScrollToItem(0) }
                    // what Home's lazy load follows here: the top row on screen and how many rows fit
                    // (rows further down load as they scroll near, the rest once touches rest)
                    LaunchedEffect(list) {
                        snapshotFlow { lazyWindow(list.layoutInfo.visibleItemsInfo.map { it.key }) }
                            .distinctUntilChanged()
                            .collect { (top, count) ->
                                vm.visibleRows = count
                                vm.focusedRowKey = top
                            }
                    }
                    Box(Modifier.weight(1f).fillMaxWidth().nestedScroll(pull.connection)) {
                    LazyColumn(
                        state = list,
                        modifier = Modifier.fillMaxSize()
                            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                            .drawWithContent {
                                drawContent()
                                drawRect(
                                    Brush.verticalGradient(0f to Color.Transparent, 1f to Color.Black, startY = 0f, endY = 18.dp.toPx()),
                                    size = Size(size.width, 18.dp.toPx()), blendMode = BlendMode.DstIn,
                                )
                            },
                        contentPadding = PaddingValues(bottom = 16.dp + LocalTabBarSpace.current),
                    ) {
                        if (ui.offline) item(key = "offline") {
                            Txt("Can't reach your servers — showing what was loaded before.", PT.Body, Modifier.padding(horizontal = dims.gutter, vertical = 6.dp), maxLines = 2)
                        }
                        items(rows, key = { it.key }) { row ->
                            if (row.key in ui.pending) SkeletonRail(row, dims)
                            else Rail(row, dims, onFollow = { k -> follow(row.key, k) }, onLongPress = { t -> follow(row.key, t.key); if (t.primary.type != MediaType.CHANNEL) menu.open(t) }) { t ->
                                follow(row.key, t.key)
                                onOpen(t.primary)
                            }
                        }
                    }
                    PullIndicator(pull)
                    }
                }
            }
            TopBar(ui.users)
            TogetherSheet(groupsOpen, joinRows(together, group), touch = true) { groupsOpen = false }
            PhoneCardMenu(menu, MenuPlace.HOME, onPlay = onPlay, onOpen = { onOpen(it.primary) })
        }
    }
}

/**
 * What Home's lazy load follows on a phone, from the list items on screen (by key): the top
 * row's key and how many rows are visible (the "offline" banner isn't a row; at least 1).
 */
internal fun lazyWindow(visibleKeys: List<Any?>): Pair<String?, Int> {
    val rows = visibleKeys.mapNotNull { (it as? String)?.takeIf { k -> k != "offline" } }
    return rows.firstOrNull() to rows.size.coerceAtLeast(1)
}

/** The TV details block: source + chips · title · meta (+ progress, time left) · overview. */
@Composable
private fun DetailsBlock(t: MergedTitle, dims: Dims, onTint: (Color) -> Unit) {
    val i = t.primary
    Column(Modifier.fillMaxWidth().padding(horizontal = dims.gutter).padding(top = 6.dp)) {
        // the selected title's art, loaded tiny and off-screen, only to tint the ambient glow
        CardColors.get(i.key)?.let(onTint)
        Box(Modifier.size(1.dp)) {
            PhoneArt(i, i.backdrop ?: i.poster, 48.dp, 27.dp, Modifier.size(1.dp)) { bmp ->
                val c = dominantColor(bmp); CardColors.put(i.key, c); onTint(c)
            }
        }
        val heroStyle = if (dims.tablet) PT.HeroTitle.copy(fontSize = PT.H1.fontSize * 1.25f) else PT.HeroTitle
        // the logo replaces the source line AND the name once loaded (TV DetailsBlock); their joint
        // box keeps the layout and the server shows as a mark on the logo's corner
        val headH = with(LocalDensity.current) { PT.Source.fontSize.toDp() * 1.6f + heroStyle.fontSize.toDp() * 1.35f + 4.dp }
        TitleOrLogo(
            versions = t.versions, name = Format.cardTitle(i),
            maxWidth = (LocalConfiguration.current.screenWidthDp.dp - dims.gutter * 2).coerceAtMost(600.dp),
            lineHeight = headH, heightFactor = TitleLogo.HOME_HEIGHT_FACTOR, topAligned = true,
            badge = if (LocalServerMarks.current && !i.fromRequests) ({ LogoServerBadge(i.server.kind, t.alsoOnKinds.firstOrNull()) }) else null,
        ) {
            Column {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (i.fromRequests) Txt(if (i.type == MediaType.SERIES) "SHOW" else "MOVIE", PT.Source)
                    else if (LocalServerMarks.current) Txt(i.server.kind.label().uppercase(), PT.Source)
                    Format.chips(i.versions.firstOrNull()).forEach { PhoneChip(it) }
                    t.alsoOnKinds.firstOrNull()?.let { other ->
                        // narrow phones: "also on" is dropped first, then the server too; source + chips stay whole
                        PhoneAlsoOn(other, Modifier.weight(1f, fill = false).padding(start = 4.dp))
                    }
                }
                Txt(Format.cardTitle(i), heroStyle, Modifier.padding(top = 4.dp))
            }
        }
        Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            // the bar + time left are measured first and keep their room; the genre gives way first
            FittedMeta(metaParts(i), PT.HeroMeta, "  ·  ", Modifier.weight(1f, fill = false))
            (if (i.played) null else Format.timeLeft(i))?.let { left ->
                ProgressBar(i.progress, 56.dp, Modifier.padding(start = 10.dp))
                Txt(left, PT.HeroMeta.copy(color = LumenColors.Text2), Modifier.padding(start = 8.dp))
            }
        }
        if (dims.heroOverview) i.overview?.takeIf { it.isNotBlank() }?.let {
            Txt(it.replace('\n', ' '), PT.Overview, Modifier.fillMaxWidth().padding(top = 6.dp), maxLines = 2)
        }
    }
}

@Composable
private fun RowHead(row: HomeRow, dims: Dims) {
    Row(Modifier.padding(start = dims.gutter, end = dims.gutter, top = 10.dp), verticalAlignment = Alignment.Bottom) {
        Txt(row.title, PT.RowHead)
        row.subtitle?.let { Txt(it, PT.RowSub, Modifier.padding(start = 8.dp)) }
    }
}

/**
 * A rail of TV cards with a phone's free fling (no card-by-card snapping). When the user swipes
 * it, the card it comes to rest on leads the details block ([onFollow]).
 */
@Composable
private fun Rail(row: HomeRow, dims: Dims, onFollow: (String) -> Unit, onLongPress: (MergedTitle) -> Unit, onTap: (MergedTitle) -> Unit) {
    val state = rememberLazyListState()
    val land = row.style == CardStyle.LANDSCAPE
    val followNow by rememberUpdatedState(onFollow)
    LaunchedEffect(state, row.items) {
        snapshotFlow { state.isScrollInProgress }.drop(1).filter { !it }.collect {
            // the first card that is mostly on screen
            val info = state.layoutInfo
            val first = info.visibleItemsInfo.firstOrNull { it.offset >= -it.size / 2 } ?: return@collect
            row.items.getOrNull(first.index)?.let { followNow(it.key) }
        }
    }
    Column {
        RowHead(row, dims)
        LazyRow(
            state = state,
            contentPadding = PaddingValues(horizontal = dims.gutter, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(dims.cardGap),
        ) {
            items(row.items, key = { it.key }) { t ->
                PhoneCard(
                    t, row.style, if (land) dims.landW else dims.posterW, if (land) dims.landH else dims.posterH,
                    onClick = { onTap(t) },
                    onLongPress = { onLongPress(t) },
                )
            }
        }
    }
}

/** A row still loading: heading + placeholder cards at the real size. */
@Composable
private fun SkeletonRail(row: HomeRow, dims: Dims) {
    val land = row.style == CardStyle.LANDSCAPE
    Column {
        RowHead(row, dims)
        Row(Modifier.padding(horizontal = dims.gutter, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(dims.cardGap)) {
            repeat(if (land) 2 else 4) {
                Box(
                    Modifier.size(if (land) dims.landW else dims.posterW, if (land) dims.landH else dims.posterH)
                        .background(LumenColors.Card, RoundedCornerShape(14.dp)).border(1.dp, Color(0x0DFFFFFF), RoundedCornerShape(14.dp)),
                )
            }
        }
    }
}
