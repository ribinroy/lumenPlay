package com.ribin.lumenplay.ui.phone

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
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
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.ribin.lumenplay.R
import com.ribin.lumenplay.core.library.CardStyle
import com.ribin.lumenplay.core.library.HomeRow
import com.ribin.lumenplay.core.library.MergedTitle
import com.ribin.lumenplay.core.library.label
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.ui.components.CardColors
import com.ribin.lumenplay.ui.components.Format
import com.ribin.lumenplay.ui.components.HeaderUser
import com.ribin.lumenplay.ui.components.NavTab
import com.ribin.lumenplay.ui.components.ProgressBar
import com.ribin.lumenplay.ui.components.ServerMark
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.components.dominantColor
import com.ribin.lumenplay.ui.home.HomeViewModel
import com.ribin.lumenplay.ui.settings.Avatar
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.Motion
import kotlinx.coroutines.delay

/**
 * Home on phones — the TV Home adapted to touch: the header (logo · Home / Movies / Shows /
 * search / settings · accounts), the details block that follows the selected card (source +
 * tech chips, title, meta with progress, overview), the ambient glow tinted from that card's
 * art, and the rows as rails that snap to cards with the TV's focus look on the selected one.
 * Touch: a tap selects a card (the details block follows, as focus does on the TV); a tap on
 * the selected card, or on the details block, opens Details. Data: the TV's HomeViewModel.
 */
@Composable
fun PhoneHome(vm: HomeViewModel, onOpen: (MediaItem) -> Unit, onPlay: (MediaItem, Long) -> Unit) {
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
    var notice by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(notice) { if (notice != null) { delay(2600); notice = null } }

    val amb = rememberBackdrop()
    val page = rememberBackdrop()
    Box(Modifier.fillMaxSize().background(LumenColors.Bg)) {
        androidx.compose.runtime.CompositionLocalProvider(LocalPageBackdrop provides amb, LocalScreenBackdrop provides page) {
            Box(Modifier.fillMaxSize().backdropSource(page)) {
                PhoneAmbient(tint, Modifier.backdropSource(amb))
                Column(Modifier.fillMaxSize()) {
                    Spacer(Modifier.windowInsetsPadding(WindowInsets.statusBars).height(HEADER_H))
                    // the details block (TV DetailsBlock): fixed height, follows the selection
                    Box(Modifier.fillMaxWidth().height(if (dims.heroOverview) 172.dp else 104.dp).press(1f) { selected?.let { onOpen(it.primary) } }) {
                        AnimatedContent(
                            selected?.key,
                            transitionSpec = {
                                (fadeIn(tween(Motion.T_UI)) + slideInHorizontally(tween(260, easing = Motion.EaseOut)) { it / 16 }) togetherWith
                                    fadeOut(tween(120))
                            },
                            label = "details",
                        ) { _ -> if (selected != null) DetailsBlock(selected, dims) { tint = it } }
                    }
                    // the rows scroll under the block; a short fade at the top edge (TV rows area mask)
                    LazyColumn(
                        Modifier.weight(1f).fillMaxWidth()
                            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                            .drawWithContent {
                                drawContent()
                                drawRect(
                                    Brush.verticalGradient(0f to Color.Transparent, 1f to Color.Black, startY = 0f, endY = 18.dp.toPx()),
                                    size = androidx.compose.ui.geometry.Size(size.width, 18.dp.toPx()), blendMode = BlendMode.DstIn,
                                )
                            },
                        contentPadding = PaddingValues(bottom = 24.dp + androidx.compose.foundation.layout.WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()),
                    ) {
                        if (ui.offline) item(key = "offline") {
                            Txt("Can't reach your servers — showing what was loaded before.", PT.Body, Modifier.padding(horizontal = dims.gutter, vertical = 6.dp), maxLines = 2)
                        }
                        items(rows, key = { it.key }) { row ->
                            if (row.key in ui.pending) SkeletonRail(row, dims)
                            else Rail(row, dims, selectedKey = selected?.key.takeIf { row.key == (selRow ?: all.firstOrNull()?.key) }) { t ->
                                if (selected?.key == t.key && (selRow ?: all.firstOrNull()?.key) == row.key) onOpen(t.primary)
                                else { selRow = row.key; selKey = t.key }
                            }
                        }
                    }
                }
            }
            Header(ui.users) { tab -> if (tab != NavTab.HOME) notice = "${tab.label ?: if (tab == NavTab.SEARCH) "Search" else "Settings"} is coming to phones next." }
            AnimatedVisibility(notice != null, Modifier.align(Alignment.BottomCenter), enter = fadeIn(tween(160)), exit = fadeOut(tween(200))) {
                Box(
                    Modifier.windowInsetsPadding(WindowInsets.navigationBars).padding(bottom = 20.dp)
                        .backdropBlur(RoundedCornerShape(22.dp), 20.dp, page)
                        .background(Color(0xCC0B0E15), RoundedCornerShape(22.dp)).border(1.dp, LumenColors.Border, RoundedCornerShape(22.dp))
                        .padding(horizontal = 18.dp, vertical = 11.dp),
                ) { Txt(notice ?: "", PT.Waiting) }
            }
        }
    }
}

private val HEADER_H = 56.dp

/**
 * The TV header (HeaderLogo · TopNav · account chips): logo left, the nav pills in the middle
 * (active = white with the accent dot), the signed-in accounts right, over a fading band.
 */
