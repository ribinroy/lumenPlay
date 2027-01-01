package com.ribin.lumenplay.ui.phone

import com.ribin.lumenplay.core.kids.KidsCopy
import com.ribin.lumenplay.core.library.Extra
import com.ribin.lumenplay.ui.components.LocalServerMarks
import com.ribin.lumenplay.ui.components.SkeletonCardRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.runtime.key
import com.ribin.lumenplay.ui.components.rememberNotice
import com.ribin.lumenplay.ui.components.LocalFavorites
import com.ribin.lumenplay.ui.components.MenuId
import com.ribin.lumenplay.ui.components.MenuPlace
import com.ribin.lumenplay.ui.components.WatchedBadge
import com.ribin.lumenplay.ui.details.ThemeMusicEffect
import com.ribin.lumenplay.ui.theme.LocalAppSettings
import com.ribin.lumenplay.core.library.HomeRowsBuilder
import com.ribin.lumenplay.core.prefs.CardArt
import com.ribin.lumenplay.LumenPlayApp
import com.ribin.lumenplay.cast.CastHub
import com.ribin.lumenplay.core.model.ServerKind
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import com.ribin.lumenplay.ui.delete.rememberDelete
import com.ribin.lumenplay.ui.details.DetailsDeletes
import com.ribin.lumenplay.ui.identify.rememberFixMatch
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import com.ribin.lumenplay.link.YoutubeTrailer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.ribin.lumenplay.core.library.CardStyle
import com.ribin.lumenplay.core.library.MergedTitle
import com.ribin.lumenplay.core.library.inLibrary
import com.ribin.lumenplay.core.library.label
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.requests.fromRequests
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.playback.PlayableFiles
import com.ribin.lumenplay.ui.details.EpisodeVersionSheet
import com.ribin.lumenplay.ui.details.episodeFiles
import com.ribin.lumenplay.ui.details.episodeSub
import com.ribin.lumenplay.ui.details.episodeVersionLabel
import com.ribin.lumenplay.ui.details.versionEpisode
import com.ribin.lumenplay.core.model.Person
import com.ribin.lumenplay.core.library.PersonPageBuilder
import com.ribin.lumenplay.core.library.PersonRef
import com.ribin.lumenplay.ui.components.ButtonIcon
import com.ribin.lumenplay.ui.components.Format
import com.ribin.lumenplay.ui.components.LocalArtwork
import com.ribin.lumenplay.ui.components.ProgressBar
import com.ribin.lumenplay.ui.components.ReadOnlyHint
import com.ribin.lumenplay.ui.components.ServerMark
import com.ribin.lumenplay.ui.components.TitleOrLogo
import com.ribin.lumenplay.ui.components.Txt
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.coerceAtMost
import com.ribin.lumenplay.ui.components.TrimmedIcon
import com.ribin.lumenplay.ui.components.drawIcon
import com.ribin.lumenplay.ui.details.DetailsUiState
import com.ribin.lumenplay.ui.details.DetailsViewModel
import com.ribin.lumenplay.ui.details.NO_EPISODES
import com.ribin.lumenplay.core.library.EpisodeCell
import com.ribin.lumenplay.core.library.MissingEpisode
import com.ribin.lumenplay.core.library.MissingEpisodes
import com.ribin.lumenplay.ui.nav.Routes
import com.ribin.lumenplay.ui.settings.Spinner
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenTokens
import com.ribin.lumenplay.ui.theme.LumenType
import com.ribin.lumenplay.core.watch.WatchTogether
import com.ribin.lumenplay.ui.together.TogetherRules
import com.ribin.lumenplay.ui.together.TogetherSheet
import com.ribin.lumenplay.ui.together.rememberTogether
import java.util.Locale

/**
 * Details on phones — the TV Details adapted to touch. Landscape: the TV layout (art on the
 * right fading into the left text column). Portrait: the art on top fading into the page, then
 * the same column: source line, the TV's upper-case title block, meta + tech chips, overview,
 * progress, TV buttons (Play / Resume · time left, Play from start, More), the
 * version chips, the episodes as TV cards and the cast faces. Logic: the TV's DetailsViewModel.
 */
