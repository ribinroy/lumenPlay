package com.ribin.lumenplay.ui.details

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.ribin.lumenplay.ui.music.LocalMusicUi
import com.ribin.lumenplay.core.library.HomeRowsBuilder
import com.ribin.lumenplay.core.library.CardStyle
import com.ribin.lumenplay.core.library.Extra
import com.ribin.lumenplay.core.library.MergedTitle
import com.ribin.lumenplay.core.library.PersonPageBuilder
import com.ribin.lumenplay.core.library.PersonRef
import com.ribin.lumenplay.core.library.label
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Person
import com.ribin.lumenplay.core.prefs.CardArt
import com.ribin.lumenplay.ui.components.Format
import com.ribin.lumenplay.core.library.EpisodeCell
import com.ribin.lumenplay.core.playback.PlayableFiles
import com.ribin.lumenplay.core.library.MissingEpisode
import com.ribin.lumenplay.core.library.MissingEpisodes
import com.ribin.lumenplay.ui.components.LocalArtwork
import com.ribin.lumenplay.ui.components.LocalNavSound
import com.ribin.lumenplay.ui.components.PosterCard
import com.ribin.lumenplay.ui.components.SelectKeyState
import com.ribin.lumenplay.ui.components.SkeletonCardRow
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.components.VersionChip
import com.ribin.lumenplay.ui.components.cardHeight
import com.ribin.lumenplay.ui.components.cardScale
import com.ribin.lumenplay.ui.nav.Routes
import com.ribin.lumenplay.ui.theme.Grid
import com.ribin.lumenplay.ui.theme.LocalAppSettings
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType
import com.ribin.lumenplay.ui.theme.Motion
import java.util.Locale

