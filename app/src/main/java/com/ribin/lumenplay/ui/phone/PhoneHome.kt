package com.ribin.lumenplay.ui.phone

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.ribin.lumenplay.R
import com.ribin.lumenplay.core.library.CardStyle
import com.ribin.lumenplay.core.library.HomeRow
import com.ribin.lumenplay.core.library.MergedTitle
import com.ribin.lumenplay.core.library.inLibrary
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.ui.components.CardColors
import com.ribin.lumenplay.ui.components.Format
import com.ribin.lumenplay.ui.components.HeaderUser
import com.ribin.lumenplay.ui.components.ProgressBar
import com.ribin.lumenplay.ui.components.ServerMark
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.components.dominantColor
import com.ribin.lumenplay.core.library.label
import com.ribin.lumenplay.ui.home.HomeViewModel
import com.ribin.lumenplay.ui.settings.Avatar
import com.ribin.lumenplay.ui.theme.LumenColors

/**
 * Home on phones (the web app's phone mode, styles/mobile/home.css): logo + account marks over
 * the ambient glow, a hero for the featured title (source + tech chips, big title, meta with
 * progress, overview, Play / Resume), then every configured row as a swipeable rail that snaps
 * to cards. Data, merge, resume overlay and refresh are the TV's HomeViewModel.
 */
@Composable
fun PhoneHome(vm: HomeViewModel, onOpen: (MediaItem) -> Unit, onPlay: (MediaItem, Long) -> Unit) {
    val ui by vm.state.collectAsState()
    val dims = rememberDims()
    LifecycleResumeEffect(vm) { vm.refreshIfStale(60_000L); onPauseOrDispose { } }
    val rows = ui.snapshot?.rows.orEmpty()
    val hero = rows.firstOrNull { it.key !in ui.pending && it.items.isNotEmpty() }?.items?.firstOrNull()
    var tint by remember { mutableStateOf(LumenColors.DefaultAmbient) }

    val amb = rememberBackdrop()
    val page = rememberBackdrop()
    Box(Modifier.fillMaxSize().background(LumenColors.Bg)) {
      androidx.compose.runtime.CompositionLocalProvider(LocalPageBackdrop provides amb, LocalScreenBackdrop provides page) {
       Box(Modifier.fillMaxSize().backdropSource(page)) {
        PhoneAmbient(tint, Modifier.backdropSource(amb))
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 28.dp)) {
            item(key = "top") { Column { Spacer(Modifier.windowInsetsTopHeight(WindowInsets.statusBars)); Spacer(Modifier.height(64.dp)) } }
            item(key = "hero") {
                AnimatedContent(hero?.key, transitionSpec = { fadeIn(tween(260)) togetherWith fadeOut(tween(160)) }, label = "hero") { _ ->
                    if (hero != null) Hero(hero, dims, onOpen, onPlay) { tint = it } else Spacer(Modifier.height(if (ui.loading) 160.dp else 0.dp))
                }
            }
            if (ui.offline) item(key = "offline") {
                Txt("Can't reach your servers — showing what was loaded before.", PT.Body, Modifier.padding(horizontal = dims.gutter, vertical = 8.dp), maxLines = 2)
            }
            items(rows, key = { it.key }) { row ->
                when {
                    row.key in ui.pending -> SkeletonRail(row, dims)
                    row.items.isNotEmpty() -> Rail(row, dims, onOpen)
                }
            }
            item(key = "bottom") { Spacer(Modifier.windowInsetsPadding(WindowInsets.navigationBars)) }
        }
       }
        TopBar(ui.users)
      }
    }
}

/** Logo left, the signed-in accounts right (avatar + server mark), over a fading band. */
@Composable
private fun TopBar(users: List<HeaderUser>) {
    Box(
        Modifier.fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color(0xE605070D), Color(0x9905070D), Color.Transparent)))
            .windowInsetsPadding(WindowInsets.statusBars)
            .height(64.dp)
            .padding(horizontal = 16.dp),
    ) {
        Image(painterResource(R.drawable.logo_mark), "LumenPlay", Modifier.align(Alignment.CenterStart).size(36.dp))
        Row(Modifier.align(Alignment.CenterEnd), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            users.forEach { u ->
                Box {
                    Avatar(u.server, u.server.kind, u.user, 38.dp)
                    Box(
                        Modifier.align(Alignment.BottomEnd).size(16.dp).background(Color(0xFF0A0C12), RoundedCornerShape(5.dp)),
                        contentAlignment = Alignment.Center,
                    ) { ServerMark(u.server.kind, size = 11.dp) }
                }
            }
        }
    }
}

