package com.ribin.lumenplay.ui.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.ribin.lumenplay.core.library.inLibrary
import com.ribin.lumenplay.core.library.label
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Person
import com.ribin.lumenplay.ui.components.Format
import com.ribin.lumenplay.ui.components.LocalArtwork
import com.ribin.lumenplay.ui.components.ServerMark
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.details.DetailsViewModel
import com.ribin.lumenplay.ui.nav.Routes
import com.ribin.lumenplay.ui.settings.MarkTile
import com.ribin.lumenplay.ui.settings.Spinner
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType
import androidx.compose.ui.text.font.FontWeight

/**
 * Details on phones (web phone mode, styles/mobile/details.css): the backdrop fills the top and
 * fades into the page; source line ("PLEX also on ◬ Jellyfin"), the big title, meta, tech chips,
 * overview, progress, a full-width Resume (white) and Play from start (glass), the versions as
 * cards, cast & crew, and a show's episodes. Logic: the TV's DetailsViewModel.
 */
@Composable
fun PhoneDetails(vm: DetailsViewModel, onBack: () -> Unit, onPlay: (MediaItem, Long) -> Unit) {
    val ui by vm.state.collectAsState()
    val dims = rememberDims()
    val item = ui.item
    val page = rememberBackdrop()
    Box(Modifier.fillMaxSize().background(LumenColors.Bg)) {
      androidx.compose.runtime.CompositionLocalProvider(LocalScreenBackdrop provides page) {
       Box(Modifier.fillMaxSize().backdropSource(page)) {
        when {
            item != null -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 28.dp)) {
                // the text block starts over the backdrop's faded lower part
                item(key = "top") {
                    Box {
                        Backdrop(item, dims)
                        Box(Modifier.padding(top = dims.backdropH * 0.6f)) { Head(ui.versions.map { it.server.kind }.distinct(), item, dims) }
                    }
                }
                item(key = "actions") { Actions(ui.playTarget, item, dims, onPlay) }
                if (ui.versions.size > 1) item(key = "versions") {
                    Versions(ui.versions, ui.selected, dims, vm::select)
                }
                if (item.people.isNotEmpty()) item(key = "cast") { Cast(item.people, item, dims) }
                if (ui.episodes.isNotEmpty()) {
                    item(key = "ep-head") {
                        Txt((ui.seasonLabel ?: "Episodes").uppercase(), PT.Label, Modifier.padding(start = dims.gutter, top = 26.dp, bottom = 6.dp))
                    }
                    items(ui.episodes, key = { "ep:" + it.key }) { ep -> Episode(ep, dims, current = ep.key == item.key) { onPlay(ep, Routes.POS_AUTO) } }
                }
                item(key = "bottom") { Spacer(Modifier.windowInsetsPadding(WindowInsets.navigationBars)) }
            }
            ui.error -> Txt("Couldn't load this title.", PT.Body, Modifier.align(Alignment.Center))
            else -> Spinner(Modifier.align(Alignment.Center), size = 28.dp)
        }
       }
        CircleBtn(Modifier.windowInsetsPadding(WindowInsets.statusBars).padding(start = 12.dp, top = 8.dp), onClick = onBack) {
            GlyphIcon(Glyph.BACK, LumenColors.Text, size = 22.dp)
        }
      }
    }
}

@Composable
private fun Backdrop(item: MediaItem, dims: Dims) {
    Box(Modifier.fillMaxWidth().height(dims.backdropH)) {
        PhoneArt(item, item.backdrop ?: item.still ?: item.poster, 960.dp, 540.dp, Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color(0x6605070D), 0.3f to Color.Transparent, 0.62f to Color(0x8005070D), 1f to LumenColors.Bg)))
    }
}

