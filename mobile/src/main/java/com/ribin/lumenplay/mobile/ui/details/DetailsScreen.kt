package com.ribin.lumenplay.mobile.ui.details

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ribin.lumenplay.core.library.inLibrary
import com.ribin.lumenplay.core.library.label
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.mobile.ui.Dims
import com.ribin.lumenplay.mobile.ui.components.ArtImage
import com.ribin.lumenplay.mobile.ui.components.ArtResolver
import com.ribin.lumenplay.mobile.ui.components.CardShape
import com.ribin.lumenplay.mobile.ui.components.LocalArt
import com.ribin.lumenplay.mobile.ui.components.ProgressBar
import com.ribin.lumenplay.mobile.ui.components.Texts
import com.ribin.lumenplay.mobile.ui.rememberDims
import com.ribin.lumenplay.mobile.ui.theme.Lumen

/**
 * Details for touch: backdrop at the top (under the status bar) fading into the page, then
 * title, meta, Play / Resume, overview; shows add a season picker and the season's episodes as
 * full-width touch rows. Tablets and landscape phones put the poster beside the text.
 */
@Composable
fun DetailsScreen(
    onBack: () -> Unit,
    onPlay: (MediaItem, Long) -> Unit,
    onOpenVersion: (MediaItem) -> Unit,
    vm: DetailsViewModel = viewModel(),
) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val dims = rememberDims()
    val resolver = remember(ui.sessions) { ArtResolver.of(ui.sessions) }
    CompositionLocalProvider(LocalArt provides resolver) {
        Box(Modifier.fillMaxSize().background(Lumen.Bg)) {
            val item = ui.item
            when {
                item != null -> Content(ui, item, dims, onPlay, onOpenVersion, vm::selectSeason)
                ui.error != null -> Column(Modifier.align(Alignment.Center).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(ui.error!!, style = MaterialTheme.typography.bodyMedium, color = Lumen.Muted)
                    Spacer(Modifier.height(12.dp))
                    OutlinedButton(onClick = vm::load) { Text("Try again") }
                }
                else -> CircularProgressIndicator(Modifier.align(Alignment.Center), color = Lumen.Accent)
            }
            IconButton(
                onClick = onBack,
                modifier = Modifier.windowInsetsPadding(WindowInsets.statusBars).padding(8.dp).clip(CircleShape).background(Color(0x66000000)),
            ) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Lumen.Text) }
        }
    }
}

@Composable
private fun Content(
    ui: DetailsUi,
    item: MediaItem,
    dims: Dims,
    onPlay: (MediaItem, Long) -> Unit,
    onOpenVersion: (MediaItem) -> Unit,
    onSeason: (MediaItem) -> Unit,
) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item(key = "backdrop") {
            Box(Modifier.fillMaxWidth().height(dims.backdropH)) {
                ArtImage(item, item.backdrop ?: item.still ?: item.poster, 960.dp, 540.dp, Modifier.fillMaxSize())
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.35f to Color.Transparent, 1f to Lumen.Bg)))
            }
        }
        item(key = "head") {
            Row(Modifier.padding(horizontal = dims.gutter).padding(top = 4.dp)) {
                if (dims.sideBySide && item.poster != null) {
                    ArtImage(item, item.poster, dims.posterW, dims.posterH, Modifier.size(dims.posterW, dims.posterH).clip(CardShape))
                    Spacer(Modifier.width(16.dp))
                }
                Column(Modifier.weight(1f)) { Head(ui, item, onPlay, onOpenVersion) }
            }
        }
        if (ui.seasons.size > 1) item(key = "seasons") {
            LazyRow(
                contentPadding = PaddingValues(horizontal = dims.gutter),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(top = 20.dp),
            ) {
                items(ui.seasons, key = { it.id }) { s ->
                    FilterChip(
                        selected = s.id == ui.season?.id,
                        onClick = { onSeason(s) },
                        label = { Text(s.title, style = MaterialTheme.typography.labelMedium) },
                        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Lumen.Accent, selectedLabelColor = Lumen.OnLight),
                    )
                }
            }
        }
        if (ui.episodes.isNotEmpty()) {
            item(key = "ep-head") {
                Text(
                    ui.season?.title ?: item.seasonNumber?.let { "Season $it" } ?: "Episodes",
                    style = MaterialTheme.typography.titleMedium, color = Lumen.Text,
                    modifier = Modifier.padding(start = dims.gutter, top = 20.dp, bottom = 8.dp),
                )
            }
            items(ui.episodes, key = { "ep:" + it.key }) { ep -> EpisodeRow(ep, dims, current = ep.key == item.key) { onPlay(ep, -1L) } }
        } else if (ui.loadingEpisodes) item(key = "ep-loading") {
            CircularProgressIndicator(Modifier.padding(dims.gutter).size(24.dp), color = Lumen.Accent, strokeWidth = 2.dp)
        }
        item(key = "nav-space") { Spacer(Modifier.windowInsetsPadding(WindowInsets.navigationBars)) }
    }
}

