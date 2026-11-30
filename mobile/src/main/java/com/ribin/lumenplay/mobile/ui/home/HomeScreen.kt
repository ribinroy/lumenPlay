package com.ribin.lumenplay.mobile.ui.home

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ribin.lumenplay.core.library.CardStyle
import com.ribin.lumenplay.core.library.HomeRow
import com.ribin.lumenplay.core.library.MergedTitle
import com.ribin.lumenplay.core.library.inLibrary
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.mobile.ui.Dims
import com.ribin.lumenplay.mobile.ui.components.ArtImage
import com.ribin.lumenplay.mobile.ui.components.ArtResolver
import com.ribin.lumenplay.mobile.ui.components.CardShape
import com.ribin.lumenplay.mobile.ui.components.LocalArt
import com.ribin.lumenplay.mobile.ui.components.Texts
import com.ribin.lumenplay.mobile.ui.components.TitleCard
import com.ribin.lumenplay.mobile.ui.rememberDims
import com.ribin.lumenplay.mobile.ui.theme.Lumen

/**
 * Home for touch (layout ideas from the web app's phone mode, styles/mobile/home.css):
 * one vertical page; a hero at the top for the first title of the first row (play / resume
 * right there); then every configured row as a native horizontal rail that snaps softly to
 * cards. Pull down to refresh.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    onOpen: (MediaItem) -> Unit,
    onPlay: (MediaItem) -> Unit,
    onAddServer: () -> Unit,
    vm: HomeViewModel = viewModel(),
) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val dims = rememberDims()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.refreshIfStale() }
    val resolver = remember(ui.sessions) { ArtResolver.of(ui.sessions) }
    val rows = ui.snapshot?.rows.orEmpty()
    val hero = rows.firstOrNull { it.key !in ui.pending && it.items.isNotEmpty() }?.items?.firstOrNull()

    CompositionLocalProvider(LocalArt provides resolver) {
        PullToRefreshBox(
            isRefreshing = ui.loading && ui.snapshot != null && ui.pending.isEmpty(),
            onRefresh = vm::refresh,
            modifier = Modifier.fillMaxSize().background(Lumen.Bg),
        ) {
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 24.dp),
            ) {
                item(key = "header") { Header(dims, onAddServer) }
                if (hero != null) item(key = "hero") { Hero(hero, dims, onOpen, onPlay) }
                if (ui.offline) item(key = "offline") {
                    Text(
                        "Can't reach your servers right now — showing what was loaded before.",
                        style = MaterialTheme.typography.bodySmall, color = Lumen.Muted,
                        modifier = Modifier.padding(horizontal = dims.gutter, vertical = 8.dp),
                    )
                }
                items(rows, key = { it.key }) { row ->
                    if (row.key in ui.pending) SkeletonRow(row, dims) else if (row.items.isNotEmpty()) Rail(row, dims, onOpen)
                }
                if (!ui.loading && rows.all { it.items.isEmpty() }) item(key = "empty") {
                    Text(
                        "Nothing to show yet. Pull down to try again.",
                        style = MaterialTheme.typography.bodyMedium, color = Lumen.Muted,
                        modifier = Modifier.padding(dims.gutter),
                    )
                }
                item(key = "nav-space") { Spacer(Modifier.windowInsetsPadding(WindowInsets.navigationBars)) }
            }
        }
    }
}

@Composable
private fun Header(dims: Dims, onAddServer: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars).padding(start = dims.gutter, end = 4.dp).height(56.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("LumenPlay", style = MaterialTheme.typography.titleLarge, color = Lumen.Text, modifier = Modifier.weight(1f))
        IconButton(onClick = onAddServer) { Icon(Icons.Filled.Add, contentDescription = "Add a server", tint = Lumen.Text2) }
    }
}

/** The first title of the first row: backdrop, title, meta, overview, Play / Resume + details. */
@Composable
private fun Hero(t: MergedTitle, dims: Dims, onOpen: (MediaItem) -> Unit, onPlay: (MediaItem) -> Unit) {
    val i = t.primary
    val h = if (dims.landscape && !dims.tablet) 150.dp else dims.heroH + 120.dp
    Box(
        Modifier.padding(horizontal = dims.gutter).fillMaxWidth().height(h).clip(CardShape).clickable { onOpen(i) },
    ) {
        ArtImage(i, i.backdrop ?: i.still ?: i.poster, 640.dp, 360.dp, Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.2f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.9f))))
        Column(Modifier.align(Alignment.BottomStart).padding(16.dp)) {
            Text(Texts.title(i), style = if (dims.tablet) MaterialTheme.typography.displaySmall else MaterialTheme.typography.headlineMedium, color = Lumen.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val meta = listOfNotNull(Texts.subtitle(i), Texts.left(i), i.server.kind.name.lowercase().replaceFirstChar { it.uppercase() }).joinToString(" · ")
            Text(meta, style = MaterialTheme.typography.bodySmall, color = Lumen.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (dims.heroH > 100.dp) i.overview?.takeIf { it.isNotBlank() }?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = Lumen.Muted, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
            }
            if (i.inLibrary) {
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = { onPlay(i) },
                    colors = ButtonDefaults.buttonColors(containerColor = Lumen.Text, contentColor = Lumen.OnLight),
                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp),
                ) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (i.resumePositionMs > 0 && !i.played) "Resume" else "Play", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

@Composable
private fun RowHead(row: HomeRow, dims: Dims) {
    Row(Modifier.padding(start = dims.gutter, end = dims.gutter, top = 18.dp, bottom = 8.dp), verticalAlignment = Alignment.Bottom) {
        Text(row.title, style = MaterialTheme.typography.titleMedium, color = Lumen.Text)
        row.subtitle?.let {
            Spacer(Modifier.width(8.dp))
            Text(it, style = MaterialTheme.typography.bodySmall, color = Lumen.Muted2, maxLines = 1)
        }
    }
}

/** A swipeable row of touch cards; flings settle on a card edge. */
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
                TitleCard(
                    t, row.style,
                    if (land) dims.landW else dims.posterW,
                    if (land) dims.landH else dims.posterH,
                    onClick = { onOpen(t.primary) },
                )
            }
        }
    }
}

/** A row still loading: its heading and a few placeholder cards at the real size. */
@Composable
private fun SkeletonRow(row: HomeRow, dims: Dims) {
    val land = row.style == CardStyle.LANDSCAPE
    Column {
        RowHead(row, dims)
        Row(Modifier.padding(horizontal = dims.gutter), horizontalArrangement = Arrangement.spacedBy(dims.cardGap)) {
            repeat(if (land) 2 else 4) {
                Box(Modifier.size(if (land) dims.landW else dims.posterW, if (land) dims.landH else dims.posterH).clip(CardShape).background(Lumen.Card))
            }
        }
    }
}