@Composable
fun PhoneDetails(
    vm: DetailsViewModel,
    onBack: () -> Unit,
    onPlay: (MediaItem, Long) -> Unit,
    /** A "More like this" card: that title's Details on top of this one. */
    onOpen: (MergedTitle) -> Unit = {},
    /** A cast / crew face: that person's page. */
    onOpenPerson: (PersonRef) -> Unit = {},
) {
    val ui by vm.state.collectAsState()
    // Settings → Theme music: the title's (or its show's) theme while the page is up (as on the TV)
    ThemeMusicEffect(ui.item)
    val theme = (LocalContext.current.applicationContext as LumenPlayApp).graph.themeMusic
    @Suppress("NAME_SHADOWING")
    val onPlay: (MediaItem, Long) -> Unit = remember(onPlay, theme) { { m, pos -> theme.stopForPlayback(block = false); onPlay(m, pos) } }
    val display = LocalAppSettings.current.display
    // long-press on an episode card: the TV card menu (Resume / Play from start / watched / Delete)
    val menu = rememberPhoneCardMenu()
    // its "Choose version…"; the show page's version row stands for that episode then (else for Play's)
    var versionsFor by remember { mutableStateOf<MediaItem?>(null) }
    var versionKey by remember { mutableStateOf<String?>(null) }
    // a tap on an episode no server has: what is known about it
    var missingInfo by remember { mutableStateOf<MissingEpisode?>(null) }
    // … and on a "More like this" card: the grids' menu (movies play, every title opens)
    val similarMenu = rememberPhoneCardMenu()
    val favs = LocalFavorites.current
    var notice by rememberNotice()
    val dims = rememberDims()
    val item = ui.item
    val page = rememberBackdrop()
    // "⋯ More" → Identify… · Refresh metadata · Unmatch (on every server that has the title)
    val fix = rememberFixMatch()
    var moreOpen by remember { mutableStateOf(false) }
    val title = remember(ui.versions) { ui.versions.firstOrNull()?.let { MergedTitle(it, PlayableFiles.copies(ui.versions)) } }
    // … and Delete… (admins only): this title, or a show's shown season
    val del = rememberDelete()
    val season = remember(ui.episodes, item) { DetailsDeletes.season(item, ui.episodes) }
    val moreEntries = DetailsDeletes.moreEntries(title != null && fix.canFix(title), item?.takeIf { title != null && del.canDelete(title) }, season?.takeIf(del::canDelete))
    val more = if (moreEntries.isNotEmpty()) ({ moreOpen = true }) else null
    // Watch together (as the TV's DetailsScreen)
    val together = rememberTogether()
    val group by together.hub.state.collectAsState()
    val togetherCopy = remember(ui, group) { TogetherRules.target(ui, group) }
    var togetherOpen by remember { mutableStateOf(false) }
    val onTogether: (() -> Unit)? = togetherCopy?.let { copy ->
        {
            when {
                group.active -> together.hub.leave(WatchTogether.LEFT)
                group.groupsOn(copy.server.id).isEmpty() -> together.start(copy, TogetherRules.startAt(copy))
                else -> togetherOpen = true
            }
        }
    }
    // every copy was deleted: once the result sheet is closed, leave the page
    LaunchedEffect(ui.gone, del.step == null) { if (ui.gone && del.step == null) onBack() }
    Box(Modifier.fillMaxSize().background(LumenColors.Bg)) {
        CompositionLocalProvider(LocalScreenBackdrop provides page) {
            Box(Modifier.fillMaxSize().backdropSource(page)) {
                when {
                    item != null -> {
                        if (dims.landscape) Box(Modifier.fillMaxSize()) {
                            // TV layout: art right, fading left into the page
                            Box(Modifier.align(Alignment.TopEnd).fillMaxHeight().fillMaxWidth(0.62f)) {
                                if (display.backdrops) PhoneArt(item, item.backdrop ?: item.poster, 960.dp, 540.dp, Modifier.fillMaxSize())
                                Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to LumenColors.Bg, 0.45f to Color(0x8005070D), 1f to Color.Transparent)))
                                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.6f to Color.Transparent, 1f to LumenColors.Bg)))
                            }
                        }
                        val page = rememberLazyListState()
                        // the episode version row can come in late (a season opened by its tab is the first
                        // with several files): the page scrolls by its height, the tabs stay under the finger
                        val openedOn = remember { ui.seasonIndex }
                        val pageScope = rememberCoroutineScope()
                        val rowThere = remember { booleanArrayOf(false) }
                        LazyColumn(Modifier.fillMaxSize(), page, contentPadding = PaddingValues(bottom = 28.dp)) {
                            item(key = "top") {
                                if (dims.landscape) Column(Modifier.windowInsetsPadding(WindowInsets.statusBars).padding(top = 56.dp)) { Head(ui, item, dims) }
                                else Box {
                                    Box(Modifier.fillMaxWidth().height(dims.backdropH)) {
                                        if (display.backdrops) PhoneArt(item, item.backdrop ?: item.still ?: item.poster, 960.dp, 540.dp, Modifier.fillMaxSize())
                                        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color(0x8005070D), 0.25f to Color.Transparent, 0.6f to Color(0x6605070D), 1f to LumenColors.Bg)))
                                    }
                                    Box(Modifier.padding(top = dims.backdropH * 0.62f)) { Head(ui, item, dims) }
                                }
                            }
                            item(key = "actions") { Actions(ui, item, dims, onPlay, more, favs.state(title), onFavorite = { title?.let { t -> favs.toggle(t, favs.state(t) != true) { notice = it } } }, together = onTogether) }
                            if (ui.versions.size > 1) item(key = "versions") { Versions(ui, dims, vm::select) }
                            versionEpisode(ui, versionKey)?.let { e ->
                                item(key = "episode-versions") { VersionRow(episodeVersionLabel(ui, e), episodeFiles(ui, e), ui.episodePicks[e.key] ?: 0, dims, Modifier.onSizeChanged {
                                    if (!rowThere[0] && ui.seasonIndex != openedOn && ui.seasonIndex != ui.playSeasonIndex)
                                        pageScope.launch { page.scrollBy(it.height.toFloat()) } // (a scroll asked for while measuring is lost)
                                    rowThere[0] = true
                                }) { vm.chooseFile(e, it) } }
                            }
                            if (ui.episodes.isNotEmpty() || ui.missing.isNotEmpty() || ui.seasonTabs) item(key = "episodes") { Episodes(ui, item, dims, onPlay, vm::selectSeason, { missingInfo = it }) { e -> versionKey = e.key; menu.open(MergedTitle(e, PlayableFiles.copies(listOf(e) + ui.episodeFiles[e.key].orEmpty()))) } }
                            if (item.people.isNotEmpty()) item(key = "cast") { Cast(item.people, item, dims, onOpenPerson) }
                            if (ui.extras.isNotEmpty()) item(key = "extras") { ExtrasRow(ui.extras, dims) { onPlay(it.item, 0L) } }
                            // loaded after the rest; nothing found → no row (no empty header)
                            if (ui.similar.isNotEmpty()) item(key = "similar") { Similar(ui.similar, dims, onOpen) { t -> similarMenu.open(t) } }
                            item(key = "bottom") { Spacer(Modifier.windowInsetsPadding(WindowInsets.navigationBars)) }
                        }
                    }
                    ui.error -> Txt(if (ui.blocked) KidsCopy.BLOCKED else "Couldn't load this title", PT.Body, Modifier.align(Alignment.Center))
                    else -> Spinner(Modifier.align(Alignment.Center), size = 28.dp)
                }
            }
            // search · settings, top right (over the page, under its sheets)
            PhoneHeaderTabs()
            PhoneMoreSheet(moreOpen, { moreOpen = false }, moreEntries) { id ->
                moreOpen = false
                val t = title ?: return@PhoneMoreSheet
                when (id) {
                    MenuId.DELETE -> item?.let { del.start(it, ui.versions) }
                    MenuId.DELETE_SEASON -> season?.let { del.start(it) }
                    else -> id.matchAction?.let { fix.start(it, t) }
                }
            }
            PhoneFixMatch(fix)
            PhoneDelete(del)
            TogetherSheet(togetherOpen && togetherCopy != null, togetherCopy?.let { TogetherRules.detailsRows(together, group, it) }.orEmpty(), touch = true) { togetherOpen = false }
            PhoneNotice(notice)
            PhoneMissingInfo(missingInfo) { missingInfo = null }
            PhoneCardMenu(
                menu, MenuPlace.EPISODES, onPlay = { m, pos -> onPlay(ui.toPlay(m), pos) }, onOpen = {},
                versions = { ui.episodeFiles[it.key]?.size ?: 1 }, onVersions = { versionsFor = it }, deletes = ui::toPlay,
            )
            EpisodeVersionSheet(ui, versionsFor, touch = true, onClose = { versionsFor = null }, onChoose = vm::chooseFile)
            PhoneCardMenu(similarMenu, MenuPlace.GRID, onPlay = onPlay, onOpen = onOpen)
        }
    }
}