@Composable
private fun Header(users: List<HeaderUser>, onTab: (NavTab) -> Unit) {
    Box(
        Modifier.fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color(0xE605070D), Color(0x8005070D), Color.Transparent)))
            .windowInsetsPadding(WindowInsets.statusBars)
            .height(HEADER_H)
            .padding(horizontal = 14.dp),
    ) {
        Image(painterResource(R.drawable.logo_mark), "LumenPlay", Modifier.align(Alignment.CenterStart).size(TvScale.dp(26f)))
        Row(Modifier.align(Alignment.Center), verticalAlignment = Alignment.CenterVertically) {
            NavTab.entries.forEach { tab -> NavPill(tab, active = tab == NavTab.HOME) { onTab(tab) } }
        }
        // the account chips (TV header): avatar + its server's mark
        Row(Modifier.align(Alignment.CenterEnd), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            users.take(3).forEach { u ->
                Box {
                    Avatar(u.server, u.server.kind, u.user, 26.dp)
                    Box(Modifier.align(Alignment.BottomEnd).offset(x = 3.dp, y = 3.dp).size(12.dp).background(Color(0xFF0A0C12), RoundedCornerShape(4.dp)), contentAlignment = Alignment.Center) {
                        ServerMark(u.server.kind, size = 8.dp)
                    }
                }
            }
        }
    }
}

@Composable
private fun NavPill(tab: NavTab, active: Boolean, onClick: () -> Unit) {
    val fg = if (active) Color.White else Color(0x7AEEF1F6)
    Box(Modifier.press(0.92f, onClick = onClick).height(32.dp).padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
        if (tab.label != null) Txt(tab.label, PT.Nav.copy(color = fg))
        else Canvas(Modifier.size(15.dp)) {
            val s = size.width / 24f
            val stroke = Stroke(width = 2.3f * s, cap = StrokeCap.Round)
            if (tab == NavTab.SEARCH) {
                drawCircle(fg, radius = 6.5f * s, center = Offset(10.5f * s, 10.5f * s), style = stroke)
                drawLine(fg, Offset(15.4f * s, 15.4f * s), Offset(20f * s, 20f * s), strokeWidth = 2.4f * s, cap = StrokeCap.Round)
            } else {
                drawCircle(fg, radius = 3.2f * s, center = Offset(12f * s, 12f * s), style = Stroke(2.2f * s))
                val c = 12f * s
                for (k in 0 until 8) {
                    val a = Math.toRadians(k * 45.0)
                    val cos = Math.cos(a).toFloat(); val sin = Math.sin(a).toFloat()
                    drawLine(fg, Offset(c + cos * 6.2f * s, c + sin * 6.2f * s), Offset(c + cos * 9.2f * s, c + sin * 9.2f * s), strokeWidth = 2.2f * s, cap = StrokeCap.Round)
                }
            }
        }
        if (active) Box(Modifier.align(Alignment.BottomCenter).offset(y = (-1).dp).size(4.dp).background(LumenColors.Accent, CircleShape))
    }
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
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Txt(i.server.kind.label().uppercase(), PT.Source)
            Format.chips(i.versions.firstOrNull()).forEach { PhoneChip(it) }
            t.alsoOnKinds.firstOrNull()?.let { other ->
                Txt("also on", PT.Small.copy(color = LumenColors.Muted), Modifier.padding(start = 4.dp))
                ServerMark(other, size = 12.dp)
                Txt(other.label(), PT.Small.copy(color = LumenColors.Muted))
            }
        }
        Txt(Format.cardTitle(i), if (dims.tablet) PT.HeroTitle.copy(fontSize = PT.H1.fontSize * 1.25f) else PT.HeroTitle, Modifier.padding(top = 4.dp))
        Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Txt(metaParts(i).joinToString("  ·  "), PT.HeroMeta, Modifier.weight(1f, fill = false))
            if (i.progress > 0f && !i.played) {
                ProgressBar(i.progress, 56.dp, Modifier.padding(start = 10.dp))
                Format.timeLeft(i)?.let { Txt(it, PT.HeroMeta.copy(color = LumenColors.Text2), Modifier.padding(start = 8.dp)) }
            }
        }
        if (dims.heroOverview) i.overview?.takeIf { it.isNotBlank() }?.let {
            Txt(it.replace('\n', ' '), PT.Overview, Modifier.padding(top = 6.dp), maxLines = 2)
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

/** A rail of TV cards; flings settle on a card edge. [selectedKey] wears the TV focus look. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Rail(row: HomeRow, dims: Dims, selectedKey: String?, onTap: (MergedTitle) -> Unit) {
    val state = rememberLazyListState()
    val land = row.style == CardStyle.LANDSCAPE
    Column {
        RowHead(row, dims)
        LazyRow(
            state = state,
            flingBehavior = rememberSnapFlingBehavior(state, SnapPosition.Start),
            // room for the selected card's 1.06× + rim (a rail clips to its bounds)
            contentPadding = PaddingValues(horizontal = dims.gutter, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(dims.cardGap),
        ) {
            items(row.items, key = { it.key }) { t ->
                PhoneCard(
                    t, row.style, if (land) dims.landW else dims.posterW, if (land) dims.landH else dims.posterH,
                    onClick = { onTap(t) }, selected = t.key == selectedKey,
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
                        .background(Color(0x0FFFFFFF), RoundedCornerShape(14.dp)).border(1.dp, Color(0x0DFFFFFF), RoundedCornerShape(14.dp)),
                )
            }
        }
    }
}