@Composable
private fun Head(kinds: List<com.ribin.lumenplay.core.model.ServerKind>, item: MediaItem, dims: Dims) {
    Column(Modifier.padding(horizontal = dims.gutter).widthIn(max = 720.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Txt(item.server.kind.label().uppercase(), PT.Source)
            kinds.firstOrNull { it != item.server.kind }?.let { other ->
                Txt("also on", PT.HeroMeta.copy(fontSize = 14.sp), Modifier.padding(start = 12.dp))
                ServerMark(other, Modifier.padding(start = 6.dp), size = 14.dp)
                Txt(other.label(), PT.HeroMeta.copy(fontSize = 14.sp), Modifier.padding(start = 4.dp))
            }
        }
        Txt(
            if (item.type == MediaType.EPISODE) item.seriesTitle ?: item.title else item.title,
            PT.H1.copy(fontSize = if (dims.tablet) 44.sp else 32.sp, lineHeight = if (dims.tablet) 52.sp else 38.sp),
            Modifier.padding(top = 4.dp), maxLines = 3,
        )
        Txt(metaParts(item).joinToString("  ·  "), PT.HeroMeta.copy(fontSize = 15.sp), Modifier.padding(top = 8.dp), maxLines = 2)
        val chips = Format.chips(item.versions.firstOrNull())
        if (chips.isNotEmpty()) Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) { chips.forEach { PhoneChip(it) } }
        item.overview?.takeIf { it.isNotBlank() }?.let {
            Txt(it.replace('\n', ' '), LumenType.style(15.sp, FontWeight.Medium, LumenColors.Text2, lineHeight = 22.sp), Modifier.padding(top = 12.dp), maxLines = 6)
        }
    }
}

@Composable
private fun Actions(target: MediaItem?, item: MediaItem, dims: Dims, onPlay: (MediaItem, Long) -> Unit) {
    if (target == null || !target.inLibrary) return
    val resume = target.resumePositionMs > 0 && !target.played
    Column(Modifier.padding(horizontal = dims.gutter).padding(top = 20.dp).widthIn(max = 720.dp)) {
        if (resume) Row(Modifier.padding(bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f).height(5.dp).background(Color(0x29FFFFFF), RoundedCornerShape(3.dp))) {
                Box(Modifier.fillMaxWidth(target.progress).height(5.dp).background(LumenColors.ProgressBrush, RoundedCornerShape(3.dp)))
            }
            Format.positionOf(target)?.let { Txt(it, PT.HeroMeta.copy(color = LumenColors.Text2), Modifier.padding(start = 12.dp)) }
        }
        val episode = target !== item && target.type == MediaType.EPISODE
        val label = buildString {
            append(if (resume) "Resume" else "Play")
            if (episode) append(" ${Format.episodeCode(target) ?: ""}".trimEnd())
        }
        val left: (@Composable () -> Unit)? = if (resume) {
            { Txt("· ${Format.timeLeft(target) ?: ""}", PT.Button.copy(color = Color(0xFF6B7280), fontWeight = FontWeight.SemiBold)) }
        } else null
        PillBtn(
            label, Modifier.fillMaxWidth(), primary = true, height = 56.dp,
            leading = { GlyphIcon(Glyph.PLAY, LumenColors.OnLight, size = 18.dp) },
            trailing = left,
            onClick = { onPlay(target, if (resume) target.resumePositionMs else 0L) },
        )
        if (resume) PillBtn(
            "Play from start", Modifier.fillMaxWidth().padding(top = 12.dp), height = 56.dp, style = PT.Button.copy(color = Color(0xFFE6EAF2)),
            leading = { GlyphIcon(Glyph.REPLAY, Color(0xFFE6EAF2), size = 20.dp) },
            onClick = { onPlay(target, 0L) },
        )
    }
}