@Composable
private fun Head(ui: DetailsUi, item: MediaItem, onPlay: (MediaItem, Long) -> Unit, onOpenVersion: (MediaItem) -> Unit) {
    Text(Texts.title(item), style = MaterialTheme.typography.displaySmall, color = Lumen.Text)
    val meta = listOfNotNull(
        Texts.subtitle(item),
        item.contentRating,
        item.durationMs?.takeIf { item.type != MediaType.SERIES }?.let(Texts::duration),
        item.genres.take(2).joinToString(", ").ifBlank { null },
    ).joinToString(" · ")
    if (meta.isNotBlank()) Text(meta, style = MaterialTheme.typography.bodySmall, color = Lumen.Muted, modifier = Modifier.padding(top = 4.dp))

    val target = ui.playTarget
    if (target != null && target.inLibrary) {
        val resume = target.resumePositionMs > 0 && !target.played
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Button(
                onClick = { onPlay(target, if (resume) target.resumePositionMs else 0L) },
                colors = ButtonDefaults.buttonColors(containerColor = Lumen.Text, contentColor = Lumen.OnLight),
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Icon(Icons.Filled.PlayArrow, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                val label = when {
                    target !== item && target.type == MediaType.EPISODE ->
                        "${if (resume) "Resume" else "Play"} S${target.seasonNumber ?: "?"} E${target.episodeNumber ?: "?"}"
                    resume -> "Resume"
                    else -> "Play"
                }
                Text(label, style = MaterialTheme.typography.labelLarge)
            }
            if (resume) {
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = { onPlay(target, 0L) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("From the start") }
            }
        }
        if (resume) {
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                ProgressBar(target.progress, Modifier.width(120.dp))
                Texts.left(target)?.let { Text("  $it", style = MaterialTheme.typography.labelSmall, color = Lumen.Muted) }
            }
        }
    }

    // the same title on other servers (Home's merge): open that copy
    if (ui.versions.size > 1) {
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ui.versions.forEach { v ->
                FilterChip(
                    selected = v.key == item.key,
                    onClick = { if (v.key != item.key) onOpenVersion(v) },
                    label = { Text(v.server.kind.label(), style = MaterialTheme.typography.labelMedium) },
                    leadingIcon = { Box(Modifier.size(8.dp).clip(CircleShape).background(Lumen.of(v.server.kind))) },
                )
            }
        }
    }

    item.overview?.takeIf { it.isNotBlank() }?.let {
        Text(it, style = MaterialTheme.typography.bodyMedium, color = Lumen.Text2, modifier = Modifier.padding(top = 14.dp))
    }
    val cast = item.people.take(6).joinToString(", ") { it.name }
    if (cast.isNotBlank()) Text("With $cast", style = MaterialTheme.typography.bodySmall, color = Lumen.Muted, modifier = Modifier.padding(top = 10.dp))
}

/** A full-width episode row (thumbnail + text): the whole row is the touch target. */
@Composable
private fun EpisodeRow(ep: MediaItem, dims: Dims, current: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(enabled = ep.inLibrary, onClick = onClick)
            .background(if (current) Lumen.Card else Color.Transparent)
            .padding(horizontal = dims.gutter, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val w = if (dims.tablet) 200.dp else 140.dp
        Box(Modifier.size(w, w * 9 / 16).clip(CardShape)) {
            ArtImage(ep, ep.still ?: ep.backdrop ?: ep.poster, w, w * 9 / 16, Modifier.fillMaxSize())
            if (ep.progress > 0f && !ep.played) ProgressBar(ep.progress, Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(6.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                listOfNotNull(ep.episodeNumber?.let { "$it." }, ep.title).joinToString(" "),
                style = MaterialTheme.typography.titleSmall, color = Lumen.Text, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            val meta = listOfNotNull(ep.durationMs?.let(Texts::duration), if (ep.played) "Watched" else Texts.left(ep)).joinToString(" · ")
            if (meta.isNotBlank()) Text(meta, style = MaterialTheme.typography.labelSmall, color = Lumen.Muted)
            ep.overview?.takeIf { it.isNotBlank() && dims.tablet }?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = Lumen.Muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