@Composable
private fun Hero(t: MergedTitle, dims: Dims, onOpen: (MediaItem) -> Unit, onPlay: (MediaItem, Long) -> Unit, onTint: (Color) -> Unit) {
    val i = t.primary
    Column(Modifier.fillMaxWidth().press(0.99f) { onOpen(i) }.padding(horizontal = dims.gutter)) {
        // invisible art load: only to tint the ambient glow from the featured title (LumenTV)
        CardColors.get(i.key)?.let(onTint)
        Box(Modifier.size(1.dp)) {
            PhoneArt(i, i.backdrop ?: i.poster, 48.dp, 27.dp, Modifier.size(1.dp)) { bmp ->
                val c = dominantColor(bmp); CardColors.put(i.key, c); onTint(c)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Txt(i.server.kind.label().uppercase(), PT.Source)
            Format.chips(i.versions.firstOrNull()).forEach { PhoneChip(it) }
        }
        Txt(Format.cardTitle(i), if (dims.tablet) PT.HeroTitle.copy(fontSize = PT.H1.fontSize) else PT.HeroTitle, Modifier.padding(top = 6.dp), maxLines = 2)
        Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Txt(metaParts(i).joinToString("  ·  "), PT.HeroMeta, Modifier.weight(1f, fill = false))
            if (i.progress > 0f && !i.played) {
                ProgressBar(i.progress, 64.dp, Modifier.padding(start = 10.dp))
                Format.timeLeft(i)?.let { Txt(it, PT.HeroMeta.copy(color = LumenColors.Text2), Modifier.padding(start = 8.dp)) }
            }
        }
        if (dims.heroOverview) i.overview?.takeIf { it.isNotBlank() }?.let {
            Txt(it.replace('\n', ' '), PT.HeroMeta.copy(color = Color(0xD1AEB6C4)), Modifier.padding(top = 6.dp), maxLines = 2)
        }
        if (i.inLibrary) {
            val resume = i.resumePositionMs > 0 && !i.played
            Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PillBtn(
                    if (resume) "Resume" else "Play", primary = true, height = 46.dp,
                    leading = { GlyphIcon(Glyph.PLAY, LumenColors.OnLight, size = 16.dp) },
                    onClick = { onPlay(i, if (resume) com.ribin.lumenplay.ui.nav.Routes.POS_AUTO else 0L) },
                )
                PillBtn("Details", height = 46.dp, style = PT.Button.copy(color = Color(0xFFE6EAF2)), onClick = { onOpen(i) })
            }
        }
    }
}

@Composable
private fun RowHead(row: HomeRow, dims: Dims) {
    Row(Modifier.padding(start = dims.gutter, end = dims.gutter, top = 22.dp, bottom = 10.dp), verticalAlignment = Alignment.Bottom) {
        Txt(row.title, PT.RowHead)
        row.subtitle?.let { Txt(it, PT.RowSub, Modifier.padding(start = 8.dp)) }
    }
}

/** A native horizontal rail; flings settle on a card edge (`scroll-snap-type: x proximity`). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Rail(row: HomeRow, dims: Dims, onOpen: (MediaItem) -> Unit) {
    val state = rememberLazyListState()
    val land = row.style == CardStyle.LANDSCAPE
    Column {
        RowHead(row, dims)
        LazyRow(
            state = state,
            flingBehavior = rememberSnapFlingBehavior(state, SnapPosition.Start),
            contentPadding = PaddingValues(horizontal = dims.gutter),
            horizontalArrangement = Arrangement.spacedBy(dims.cardGap),
        ) {
            items(row.items, key = { it.key }) { t ->
                PhoneCard(t, row.style, if (land) dims.landW else dims.posterW, if (land) dims.landH else dims.posterH, onClick = { onOpen(t.primary) })
            }
        }
    }
}

/** A row still loading: heading + placeholder cards at the real size (a soft shimmer-free fill). */
@Composable
private fun SkeletonRail(row: HomeRow, dims: Dims) {
    val land = row.style == CardStyle.LANDSCAPE
    Column {
        RowHead(row, dims)
        Row(Modifier.padding(horizontal = dims.gutter), horizontalArrangement = Arrangement.spacedBy(dims.cardGap)) {
            repeat(if (land) 2 else 4) {
                Box(
                    Modifier.size(if (land) dims.landW else dims.posterW, if (land) dims.landH else dims.posterH)
                        .background(Color(0x0FFFFFFF), RoundedCornerShape(14.dp)).border(1.dp, Color(0x0DFFFFFF), RoundedCornerShape(14.dp)),
                )
            }
        }
    }
}