/** "VERSION · 2 AVAILABLE" — one glass card per copy (quality · server · container · size). */
@Composable
private fun Versions(versions: List<MediaItem>, selected: Int, dims: Dims, onSelect: (Int) -> Unit) {
    Column(Modifier.padding(top = 26.dp)) {
        Txt("VERSION · ${versions.size} AVAILABLE", PT.Label, Modifier.padding(start = dims.gutter, bottom = 10.dp))
        LazyRow(contentPadding = PaddingValues(horizontal = dims.gutter), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            itemsIndexed(versions, key = { _, v -> v.key }) { i, v ->
                val on = i == selected
                val shape = RoundedCornerShape(18.dp)
                Row(
                    Modifier.press(0.97f) { onSelect(i) }.width(264.dp).heightIn(min = 64.dp)
                        .background(if (on) Color(0x1A8FB9FF) else Color(0x0AFFFFFF), shape)
                        .border(2.dp, if (on) LumenColors.Accent.copy(alpha = 0.6f) else Color(0x14FFFFFF), shape)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MarkTile(v.server.kind, size = 36.dp)
                    Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                        val ver = v.versions.firstOrNull()
                        Txt(Format.versionTitle(ver), PT.Button.copy(color = LumenColors.Text))
                        Txt(listOfNotNull(v.server.kind.label(), ver?.container?.uppercase(), Format.size(ver?.sizeBytes)).joinToString(" · "), PT.Small)
                    }
                    if (on) Box(Modifier.size(24.dp).background(LumenColors.Accent, CircleShape), contentAlignment = Alignment.Center) {
                        GlyphIcon(Glyph.CHECK, LumenColors.OnLight, size = 14.dp, stroke = 2.6.dp)
                    }
                }
            }
        }
    }
}

@Composable
private fun Cast(people: List<Person>, item: MediaItem, dims: Dims) {
    val ctx = LocalContext.current
    val resolver = LocalArtwork.current
    val px = with(LocalDensity.current) { 132.dp.roundToPx() }
    Column(Modifier.padding(top = 18.dp)) {
        Txt("CAST & CREW", PT.Label, Modifier.padding(start = dims.gutter, top = 8.dp, bottom = 12.dp))
        LazyRow(contentPadding = PaddingValues(horizontal = dims.gutter), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            items(people.take(20), key = { it.name + (it.role ?: "") }) { p ->
                Column(Modifier.width(80.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    val req = remember(p) { p.photo?.let { resolver.coil(ctx, item.server, it, px, px) } ?: resolver.public(ctx, p.photoUrl, px) }
                    Box(Modifier.size(66.dp).clip(CircleShape).background(Brush.linearGradient(listOf(Color(0xFF2A3350), Color(0xFF151A24)))), contentAlignment = Alignment.Center) {
                        Txt(p.name.take(1).uppercase(), PT.PaneTitle.copy(color = LumenColors.Muted))
                        if (req != null) AsyncImage(req, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    }
                    Txt(p.name, PT.CardTitle.copy(fontSize = 13.sp, textAlign = TextAlign.Center), Modifier.padding(top = 8.dp))
                    p.role?.let { Txt(it, PT.Small.copy(fontSize = 12.sp, textAlign = TextAlign.Center)) }
                }
            }
        }
    }
}

/** A full-width episode row: 16:9 still with progress, number + title, runtime / left. */
@Composable
private fun Episode(ep: MediaItem, dims: Dims, current: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().press(0.98f, enabled = ep.inLibrary, onClick = onClick)
            .background(if (current) Color(0x0DFFFFFF) else Color.Transparent)
            .padding(horizontal = dims.gutter, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val w = if (dims.tablet) 220.dp else 148.dp
        val shape = RoundedCornerShape(12.dp)
        Box(Modifier.size(w, w * 9 / 16).clip(shape)) {
            PhoneArt(ep, ep.still ?: ep.backdrop ?: ep.poster, w, w * 9 / 16, Modifier.fillMaxSize())
            if (ep.progress > 0f && !ep.played) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(4.dp).background(Color(0x40FFFFFF))) {
                Box(Modifier.fillMaxWidth(ep.progress).height(4.dp).background(Color.White))
            }
            Box(Modifier.fillMaxSize().border(1.dp, Color(0x12FFFFFF), shape))
        }
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            Txt(listOfNotNull(ep.episodeNumber?.let { "$it." }, ep.title).joinToString(" "), PT.Button.copy(color = LumenColors.Text, fontSize = 15.sp), maxLines = 2)
            val meta = listOfNotNull(Format.runtime(ep.durationMs), if (ep.played) "Watched" else Format.timeLeft(ep)).joinToString(" · ")
            if (meta.isNotBlank()) Txt(meta, PT.Small, Modifier.padding(top = 2.dp))
            if (dims.tablet) ep.overview?.takeIf { it.isNotBlank() }?.let { Txt(it, PT.Body, Modifier.padding(top = 4.dp), maxLines = 2) }
        }
    }
}