@Composable
internal fun Versions(ui: DetailsUiState, vm: DetailsViewModel, modifier: Modifier) {
    Column(modifier) {
        Txt("Version · ${ui.versions.size} available".uppercase(Locale.ROOT), LumenType.Label)
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val labels = remember(ui.versions) { PlayableFiles.labels(ui.versions) }
            ui.versions.forEachIndexed { i, v ->
                VersionChip(v.server.kind, labels[i].title, labels[i].sub, selected = i == ui.selected) { vm.select(i) }
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Txt(text.uppercase(Locale.ROOT), LumenType.Label.copy(color = Color.White), modifier.padding(start = Grid.EdgeX))
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun Episodes(
    ui: DetailsUiState,
    onPlay: (MediaItem, Long) -> Unit,
    onLongPress: (MediaItem) -> Unit,
    /** The card the menu was opened on, and the requester that brings focus back to it. */
    menuFromKey: String?,
    menuReturn: FocusRequester,
    /** A season tab picked (more than one season). */
    onSeason: (Int) -> Unit,
    /** OK (or held OK) on an episode no server has: what is known about it. */
    onMissing: (MissingEpisode) -> Unit,
    /** An episode card got focus (its key): the version row follows. */
    onFocused: (String) -> Unit,
    modifier: Modifier,
) {
    // open the row at the episode being looked at / played next
    val current = ui.playTarget?.takeIf { it.type == MediaType.EPISODE } ?: ui.item
    val epH = episodeH()
    Column(modifier) {
        if (ui.seasonTabs) {
            // more than one season: "EPISODES" then the seasons as tabs (they switch the row)
            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionLabel("Episodes", Modifier.padding(bottom = 8.dp))
                SeasonTabsRow(ui.seasons, ui.seasonIndex, onSeason, Modifier.padding(start = 8.dp))
            }
        } else {
            SectionLabel(listOfNotNull("Episodes", ui.seasonLabel).joinToString(" · "))
        }
        val cells = remember(ui.episodes, ui.missing) { MissingEpisodes.row(ui.episodes, ui.missing) }
        if (!ui.episodesLoading && !ui.missingLoading && cells.isEmpty()) {
            Txt(NO_EPISODES, LumenType.Meta, Modifier.padding(start = Grid.EdgeX, top = 14.dp, bottom = 10.dp))
            return@Column
        }
        if (ui.episodesLoading || cells.isEmpty()) {
            // a season switched to, still loading
            SkeletonCardRow(7, epH * (16f / 9f), epH, 18.dp, Modifier.padding(start = Grid.EdgeX, top = if (ui.seasonTabs) 12.dp else 20.dp, bottom = 10.dp))
            return@Column
        }
        // a new season = a new row (scrolled to its own start / to the episode being looked at)
        key(ui.seasonIndex) {
        val start = cells.indexOfFirst { it.key == current?.key }.coerceAtLeast(0)
        val listState = rememberLazyListState(initialFirstVisibleItemIndex = start)
        val currentReq = remember { FocusRequester() }
        val music = LocalMusicUi.current?.bar // (the focus coming back from the mini player goes to the very card)
        LazyRow(
            // entering the row (Down from the buttons) lands on the episode being looked at,
            // not on whichever card happens to sit under the Play button
            Modifier
                .fillMaxWidth()
                .focusProperties { enter = { if (music?.returning != true && current != null && ui.episodes.any { it.key == current.key }) currentReq else FocusRequester.Default } }
                .focusGroup(),
            state = listState,
            // roomier than the other rows: a focused card scales up 1.1× and the 12 dp felt cramped
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            contentPadding = PaddingValues(start = Grid.EdgeX, end = Grid.EdgeX, top = if (ui.seasonTabs) 12.dp else 20.dp, bottom = 10.dp),
        ) {
            items(cells, key = { it.key }) { cell ->
                if (cell is EpisodeCell.Missing) {
                    val open = { onMissing(cell.episode) }
                    MissingEpisodeCard(cell.episode, epH, if (cell.key == menuFromKey) Modifier.focusRequester(menuReturn) else Modifier, open)
                    return@items
                }
                val e = (cell as EpisodeCell.Real).item
                PosterCard(
                    item = e, style = CardStyle.LANDSCAPE, height = epH, showBadge = false,
                    watchedOn = ui.episodeWatchedOn[e.key].orEmpty(),
                    modifier = (if (e.key == current?.key) Modifier.focusRequester(currentReq) else Modifier)
                        .then(if (e.key == menuFromKey) Modifier.focusRequester(menuReturn) else Modifier),
                    label = e.title.ifBlank { Format.episodeCode(e) ?: "" },
                    subLabel = episodeSub(ui, e),
                    onFocused = { onFocused(e.key) },
                    // an episode tile is an implicit "play": Settings → Resume decides (may ask)
                    onClick = { onPlay(ui.toPlay(e), if (HomeRowsBuilder.isInProgress(e)) Routes.POS_AUTO else 0L) },
                    // hold OK: the card menu (Resume / Play / Play from start / Mark as watched)
                    onLongPress = { onLongPress(e) },
                )
            }
        }
        }
    }
}

@Composable
internal fun Cast(
    item: MediaItem,
    people: List<Person>,
    /** The tile opened last (back on this page: focus returns to it) and its requester. */
    returnKey: String?,
    returnReq: FocusRequester,
    onOpen: (Person, PersonRef) -> Unit,
    modifier: Modifier,
) {
    Column(modifier) {
        SectionLabel("Cast & Crew")
        LazyRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(start = Grid.EdgeX, end = Grid.EdgeX, top = 10.dp, bottom = 6.dp),
        ) {
            items(people, key = ::castKey) { p ->
                // a person the server gave an id: OK opens their page
                val ref = remember(p) { PersonPageBuilder.ref(p, item.server) }
                PersonTile(
                    item, p,
                    if (castKey(p) == returnKey) Modifier.focusRequester(returnReq) else Modifier,
                    onOpen = ref?.let { r -> { onOpen(p, r) } },
                )
            }
        }
    }
}

/**
 * "Extras": behind the scenes, deleted scenes, interviews, … as the episodes' landscape cards (name,
 * then kind and length). OK plays one from the start, like a trailer: nothing is reported or remembered.
 */
@Composable
internal fun Extras(
    extras: List<Extra>,
    /** The card played last (back on this page: focus returns to it) and its requester. */
    returnKey: String?,
    returnReq: FocusRequester,
    onPlay: (Extra) -> Unit,
    modifier: Modifier,
) {
    Column(modifier) {
        SectionLabel("Extras")
        LazyRow(
            Modifier.fillMaxWidth().focusGroup(),
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            contentPadding = PaddingValues(start = Grid.EdgeX, end = Grid.EdgeX, top = 20.dp, bottom = 10.dp),
        ) {
            items(extras, key = { it.key }) { e ->
                PosterCard(
                    item = e.item, style = CardStyle.LANDSCAPE, height = episodeH(), showBadge = false,
                    modifier = if (e.key == returnKey) Modifier.focusRequester(returnReq) else Modifier,
                    label = e.title, subLabel = e.line,
                    onClick = { onPlay(e) },
                )
            }
        }
    }
}

/**
 * "More like this": the servers' similar titles as Home's poster cards (portrait, or landscape
 * with Settings → Display → Card artwork), merged across servers (stacked source marks). OK
 * opens the title's Details; hold OK opens the card menu.
 */
@Composable
internal fun Similar(
    titles: List<MergedTitle>,
    /** The card opened last (back on this page: focus returns to it) and its requester. */
    returnKey: String?,
    returnReq: FocusRequester,
    /** The card the menu was opened on, and the requester that brings focus back to it. */
    menuFromKey: String?,
    menuReturn: FocusRequester,
    onOpen: (MergedTitle) -> Unit,
    onLongPress: (MergedTitle) -> Unit,
    modifier: Modifier,
) {
    val style = if (LocalAppSettings.current.display.cardArt == CardArt.LANDSCAPE) CardStyle.LANDSCAPE else CardStyle.PORTRAIT
    val h = cardHeight(style, cardScale())
    Column(modifier) {
        SectionLabel("More like this")
        LazyRow(
            Modifier.fillMaxWidth().focusGroup(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            // room above / below for the focused card's 1.1× zoom
            contentPadding = PaddingValues(start = Grid.EdgeX, end = Grid.EdgeX, top = 14.dp, bottom = 16.dp),
        ) {
            items(titles, key = { it.key }) { t ->
                PosterCard(
                    item = t.primary, style = style, height = h,
                    alsoOn = t.alsoOnKinds, watchedOn = t.watchedOn,
                    modifier = (if (t.key == returnKey) Modifier.focusRequester(returnReq) else Modifier)
                        .then(if (t.key == menuFromKey) Modifier.focusRequester(menuReturn) else Modifier),
                    onClick = { onOpen(t) },
                    onLongPress = { onLongPress(t) },
                )
            }
        }
    }
}

/** A cast face: a circle (web `.face`: 128 px). */
internal val FaceSize = 64.dp

/** Cast tile: 64 dp round face, name + role; focus zooms the face 1.1× with the white rim. */
@Composable
internal fun PersonTile(item: MediaItem, p: Person, modifier: Modifier = Modifier, onOpen: (() -> Unit)? = null) {
    val keys = remember { SelectKeyState() }
    val ctx = LocalContext.current
    val resolver = LocalArtwork.current
    val sound = LocalNavSound.current
    var focused by remember { mutableStateOf(false) }
    val zoom by animateFloatAsState(if (focused) 1.1f else 1f, Motion.springFocus(), label = "face")
    val rim by animateFloatAsState(if (focused) 1f else 0f, tween(Motion.T_FAST), label = "faceRim")
    val request = remember(p) {
        resolver.public(ctx, p.photoUrl, 160) ?: p.photo?.let { resolver.coil(ctx, item.server, it, 160, 160) }
    }
    val shape = CircleShape
    Column(
        modifier.width(80.dp).onFocusChanged { val f = it.isFocused; if (f && !focused) sound.play(); focused = f }
            .then(if (onOpen != null) Modifier.onKeyEvent { keys.handle(it.nativeKeyEvent, onOpen) } else Modifier)
            .focusable(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(FaceSize).graphicsLayer { scaleX = zoom; scaleY = zoom }.clip(shape)
                .background(Brush.linearGradient(listOf(Color(0xFF2A3348), Color(0xFF161B26)))),
            contentAlignment = Alignment.Center,
        ) {
            Txt(p.name.take(1).uppercase(Locale.getDefault()), LumenType.style(20.sp, FontWeight.ExtraBold, Color(0x99FFFFFF)))
            if (request != null) AsyncImage(request, null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
            Box(Modifier.matchParentSize().border(1.dp, LumenColors.Border, shape))
            if (rim > 0.001f) Box(Modifier.matchParentSize().graphicsLayer { alpha = rim }.border(1.5.dp, LumenColors.Rim, shape))
        }
        Txt(p.name, LumenType.style(9.5.sp, FontWeight.Bold, Color.White, ).copy(textAlign = TextAlign.Center), Modifier.padding(top = 6.dp).fillMaxWidth())
        p.role?.let { Txt(it, LumenType.style(8.5.sp, FontWeight.Medium, LumenColors.Muted2).copy(textAlign = TextAlign.Center), Modifier.fillMaxWidth()) }
    }
    Spacer(Modifier.height(0.dp))
}

/** A cast / crew entry's key in the row (and for focus return). */
internal fun castKey(p: Person): String = "${p.name}|${p.role}|${p.kind}"