private val TitleShadow = Shadow(Color(0x73000000), Offset(0f, 4f), 30f)

/** Source line · the TV title block (upper case, sized by length) · meta + chips · overview · progress. */
@Composable
internal fun Head(ui: DetailsUiState, item: MediaItem, dims: Dims) {
    val kinds = ui.versions.map { it.server.kind }.distinct()
    Column(Modifier.padding(horizontal = dims.gutter).widthIn(max = 560.dp)) {
        // no server line above the title (TV DetailsScreen): the servers are marks after the meta line
        val (main, sub) = when (item.type) {
            MediaType.EPISODE -> (item.seriesTitle ?: item.title) to listOfNotNull(Format.episodeCode(item), item.title).joinToString(" · ") // evenly spaced: "S2 · E4 · TITLE" (web)
            else -> item.title.indexOf(": ").let { i -> if (i > 0) item.title.substring(0, i) to item.title.substring(i + 2) else item.title to null }
        }
        val upper = main.uppercase(Locale.getDefault())
        // the TV's length steps (50 / 42 / 34 / 28 sp), one step down on a phone held upright
        val (size, spacing) = when {
            upper.length <= 6 -> (if (dims.landscape) 50.sp else 44.sp) to 10.sp
            upper.length <= 10 -> (if (dims.landscape) 42.sp else 36.sp) to 5.sp
            upper.length <= 16 -> (if (dims.landscape) 34.sp else 30.sp) to 2.sp
            else -> (if (dims.landscape) 28.sp else 28.sp) to 0.sp
        }
        // the title's logo replaces the name once loaded (TV TitleBlock); the name's box keeps the layout
        TitleOrLogo(
            versions = remember(item, ui.versions) { listOf(item) + ui.versions.filter { it !== item } },
            name = main, maxWidth = (LocalConfiguration.current.screenWidthDp.dp - dims.gutter * 2).coerceAtMost(560.dp),
            lineHeight = with(LocalDensity.current) { size.toDp() },
        ) {
            Txt(upper, LumenType.style(size, FontWeight.ExtraBold, Color.White, letterSpacing = spacing, shadow = TitleShadow, lineHeight = size * 0.98f), maxLines = 3)
        }
        if (!sub.isNullOrBlank()) Txt(sub.uppercase(Locale.getDefault()), LumenType.style(14.sp, FontWeight.Bold, Color(0xFFF3E3CC), letterSpacing = 2.sp, shadow = TitleShadow), Modifier.padding(top = 8.dp))
        // meta · chips (TV Meta)
        val parts = buildList {
            item.year?.let { add(it.toString()) }
            Format.runtime(item.durationMs)?.let(::add)
            item.contentRating?.let(::add)
            Format.score(item)?.let(::add)
            item.genres.take(2).takeIf { it.isNotEmpty() }?.let { add(it.joinToString(", ")) }
        }
        val servers = (listOf(item.server.kind) + kinds).distinct()
        Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            val marks = LocalServerMarks.current && !item.fromRequests
            Txt(parts.joinToString("  ·  ") + if (parts.isNotEmpty() && marks) "  ·  " else "", PT.HeroMeta, Modifier.weight(1f, fill = false), maxLines = 2)
            if (marks) servers.forEachIndexed { i, k -> ServerMark(k, Modifier.padding(start = if (i > 0) 5.dp else 0.dp), size = 12.dp) }
        }
        if (ui.watchedOn.isNotEmpty()) WatchedOn(ui.watchedOn)
        val chips = Format.chips(item.versions.firstOrNull()).ifEmpty { listOfNotNull(item.versions.firstOrNull()?.resolution) }
        if (chips.isNotEmpty()) Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) { chips.forEach { PhoneChip(it) } }
        item.overview?.takeIf { it.isNotBlank() && !Format.summaryHidden(item, LocalAppSettings.current.display) }?.let {
            Txt(it.replace('\n', ' '), PT.Overview.copy(color = Color(0xE6D7DDE8)), Modifier.padding(top = 10.dp), maxLines = if (dims.landscape) 3 else 5)
        }
        val target = ui.playTarget
        if (target != null && HomeRowsBuilder.isInProgress(target)) {
            Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                ProgressBar(target.progress, 140.dp)
                Format.positionOf(target)?.let { Txt(it, PT.Small.copy(color = LumenColors.Muted), Modifier.padding(start = 10.dp)) }
            }
        }
    }
}

/** TV Actions: Play / Resume (· time left), Play from start, and "More" (Fix Match) when [more] is set. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Actions(
    ui: DetailsUiState, item: MediaItem, dims: Dims, onPlay: (MediaItem, Long) -> Unit, more: (() -> Unit)?,
    /** The title's ♡ (null = no button), and its toggle. */
    favorite: Boolean? = null, onFavorite: () -> Unit = {},
    /** Watch together (null = no button). */
    together: (() -> Unit)? = null,
) {
    // wraps onto a second line on a narrow phone instead of running off the edge
    FlowRow(
        Modifier.padding(horizontal = dims.gutter).padding(top = 18.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (!item.inLibrary) { ReadOnlyHint(Format.NOT_IN_LIBRARY, "On your Plex Watchlist"); return@FlowRow }
        val target = ui.playTarget ?: return@FlowRow
        val resumable = HomeRowsBuilder.isInProgress(target)
        val label = when {
            resumable -> "Resume"
            item.type == MediaType.SERIES && target.type == MediaType.EPISODE -> "Play ${Format.episodeCode(target) ?: ""}".trim()
            else -> "Play"
        }
        PillBtn(
            label, primary = true,
            leading = { TrimmedIcon(ButtonIcon.PLAY, TvScale.dp(14f)) { LumenColors.OnLight } },
        ) { onPlay(ui.toPlay(target), if (resumable) target.resumePositionMs else 0L) }
        if (resumable) {
            PillBtn("From start", leading = { Canvas(Modifier.size(TvScale.dp(13f))) { drawIcon(ButtonIcon.RESTART, LumenTokens.Colors.Button) } }) { onPlay(ui.toPlay(target), 0L) }
        }
        // the best trailer, icon only (as the TV's): the server's own in our player, else the
        // best YouTube one in the YouTube app (none if nothing can open it)
        val ctx = LocalContext.current
        val youtube = remember(ui.trailerId, ui.youtubeTrailerId) {
            if (ui.trailerId == null) ui.youtubeTrailerId?.let { YoutubeTrailer.intent(ctx, it) } else null
        }
        val playTrailer: (() -> Unit)? = ui.trailerId?.let { tid -> { onPlay(item.copy(id = tid, type = MediaType.OTHER), 0L) } }
            ?: youtube?.let { intent -> { YoutubeTrailer.open(ctx, intent); Unit } }
        if (playTrailer != null) {
            PillBtn("Trailer", iconOnly = true, leading = { Canvas(Modifier.size(TvScale.dp(13f))) { drawIcon(ButtonIcon.TRAILER, LumenTokens.Colors.Button) } }, onClick = playTrailer)
        }
        if (together != null) {
            PillBtn(WatchTogether.TITLE, leading = { Canvas(Modifier.size(TvScale.dp(13f))) { drawIcon(ButtonIcon.PEOPLE, LumenTokens.Colors.Button) } }, onClick = together)
        }
        if (favorite != null) {
            PillBtn(if (favorite) "Remove from favorites" else "Add to favorites", iconOnly = true, leading = { Canvas(Modifier.size(TvScale.dp(13f))) { drawIcon(if (favorite) ButtonIcon.HEART_ON else ButtonIcon.HEART, LumenTokens.Colors.Button) } }, onClick = onFavorite)
        }
        if (more != null) PillBtn("More", iconOnly = true, leading = { Canvas(Modifier.size(TvScale.dp(13f))) { drawIcon(ButtonIcon.MORE, LumenTokens.Colors.Button) } }, onClick = more)
        // Google Cast: only while a Cast device is on the network (connected: Play / Resume cast)
        val cast by CastHub.state.collectAsState()
        CastPill(cast)
    }
}

/** "VERSION · 2 AVAILABLE" — the TV's version chips at touch size. */
@Composable
private fun Versions(ui: DetailsUiState, dims: Dims, onSelect: (Int) -> Unit) =
    VersionRow("VERSION · ${ui.versions.size} AVAILABLE", ui.versions, ui.selected, dims, onSelect = onSelect)

/** One title's files ([PlayableFiles]); a single one is shown but not picked. */
@Composable
private fun VersionRow(heading: String, files: List<MediaItem>, selected: Int, dims: Dims, modifier: Modifier = Modifier, onSelect: (Int) -> Unit) {
    val labels = remember(files) { PlayableFiles.labels(files) }
    // the picked file is in sight when the row comes up (it may be the third or fourth chip)
    val chips = rememberLazyListState()
    val title = files.firstOrNull()?.key
    LaunchedEffect(title, files.size) {
        val seen = chips.layoutInfo.visibleItemsInfo.firstOrNull { it.index == selected }
        if (seen == null || seen.offset + seen.size > chips.layoutInfo.viewportEndOffset) chips.scrollToItem(selected.coerceAtLeast(0))
    }
    Column(modifier.padding(top = 22.dp)) {
        Txt(heading, PT.Label, Modifier.padding(start = dims.gutter))
        LazyRow(state = chips, contentPadding = PaddingValues(horizontal = dims.gutter, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            itemsIndexed(files, key = { _, v -> PlayableFiles.entryKey(v) }) { i, v ->
                val on = i == selected && files.size > 1
                val shape = RoundedCornerShape(12.dp)
                Row(
                    Modifier.press(0.97f, enabled = files.size > 1) { onSelect(i) }.height(TvScale.dp(40f))
                        .background(if (on) Color(0x1A8FB9FF) else Color(0x0DFFFFFF), shape)
                        .border(if (on) 1.5.dp else 1.dp, if (on) LumenColors.Accent.copy(alpha = 0.75f) else LumenColors.Border, shape)
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(TvScale.dp(22f)).background(Color(0x59000000), RoundedCornerShape(7.dp)), contentAlignment = Alignment.Center) { ServerMark(v.server.kind, size = 14.dp) }
                    Column(Modifier.padding(horizontal = 10.dp)) {
                        Txt(labels[i].title, LumenType.style(TvScale.sp(12f), FontWeight.Bold, Color.White))
                        Txt(labels[i].sub, PT.Small.copy(color = LumenColors.Muted))
                    }
                    if (on) Box(Modifier.size(18.dp).background(LumenColors.Accent, CircleShape), contentAlignment = Alignment.Center) {
                        Canvas(Modifier.size(10.dp)) { drawIcon(ButtonIcon.CHECK, LumenColors.OnLight) }
                    }
                }
            }
        }
    }
}

/**
 * The TV's episode row: landscape TV cards (episode title · S·E · runtime); tap plays. More than
 * one season: "EPISODES" over a sideways row of season chips (the TV's tabs); a tap shows that season.
 */
@Composable
private fun Episodes(ui: DetailsUiState, item: MediaItem, dims: Dims, onPlay: (MediaItem, Long) -> Unit, onSeason: (Int) -> Unit, onMissing: (MissingEpisode) -> Unit, onLongPress: (MediaItem) -> Unit) {
    val current = ui.playTarget?.takeIf { it.type == MediaType.EPISODE } ?: item
    Column(Modifier.padding(top = 18.dp)) {
        if (ui.seasonTabs) {
            Txt("EPISODES", PT.Label.copy(color = Color.White), Modifier.padding(start = dims.gutter))
            Row(
                Modifier.padding(top = 10.dp).horizontalScroll(rememberScrollState()).padding(horizontal = dims.gutter),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ui.seasons.forEachIndexed { i, tab -> FilterPill(tab.label, selected = i == ui.seasonIndex) { onSeason(i) } }
            }
        } else {
            Txt(listOfNotNull("Episodes", ui.seasonLabel).joinToString(" · ").uppercase(Locale.ROOT), PT.Label.copy(color = Color.White), Modifier.padding(start = dims.gutter))
        }
        val cells = remember(ui.episodes, ui.missing) { MissingEpisodes.row(ui.episodes, ui.missing) }
        if (!ui.episodesLoading && !ui.missingLoading && cells.isEmpty()) {
            Txt(NO_EPISODES, PT.HeroMeta, Modifier.padding(start = dims.gutter, top = 14.dp, bottom = 10.dp))
            return@Column
        }
        if (ui.episodesLoading || cells.isEmpty()) {
            SkeletonCardRow(4, dims.landW * 0.86f, dims.landH * 0.86f, 12.dp, Modifier.padding(start = dims.gutter, top = 10.dp, bottom = 10.dp))
            return@Column
        }
        // a new season = a new row, from its start (or the episode being looked at)
        key(ui.seasonIndex) {
        val start = cells.indexOfFirst { it.key == current.key }.coerceAtLeast(0)
        val state = rememberLazyListState(initialFirstVisibleItemIndex = start)
        LazyRow(state = state, contentPadding = PaddingValues(horizontal = dims.gutter, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(cells, key = { it.key }) { cell ->
                if (cell is EpisodeCell.Missing) {
                    PhoneMissingCard(cell.episode, dims.landW * 0.86f, dims.landH * 0.86f) { onMissing(cell.episode) }
                    return@items
                }
                val e = (cell as EpisodeCell.Real).item
                PhoneCard(
                    MergedTitle(e), CardStyle.LANDSCAPE, dims.landW * 0.86f, dims.landH * 0.86f,
                    onClick = { onPlay(ui.toPlay(e), if (HomeRowsBuilder.isInProgress(e)) Routes.POS_AUTO else 0L) },
                    selected = e.key == current.key, marquee = e.key == current.key,
                    label = e.title.ifBlank { Format.episodeCode(e) ?: "" },
                    subLabel = episodeSub(ui, e),
                    onLongPress = { onLongPress(e) },
                )
            }
        }
        }
    }
}

/** TV cast row: 46 dp faces (×1.25 here), name + role. */
@Composable
internal fun Cast(people: List<Person>, item: MediaItem, dims: Dims, onOpenPerson: (PersonRef) -> Unit) {
    val ctx = LocalContext.current
    val resolver = LocalArtwork.current
    val px = with(LocalDensity.current) { 144.dp.roundToPx() }
    Column(Modifier.padding(top = 16.dp)) {
        Txt("CAST & CREW", PT.Label.copy(color = Color.White), Modifier.padding(start = dims.gutter))
        LazyRow(contentPadding = PaddingValues(horizontal = dims.gutter, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(people.take(24), key = { "${it.name}|${it.role}|${it.kind}" }) { p ->
                // a person the server gave an id: a tap opens their page
                val ref = remember(p) { PersonPageBuilder.ref(p, item.server) }
                Column(Modifier.width(84.dp).press(0.95f, enabled = ref != null) { ref?.let(onOpenPerson) }, horizontalAlignment = Alignment.CenterHorizontally) {
                    val req = remember(p) { resolver.public(ctx, p.photoUrl, px) ?: p.photo?.let { resolver.coil(ctx, item.server, it, px, px) } }
                    Box(
                        Modifier.size(72.dp).clip(CircleShape).background(Brush.linearGradient(listOf(Color(0xFF2A3348), Color(0xFF161B26)))),
                        contentAlignment = Alignment.Center,
                    ) {
                        Txt(p.name.take(1).uppercase(Locale.getDefault()), LumenType.style(20.sp, FontWeight.ExtraBold, Color(0x99FFFFFF)))
                        if (req != null) AsyncImage(req, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
                        Box(Modifier.matchParentSize().border(1.dp, LumenColors.Border, CircleShape))
                    }
                    Txt(p.name, PT.CardTitle.copy(fontSize = 13.sp, textAlign = TextAlign.Center), Modifier.padding(top = 7.dp))
                    p.role?.let { Txt(it, PT.Small.copy(fontSize = 11.5.sp, textAlign = TextAlign.Center)) }
                }
            }
        }
    }
}

/** "Extras" (the TV's DetailsRows.Extras): the episodes' landscape cards; a tap plays one from the start. */
@Composable
private fun ExtrasRow(extras: List<Extra>, dims: Dims, onPlay: (Extra) -> Unit) {
    Column(Modifier.padding(top = 16.dp)) {
        Txt("EXTRAS", PT.Label.copy(color = Color.White), Modifier.padding(start = dims.gutter))
        LazyRow(contentPadding = PaddingValues(horizontal = dims.gutter, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(extras, key = { it.key }) { e ->
                PhoneCard(
                    MergedTitle(e.item), CardStyle.LANDSCAPE, dims.landW * 0.86f, dims.landH * 0.86f,
                    onClick = { onPlay(e) }, label = e.title, subLabel = e.line, showBadge = false,
                )
            }
        }
    }
}

/**
 * The TV's "More like this" row: Home's phone poster cards (landscape with Display → Card
 * artwork), merged across servers; tap opens the title, long-press the card menu.
 */
@Composable
private fun Similar(titles: List<MergedTitle>, dims: Dims, onOpen: (MergedTitle) -> Unit, onLongPress: (MergedTitle) -> Unit) {
    val land = LocalAppSettings.current.display.cardArt == CardArt.LANDSCAPE
    val style = if (land) CardStyle.LANDSCAPE else CardStyle.PORTRAIT
    Column(Modifier.padding(top = 16.dp)) {
        Txt("MORE LIKE THIS", PT.Label.copy(color = Color.White), Modifier.padding(start = dims.gutter))
        LazyRow(contentPadding = PaddingValues(horizontal = dims.gutter, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(dims.cardGap)) {
            items(titles, key = { it.key }) { t ->
                PhoneCard(
                    t, style, if (land) dims.landW else dims.posterW, if (land) dims.landH else dims.posterH,
                    onClick = { onOpen(t) },
                    onLongPress = { onLongPress(t) },
                )
            }
        }
    }
}

/** "✓ Watched on Plex · Jellyfin" under the meta line (the TV's WatchedOnLine). */
@Composable
private fun WatchedOn(kinds: List<ServerKind>) {
    Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        WatchedBadge(watched = true, unwatched = null, size = 15.dp)
        val st = PT.Small.copy(color = LumenColors.Muted)
        // one server: just "Watched" (where is evident)
        if (!LocalServerMarks.current) Txt("Watched", st, Modifier.padding(start = 7.dp))
        else {
            Txt("Watched on", st, Modifier.padding(start = 7.dp))
            kinds.forEachIndexed { i, k ->
                if (i > 0) Txt("·", st, Modifier.padding(start = 6.dp))
                ServerMark(k, Modifier.padding(start = 6.dp, end = 4.dp), size = 12.dp)
                Txt(k.label(), st)
            }
        }
    }
}
