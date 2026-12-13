package com.ribin.lumenplay.ui.details

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import com.ribin.lumenplay.link.YoutubeTrailer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.Coil
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.ribin.lumenplay.LumenPlayApp
import com.ribin.lumenplay.core.library.HomeRowsBuilder
import com.ribin.lumenplay.core.library.CardStyle
import com.ribin.lumenplay.core.library.MergedTitle
import com.ribin.lumenplay.core.library.PersonPageBuilder
import com.ribin.lumenplay.core.library.PersonRef
import com.ribin.lumenplay.core.library.inLibrary
import com.ribin.lumenplay.core.library.label
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Person
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.prefs.CardArt
import com.ribin.lumenplay.ui.components.ButtonIcon
import com.ribin.lumenplay.ui.components.CardMenu
import com.ribin.lumenplay.ui.components.CardMenuRules
import com.ribin.lumenplay.ui.components.Dot
import com.ribin.lumenplay.ui.components.Format
import com.ribin.lumenplay.ui.components.HeaderLogo
import com.ribin.lumenplay.ui.components.HeaderTabs
import com.ribin.lumenplay.ui.components.LocalArtwork
import com.ribin.lumenplay.ui.components.LocalFavorites
import com.ribin.lumenplay.ui.components.LocalNavSound
import com.ribin.lumenplay.ui.components.LocalServerMarks
import com.ribin.lumenplay.ui.components.LumenButton
import com.ribin.lumenplay.ui.components.MenuId
import com.ribin.lumenplay.ui.components.MenuPlace
import com.ribin.lumenplay.ui.components.NavInput
import com.ribin.lumenplay.ui.components.Notice
import com.ribin.lumenplay.ui.components.PosterCard
import com.ribin.lumenplay.ui.components.ProgressBar
import com.ribin.lumenplay.ui.components.ReadOnlyHint
import com.ribin.lumenplay.ui.components.SelectKeyState
import com.ribin.lumenplay.ui.components.ServerMark
import com.ribin.lumenplay.ui.components.SkeletonBlock
import com.ribin.lumenplay.ui.components.SkeletonCardRow
import com.ribin.lumenplay.ui.components.SkeletonCircle
import com.ribin.lumenplay.ui.components.SkeletonFade
import com.ribin.lumenplay.ui.components.SkeletonLine
import com.ribin.lumenplay.ui.components.TechChip
import com.ribin.lumenplay.ui.components.TitleOrLogo
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.components.VersionChip
import com.ribin.lumenplay.ui.components.WatchedBadge
import com.ribin.lumenplay.ui.components.cardHeight
import com.ribin.lumenplay.ui.components.cardScale
import com.ribin.lumenplay.ui.components.menuOptions
import com.ribin.lumenplay.ui.components.rememberNotice
import com.ribin.lumenplay.ui.components.requestWhenAttached
import com.ribin.lumenplay.ui.components.skeletonVisible
import com.ribin.lumenplay.ui.delete.DeleteSheets
import com.ribin.lumenplay.ui.delete.rememberDelete
import com.ribin.lumenplay.ui.identify.FixMatchSheets
import com.ribin.lumenplay.ui.identify.rememberFixMatch
import com.ribin.lumenplay.ui.nav.Routes
import com.ribin.lumenplay.ui.theme.Grid
import com.ribin.lumenplay.ui.theme.LocalAppSettings
import com.ribin.lumenplay.ui.theme.LocalLightweight
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType
import com.ribin.lumenplay.ui.theme.Motion
import java.util.Locale
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.ribin.lumenplay.core.net.runSuspendCatching

/**
 * Details (mock/details.png): full-bleed backdrop with left + bottom scrims, source line
 * ("PLEX · also on Jellyfin"), the title set large, meta + tech chips, overview, progress,
 * actions (Resume · Play from start · Trailer), the version picker
 * when the title is on several servers, and an episodes / cast row. Play actions open the
 * Player route with the chosen version + position.
 *
 * Entry motion (§7): backdrop fades in 230 ms while scaling 1.04 → 1.0; the text column
 * follows 40 ms later with a 16 dp slide-up + fade. The primary button has focus at once.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DetailsScreen(
    vm: DetailsViewModel,
    onPlay: (MediaItem, Long) -> Unit,
    /** A "More like this" card: that title's Details, on top of this page (Back returns here). */
    onOpen: (MergedTitle) -> Unit = {},
    /** A cast / crew tile: that person's page (Back returns here, on the tile). */
    onOpenPerson: (PersonRef) -> Unit = {},
) {
    val ui by vm.state.collectAsState()
    val item = ui.item
    // Settings → Theme music: the title's (or its show's) theme, quietly, while this page is up
    ThemeMusicEffect(item)
    val theme = (LocalContext.current.applicationContext as LumenPlayApp).graph.themeMusic
    val play: (MediaItem, Long) -> Unit = remember(onPlay, theme) { { m, pos -> theme.stopForPlayback(block = false); onPlay(m, pos) } }
    val light = LocalLightweight.current
    val display = LocalAppSettings.current.display
    val primaryFocus = remember { FocusRequester() }
    var pageHasFocus by remember { mutableStateOf(false) }
    // episode card long press → card menu; focus returns to [menuReturn] (on that card) after
    var menuFor by remember { mutableStateOf<MediaItem?>(null) }
    var menuFromKey by remember { mutableStateOf<String?>(null) }
    val menuReturn = remember { FocusRequester() }
    var notice by rememberNotice()
    val favs = LocalFavorites.current
    val onEpisodeLongPress = remember { { e: MediaItem -> menuFromKey = e.key; menuFor = e } }
    // "More like this": a card opens that title's Details; back here, focus returns to that card
    // (saved with the page, like its scroll position); hold OK → the grids' card menu
    var similarReturnKey by rememberSaveable { mutableStateOf<String?>(null) }
    val similarReturn = remember { FocusRequester() }
    var similarMenu by remember { mutableStateOf<MergedTitle?>(null) }
    // Identify… / Delete… picked on a similar card: focus returns to that card, not to "More"
    var sheetFromCard by remember { mutableStateOf(false) }
    val onSimilarOpen: (MergedTitle) -> Unit = remember(onOpen) { { t -> similarReturnKey = t.key; onOpen(t) } }
    // a cast tile opens the person's page; back here, focus returns to that tile
    var castReturnKey by rememberSaveable { mutableStateOf<String?>(null) }
    val castReturn = remember { FocusRequester() }
    val onCastOpen: (Person, PersonRef) -> Unit = remember(onOpenPerson) { { p, ref -> castReturnKey = castKey(p); onOpenPerson(ref) } }
    val onSimilarLongPress = remember { { t: MergedTitle -> menuFromKey = t.key; similarMenu = t } }
    // "⋯ More" → Identify… · Refresh metadata · Unmatch (on every server that has the title)
    val fix = rememberFixMatch()
    var moreOpen by remember { mutableStateOf(false) }
    val moreFocus = remember { FocusRequester() }
    val title = remember(ui.versions) { ui.versions.firstOrNull()?.let { MergedTitle(it, ui.versions) } }
    val canFix = title != null && fix.canFix(title)
    // "⋯ More" → Delete… (admins only): this title, or a show's shown season; episode cards: that episode
    val del = rememberDelete()
    val season = remember(ui.episodes, item) { DetailsDeletes.season(item, ui.episodes) }
    val moreEntries = DetailsDeletes.moreEntries(canFix, item?.takeIf { title != null && del.canDelete(title) }, season?.takeIf(del::canDelete))

    val backdropIn = remember { Animatable(0f) }
    val crossfading = remember { mutableStateOf(false) }
    val textIn = remember { Animatable(0f) }
    LaunchedEffect(Unit) { backdropIn.animateTo(1f, tween(if (light) 150 else 230, easing = Motion.EaseOut)) }
    LaunchedEffect(Unit) { delay(40); textIn.animateTo(1f, tween(if (light) 150 else 260, easing = Motion.EaseOut)) }

    Box(Modifier.fillMaxSize()) {
        // The stage (backdrop + both full-screen scrims) is cached as ONE texture once the
        // entry animation has settled: the stick's GPU otherwise re-blended the 1080p
        // backdrop and two full-screen gradients on every focus-animation frame (~18 ms).
        Box(
            Modifier.fillMaxSize().graphicsLayer {
                // (not while a version switch cross-fades two backdrops: the cached texture would
                // be re-rendered every frame — one extra full-screen pass on the stick's GPU)
                compositingStrategy = if (backdropIn.value >= 1f && !crossfading.value) CompositingStrategy.Offscreen else CompositingStrategy.Auto
            },
        ) {
            // Settings → Display → Backdrops (off = the plain dark stage under the same scrims)
            if (display.backdrops) Backdrop(item, crossfading, Modifier.fillMaxSize().graphicsLayer {
                alpha = backdropIn.value
                val s = 1.04f - 0.04f * backdropIn.value
                scaleX = s; scaleY = s
                // one bitmap: per-draw alpha is pixel-identical and skips a full-screen offscreen layer
                compositingStrategy = CompositingStrategy.ModulateAlpha
            })
            // scrims (gradients only — no hard bands): left for the text, bottom for the rows
            Box(Modifier.fillMaxSize().background(ScrimLeft))
            Box(Modifier.fillMaxSize().background(ScrimBottom))
        }

        val scroll = rememberScrollState()
        // Scrolled down to the rows (episodes, cast, more like this): a dark veil fades in over
        // the backdrop (under the logo) with the scroll, so the art stops fighting the rows' text. Drawn outside
        // the cached stage and only once scrolled (read in the draw phase: no recomposition).
        Box(Modifier.fillMaxSize().drawBehind {
            val a = (scroll.value / VeilRamp.toPx()).coerceIn(0f, 1f)
            if (a > 0f) drawRect(RowsVeil, alpha = a)
        })
        HeaderLogo()
        // search · settings, left of the status cluster: Up from the buttons; Down returns to Play
        HeaderTabs(downTo = primaryFocus)

        // nothing known yet (opened by link, not from a card): the page's skeleton, fading
        // out in place once the title arrives
        SkeletonFade(visible = skeletonVisible(ui.loading, item != null)) { HeroSkeleton() }
        if (item == null) {
            if (ui.error) Txt("Couldn't load this title", LumenType.Meta, Modifier.align(Alignment.Center))
            return@Box
        }

        val pageScope = rememberCoroutineScope()
        var topJob by remember { mutableStateOf<Job?>(null) }
        // The page scrolls only when the focused element would be cut off (Compose's TV
        // default pivots every focus move to 30 % of the height, which scrolled the title
        // under the header on open). Rows inside keep the platform default.
        val rowsSpec = LocalBringIntoViewSpec.current
        val density = LocalDensity.current
        val onlyIfNeeded = remember(density) { with(density) { onlyIfNeeded(top = 76.dp.toPx(), bottom = 24.dp.toPx()) } }
        CompositionLocalProvider(LocalBringIntoViewSpec provides onlyIfNeeded) {
        Column(
            Modifier
                .fillMaxSize()
                .onFocusChanged { pageHasFocus = it.hasFocus }
                .graphicsLayer {
                    // never invisible: the text / skeletons are there from the first frame (a slow
                    // first frame on the stick otherwise showed a bare backdrop, or an empty page
                    // for a title with no art), then settle to full over the entry
                    alpha = 0.4f + 0.6f * textIn.value
                    translationY = (1f - textIn.value) * 16.dp.toPx()
                    // scrolled: the text slides under a fade below the logo (never into it)
                    compositingStrategy = if (scroll.value > 0) CompositingStrategy.Offscreen else CompositingStrategy.Auto
                }
                .drawWithCache {
                    val fade = Brush.verticalGradient(0f to Color.Transparent, 1f to Color.Black, startY = 52.dp.toPx(), endY = 76.dp.toPx())
                    val h = 76.dp.toPx()
                    onDrawWithContent {
                        drawContent()
                        if (scroll.value > 0) drawRect(fade, size = Size(size.width, h), blendMode = BlendMode.DstIn)
                    }
                }
                .verticalScroll(scroll)
                .padding(top = 66.dp, bottom = 24.dp),
        ) { CompositionLocalProvider(LocalBringIntoViewSpec provides rowsSpec) { ProvideSwitch(ui.switchSeq, ui.switchDir) {
            Column(Modifier.padding(start = Grid.EdgeX).widthIn(max = 480.dp)) {
                // no server line above the title (the title / logo gets the room): the servers are
                // marks at the end of the meta line
                TitleBlock(item, ui.versions)
                Meta(item, serverKinds(ui), Modifier.padding(top = 12.dp))
                if (ui.watchedOn.isNotEmpty()) WatchedOnLine(ui.watchedOn, Modifier.padding(top = 7.dp))
                item.overview?.trim()?.takeIf { it.isNotEmpty() && !Format.summaryHidden(item, display) }?.let { ov ->
                    Swap(ov, line = 3, Modifier.padding(top = 8.dp)) {
                        Txt(it, LumenType.style(12.sp, FontWeight.Medium, Color(0xDBD6DCE6), lineHeight = 18.6.sp),
                            Modifier.widthIn(max = 450.dp), maxLines = 3)
                    }
                }
                val target = ui.playTarget
                if (target != null && HomeRowsBuilder.isInProgress(target)) {
                    Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        ProgressBar(target.progress, 180.dp) // animates its fill to the new copy's position
                        Format.positionOf(target)?.let { pos ->
                            Swap(pos, line = 4, Modifier.padding(start = 10.dp)) { Txt(it, LumenType.style(11.sp, FontWeight.SemiBold, LumenColors.Muted)) }
                        }
                    }
                }
            }
            // a show's buttons wait for its episodes: skeleton pills hold their place
            if (ui.playTarget == null && ui.loading) ButtonsSkeleton(Modifier.padding(start = Grid.EdgeX, top = 19.dp))
            // back on the buttons: the page returns to its top (the title in full), not just "far enough"
            else Actions(ui, primaryFocus, play, Modifier.padding(start = Grid.EdgeX, top = 19.dp)
                .onFocusChanged {
                    // (focus left the buttons — Down right after reaching them: stop, so the next
                    // focus's own bring-into-view isn't held off by this scroll's priority)
                    if (!it.hasFocus) { topJob?.cancel(); topJob = null }
                    else if (scroll.value > 0 && topJob?.isActive != true) topJob = pageScope.launch { scrollToTop(scroll) }
                }, more = if (moreEntries.isNotEmpty()) ({ moreOpen = true }) else null, moreFocus = moreFocus,
                favorite = favs.state(title), onFavorite = { title?.let { t -> favs.toggle(t, favs.state(t) != true) { notice = it } } })
            if (ui.versions.size > 1) Versions(ui, vm, Modifier.padding(start = Grid.EdgeX, top = 20.dp))
            if (ui.episodes.isNotEmpty() || ui.seasonTabs) Episodes(ui, play, onEpisodeLongPress, menuFromKey, menuReturn, vm::selectSeason, Modifier.padding(top = 18.dp))
            else if (ui.loading && item.type.hasEpisodes()) EpisodesSkeleton(Modifier.padding(top = 18.dp))
            val cast = item.people.take(16)
            if (cast.isNotEmpty()) Cast(item, cast, castReturnKey, castReturn, onCastOpen, Modifier.padding(top = 16.dp))
            else if (ui.loading) CastSkeleton(Modifier.padding(top = 16.dp))
            // loaded after the rest of the page; nothing found → no row at all (no empty header)
            if (ui.similar.isNotEmpty()) Similar(ui.similar, similarReturnKey, similarReturn, menuFromKey, menuReturn, onSimilarOpen, onSimilarLongPress, Modifier.padding(top = 14.dp))
        } } }
        }

        Notice(notice)

        // long press on an episode card: the card menu (no "Details": this is the page)
        menuFor?.let { e ->
            val canWrite = Routes.serverKey(e.server) in ui.writable
            val options = menuOptions(CardMenuRules.entries(e, MenuPlace.EPISODES, canWrite, canDelete = del.canDelete(e))) { id ->
                menuFor = null
                when (id) {
                    MenuId.RESUME -> play(e, e.resumePositionMs)
                    MenuId.PLAY, MenuId.START -> play(e, 0L)
                    MenuId.WATCHED, MenuId.UNWATCHED ->
                        vm.setWatched(e, id == MenuId.WATCHED) { notice = CardMenuRules.WRITE_FAILED }
                    MenuId.DELETE -> del.start(e)
                    MenuId.DETAILS, MenuId.OPEN, MenuId.IDENTIFY, MenuId.REFRESH, MenuId.UNMATCH, MenuId.DELETE_SEASON,
                    MenuId.FAVORITE, MenuId.UNFAVORITE -> Unit
                }
            }
            CardMenu(remember(e) { MergedTitle(e) }, options, onDismiss = { menuFor = null })
        }

        // long press on a "More like this" card: the grids' card menu (movies play, shows open)
        similarMenu?.let { t ->
            val s = t.primary
            val canWrite = Routes.serverKey(s.server) in ui.writable
            val options = menuOptions(CardMenuRules.entries(s, MenuPlace.GRID, canWrite, canFix = fix.canFix(t), canDelete = del.canDelete(t), favorite = favs.state(t))) { id ->
                similarMenu = null
                when (id) {
                    MenuId.RESUME -> play(s, s.resumePositionMs)
                    MenuId.PLAY, MenuId.START -> play(s, 0L)
                    MenuId.DETAILS, MenuId.OPEN -> onSimilarOpen(t)
                    MenuId.WATCHED, MenuId.UNWATCHED ->
                        vm.setWatched(s, id == MenuId.WATCHED) { notice = CardMenuRules.WRITE_FAILED }
                    MenuId.IDENTIFY, MenuId.REFRESH, MenuId.UNMATCH -> id.matchAction?.let { sheetFromCard = true; fix.start(it, t) }
                    MenuId.FAVORITE, MenuId.UNFAVORITE -> favs.toggle(t, id == MenuId.FAVORITE) { notice = it }
                    MenuId.DELETE, MenuId.DELETE_SEASON -> { sheetFromCard = true; del.start(t) }
                }
            }
            CardMenu(t, options, onDismiss = { similarMenu = null })
        }

        if (moreOpen && title != null) {
            val options = menuOptions(moreEntries) { id ->
                moreOpen = false
                when (id) {
                    MenuId.DELETE -> item?.let { del.start(it, ui.versions) }
                    MenuId.DELETE_SEASON -> season?.let { del.start(it) }
                    else -> id.matchAction?.let { fix.start(it, title) }
                }
            }
            CardMenu(title, options, onDismiss = { moreOpen = false })
        }
        FixMatchSheets(fix)
        DeleteSheets(del)
    }
    BackHandler(enabled = menuFor != null) { menuFor = null }
    BackHandler(enabled = moreOpen) { moreOpen = false }
    BackHandler(enabled = similarMenu != null) { similarMenu = null }
    // the More menu / Fix Match sheets closed: focus goes back to the More button
    val fixOpen = moreOpen || fix.step != null || del.step != null
    // every copy of this title was deleted: once the result sheet is closed, leave the page
    val back = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    LaunchedEffect(ui.gone, del.step == null) { if (ui.gone && del.step == null) back?.onBackPressed() }
    var fixWasOpen by remember { mutableStateOf(false) }
    LaunchedEffect(fixOpen) {
        if (fixOpen) { fixWasOpen = true; return@LaunchedEffect }
        if (!fixWasOpen) return@LaunchedEffect
        fixWasOpen = false
        // (opened from a similar card's menu: back to that card, if it is still in the row)
        if (sheetFromCard) { sheetFromCard = false; if (menuReturn.requestWhenAttached()) return@LaunchedEffect }
        moreFocus.requestWhenAttached()
    }
    // the menu closed: focus goes back to the episode / similar card it was opened on
    var menuWasOpen by remember { mutableStateOf(false) }
    val cardMenuOpen = menuFor != null || similarMenu != null
    LaunchedEffect(cardMenuOpen) {
        if (cardMenuOpen) { menuWasOpen = true; return@LaunchedEffect }
        if (!menuWasOpen) return@LaunchedEffect
        menuWasOpen = false
        menuReturn.requestWhenAttached()
    }
    // primary action focused immediately (no wait for the entry animation)
    // (a show's button appears only once its episodes are known: focus it then, unless the
    // user has already moved somewhere on the page)
    val openedAt = remember { SystemClock.uptimeMillis() }
    LaunchedEffect(item != null, ui.playTarget != null) {
        if (item == null || ui.playTarget == null) return@LaunchedEffect
        // back from a "More like this" title: its card again (the page and row kept their scroll)
        val back = similarReturnKey
        if (back != null && ui.similar.any { it.key == back } && similarReturn.requestWhenAttached(frames = 20)) return@LaunchedEffect
        // back from a person's page: their tile again
        val castBack = castReturnKey
        if (castBack != null && item.people.any { castKey(it) == castBack } && castReturn.requestWhenAttached(frames = 20)) return@LaunchedEffect
        // the user already moved on this page: leave their focus alone
        if (NavInput.lastUserMoveAt > openedAt) return@LaunchedEffect
        primaryFocus.requestWhenAttached(until = { pageHasFocus })
    }
}

private fun MediaType.hasEpisodes() = this == MediaType.SERIES || this == MediaType.EPISODE || this == MediaType.SEASON

/** Hero column (source · title · meta · overview · buttons) at the real column's place. */
@Composable
private fun HeroSkeleton() {
    Column(Modifier.padding(start = Grid.EdgeX, top = 66.dp)) {
        SkeletonLine(46.dp, 7.dp, 14.dp)
        SkeletonLine(330.dp, 34.dp, 44.dp, Modifier.padding(top = 10.dp))
        SkeletonLine(230.dp, 9.dp, 18.dp, Modifier.padding(top = 12.dp))
        Column(Modifier.padding(top = 8.dp)) {
            SkeletonLine(440.dp, 8.dp, 18.6.dp)
            SkeletonLine(420.dp, 8.dp, 18.6.dp)
            SkeletonLine(280.dp, 8.dp, 18.6.dp)
        }
        ButtonsSkeleton(Modifier.padding(top = 19.dp))
        Box(Modifier.padding(top = 16.dp).offset(x = -Grid.EdgeX)) { CastSkeleton(Modifier) }
    }
}

/** Primary + secondary action pills (LumenButton: 38 dp tall, 10 dp radius). */
@Composable
private fun ButtonsSkeleton(modifier: Modifier) {
    Row(modifier) {
        SkeletonBlock(Modifier.width(118.dp).height(38.dp), radius = 10.dp)
        Spacer(Modifier.width(22.dp))
        SkeletonBlock(Modifier.width(150.dp).height(38.dp), radius = 10.dp)
    }
}

/**
 * Episode tiles: 80 dp tall at card size L (72 in the mock, ~10 % bigger like every card),
 * scaled with Settings → Display → Card size.
 */
private val EPISODE_H = 80.dp
@Composable
private fun episodeH() = EPISODE_H * cardScale()

/** Episodes row: label + landscape tiles at the real row's size. */
@Composable
private fun EpisodesSkeleton(modifier: Modifier) {
    Column(modifier) {
        SkeletonLine(110.dp, 7.dp, 13.dp, Modifier.padding(start = Grid.EdgeX))
        val h = episodeH()
        SkeletonCardRow(7, h * (16f / 9f), h, 18.dp, Modifier.padding(start = Grid.EdgeX, top = 20.dp, bottom = 10.dp))
    }
}

/** Cast row: label + 64 dp round faces with name / role bars (PersonTile: 80 wide, 10 apart). */
@Composable
private fun CastSkeleton(modifier: Modifier) {
    Column(modifier) {
        SkeletonLine(90.dp, 7.dp, 13.dp, Modifier.padding(start = Grid.EdgeX))
        Row(Modifier.padding(start = Grid.EdgeX, top = 10.dp, bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            repeat(10) {
                Column(Modifier.width(80.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    SkeletonCircle(FaceSize)
                    SkeletonLine(52.dp, 6.dp, 13.dp, Modifier.padding(top = 6.dp))
                    SkeletonLine(38.dp, 5.dp, 12.dp)
                }
            }
        }
    }
}

/**
 * Back to the page's top, at a priority the focus's own bring-into-view (which lands right after,
 * and would stop a plain animateScrollTo short — the title left half under the header) can't
 * interrupt. The caller cancels it once focus leaves the buttons.
 */
private suspend fun scrollToTop(scroll: ScrollState) {
    scroll.scroll(MutatePriority.PreventUserInput) {
        var last = scroll.value.toFloat()
        animate(last, 0f, animationSpec = tween(320, easing = Motion.EaseOut)) { v, _ -> scrollBy(v - last); last = v }
    }
}

/**
 * Scroll only as far as needed to show the focused element (never "pivot"), keeping it [top] below
 * the page's top (under the header fade) and [bottom] above the screen's edge — scrolled flush, the
 * last row's text (Cast's roles) sat on the edge and was cut (web details.ts: 152 / 48 px).
 */
@OptIn(ExperimentalFoundationApi::class)
private fun onlyIfNeeded(top: Float, bottom: Float) = object : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        val end = offset + size
        val lo = top.coerceAtMost(containerSize / 3f)
        val hi = containerSize - bottom
        return when {
            offset >= lo && end <= hi -> 0f
            offset < lo || size > hi - lo -> offset - lo
            else -> end - hi
        }
    }
}

private val ScrimLeft = Brush.horizontalGradient(
    0f to Color(0xF705070D), 0.32f to Color(0xE005070D), 0.56f to Color(0x6605070D), 0.74f to Color(0x0005070D),
)
/** Rows veil (web `.det-scrim-rows`): fully in after 300 dp of scroll. */
private val VeilRamp = 300.dp
private val RowsVeil = Brush.verticalGradient(
    0f to Color(0xB805070D), 0.35f to Color(0xD905070D), 1f to Color(0xF205070D),
)
private val ScrimBottom = Brush.verticalGradient(
    0f to Color(0x8C05070D), 0.22f to Color(0x0005070D), 0.5f to Color(0x0005070D), 0.82f to Color(0xEB05070D), 1f to LumenColors.Bg,
)

/** A downscaled backdrop (no runtime blur), cropped to fill. */
@Composable
private fun Backdrop(item: MediaItem?, crossfading: MutableState<Boolean>, modifier: Modifier) {
    val ctx = LocalContext.current
    val resolver = LocalArtwork.current
    val art = item?.backdrop ?: item?.poster
    val request = remember(item?.server, art) { item?.let { resolver.coil(ctx, it.server, art, 1280, 720) } }
    val sw = LocalSwitch.current
    val light = LocalLightweight.current
    // Version switch: the new backdrop is loaded first (no blank frame), then the old one fades
    // and zooms out slightly while the new one fades in with a gentle 1.04 → 1.0 settle. Data
    // arriving without a switch swaps in place. Both layers are plain images driven by one
    // Animatable read in graphicsLayer (no recomposition per frame).
    var shown by remember { mutableStateOf(request) }
    var previous by remember { mutableStateOf<ImageRequest?>(null) }
    val t = remember { Animatable(1f) }
    val seq = remember { intArrayOf(sw.seq) }
    LaunchedEffect(request) {
        if (request == shown) return@LaunchedEffect
        val switched = sw.seq != seq[0]
        seq[0] = sw.seq
        if (!switched || shown == null || request == null) { shown = request; return@LaunchedEffect }
        runSuspendCatching { Coil.imageLoader(ctx).execute(request) } // into the memory cache
        previous = shown
        shown = request
        crossfading.value = true
        try {
            t.snapTo(0f)
            t.animateTo(1f, tween(if (light) 160 else 380, easing = Motion.EaseOut))
        } finally {
            previous = null
            crossfading.value = false
        }
    }
    Box(modifier) {
        previous?.let { old ->
            AsyncImage(old, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().graphicsLayer {
                alpha = 1f - t.value
                if (!light) { val sc = 1f + 0.02f * t.value; scaleX = sc; scaleY = sc }
            })
        }
        shown?.let { cur ->
            AsyncImage(cur, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().graphicsLayer {
                alpha = t.value
                if (!light) { val sc = 1.04f - 0.04f * t.value; scaleX = sc; scaleY = sc }
            })
        }
    }
}

/** The servers with this title, the shown copy's first (Details' meta line ends with their marks). */
private fun serverKinds(ui: DetailsUiState): List<ServerKind> {
    val item = ui.item ?: return emptyList()
    return (listOf(item.server.kind) + ui.versions.map { it.server.kind }).distinct()
}

/**
 * The title set like the mock's "DUNE / PART TWO": the main part large and letter-spaced,
 * the part after ':' (or the episode line) small-caps underneath. Long titles step down in
 * size so they never overflow the 480 dp column.
 */
@Composable
private fun TitleBlock(item: MediaItem, versions: List<MediaItem>, modifier: Modifier = Modifier) {
    val (main, sub) = when (item.type) {
        MediaType.EPISODE -> (item.seriesTitle ?: item.title) to listOfNotNull(Format.episodeCode(item), item.title).joinToString(" · ") // evenly spaced: "S2 · E4 · TITLE" (web)
        else -> {
            val i = item.title.indexOf(": ")
            if (i > 0) item.title.substring(0, i) to item.title.substring(i + 2) else item.title to null
        }
    }
    val upper = main.uppercase(Locale.getDefault())
    val (size, spacing) = when {
        upper.length <= 6 -> 50.sp to 13.sp
        upper.length <= 10 -> 42.sp to 6.sp
        upper.length <= 16 -> 34.sp to 2.sp
        else -> 28.sp to 0.sp
    }
    val shadow = Shadow(Color(0x73000000), Offset(0f, 4f), 30f)
    Column(modifier) {
        // a copy whose server names the title differently swaps it like the other fields
        // the title's logo (the shown copy's, else another copy's) replaces the name once loaded;
        // the name's box keeps the layout (Home's details block does the same)
        TitleOrLogo(
            versions = remember(item, versions) { listOf(item) + versions.filter { it !== item } },
            name = main, maxWidth = 480.dp, lineHeight = with(LocalDensity.current) { size.toDp() },
        ) {
            Swap(upper, line = 1) { Txt(it, LumenType.style(size, FontWeight.ExtraBold, Color.White, letterSpacing = spacing, shadow = shadow, lineHeight = size * 0.95f), maxLines = 2) }
        }
        if (!sub.isNullOrBlank()) {
            // the mock's wide 9 sp tracking suits short subtitles ("PART TWO"); longer ones tighten
            val track = when { sub.length <= 12 -> 9.sp; sub.length <= 24 -> 4.sp; else -> 1.5.sp }
            Swap(sub.uppercase(Locale.getDefault()), line = 1, Modifier.padding(top = 8.dp, start = 3.dp)) {
                Txt(it, LumenType.style(12.sp, FontWeight.Bold, Color(0xFFF3E3CC), letterSpacing = track, shadow = shadow))
            }
        }
    }
}

@Composable
private fun Meta(item: MediaItem, kinds: List<ServerKind>, modifier: Modifier) {
    val parts = buildList {
        item.year?.let { add(it.toString()) }
        Format.runtime(item.durationMs)?.let(::add)
        item.contentRating?.let(::add)
        Format.score(item)?.let(::add)
        item.genres.take(2).takeIf { it.isNotEmpty() }?.let { add(it.joinToString(", ")) }
    }
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        // each field animates on its own when a version switch changes it (unchanged ones stay still)
        parts.forEachIndexed { i, p -> if (i > 0) Dot(); Swap(p, line = 2) { Txt(it, LumenType.Meta) } }
        // · the servers' marks (after the genre: the title keeps the top line's room)
        if (kinds.isNotEmpty() && LocalServerMarks.current) Swap(kinds, line = 2) { ks ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (parts.isNotEmpty()) Dot()
                ks.forEachIndexed { i, k -> ServerMark(k, Modifier.padding(start = if (i > 0) 5.dp else 0.dp), size = 11.dp) }
            }
        }
        val chips = Format.chips(item.versions.firstOrNull()).ifEmpty { listOfNotNull(item.versions.firstOrNull()?.resolution) }
        Spacer(Modifier.width(4.dp))
        SwapChips(chips) { c -> TechChip(c, Modifier.padding(start = 6.dp)) }
    }
}

/** "✓ Watched on Plex · Jellyfin" under the meta line (marks + names, alphabetical). */
@Composable
private fun WatchedOnLine(kinds: List<ServerKind>, modifier: Modifier) {
    Swap(kinds, line = 3) { ks ->
        Row(modifier, verticalAlignment = Alignment.CenterVertically) {
            WatchedBadge(watched = true, unwatched = null, size = 13.dp)
            val st = LumenType.style(11.sp, FontWeight.SemiBold, LumenColors.Muted, letterSpacing = 0.2.sp)
            // one server: just "Watched" (where is evident)
            if (!LocalServerMarks.current) Txt("Watched", st, Modifier.padding(start = 7.dp))
            else {
                Txt("Watched on", st, Modifier.padding(start = 7.dp))
                ks.forEachIndexed { i, k ->
                    if (i > 0) Txt("·", st, Modifier.padding(start = 6.dp))
                    ServerMark(k, Modifier.padding(start = 6.dp, end = 4.dp), size = 10.dp)
                    Txt(k.label(), st)
                }
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun Actions(
    ui: DetailsUiState,
    primaryFocus: FocusRequester,
    onPlay: (MediaItem, Long) -> Unit,
    modifier: Modifier,
    /** Opens the Fix Match menu; null = no server lets the user change this title's match. */
    more: (() -> Unit)?,
    moreFocus: FocusRequester,
    /** The title's ♡ (null = no button: favorites off / not a movie or show). */
    favorite: Boolean? = null,
    onFavorite: () -> Unit = {},
) {
    val item = ui.item ?: return
    // a Watchlist title none of the user's servers has: nothing to play
    if (!item.inLibrary) { ReadOnlyHint(Format.NOT_IN_LIBRARY, "On your Plex Watchlist", modifier); return }
    val target = ui.playTarget ?: return
    val resumable = HomeRowsBuilder.isInProgress(target)
    // Left / Right never leave the buttons (Right on the last one jumped to a version chip; web stays)
    Row(
        modifier
            .focusProperties { exit = { d -> if (d == FocusDirection.Left || d == FocusDirection.Right) FocusRequester.Cancel else FocusRequester.Default } }
            .focusGroup(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val playLabel = when {
            resumable -> "Resume"
            item.type == MediaType.SERIES && target.type == MediaType.EPISODE -> "Play ${Format.episodeCode(target) ?: ""}".trim()
            else -> "Play"
        }
        // one gap between every button: the primary's focus zoom grows at most 4 dp into it, the
        // reveal buttons don't zoom (their label slides out and moves the rest along)
        // a fixed label: the time left sits by the progress bar
        LumenButton(playLabel, ButtonIcon.PLAY, Modifier.focusRequester(primaryFocus), maxGrow = 4.dp) {
            onPlay(target, if (resumable) target.resumePositionMs else 0L)
        }
        Spacer(Modifier.width(ActionGap))
        if (resumable) {
            LumenButton("Play from start", ButtonIcon.RESTART, reveal = true) { onPlay(target, 0L) }
            Spacer(Modifier.width(ActionGap))
        }
        // the best trailer, icon only (after Play from start, before ♡): the server's own in our
        // player, else the best YouTube one in the YouTube app (none if nothing can open it)
        val ctx = LocalContext.current
        val youtube = remember(ui.trailerId, ui.youtubeTrailerId) {
            if (ui.trailerId == null) ui.youtubeTrailerId?.let { YoutubeTrailer.intent(ctx, it) } else null
        }
        val playTrailer: (() -> Unit)? = ui.trailerId?.let { tid -> { onPlay(item.copy(id = tid, type = MediaType.OTHER), 0L) } }
            ?: youtube?.let { intent -> { YoutubeTrailer.open(ctx, intent); Unit } }
        if (playTrailer != null) {
            LumenButton("Trailer", ButtonIcon.TRAILER, reveal = true, onClick = playTrailer)
            Spacer(Modifier.width(ActionGap))
        }
        if (favorite != null) {
            LumenButton(if (favorite) "Favorited" else "Favorite", if (favorite) ButtonIcon.HEART_ON else ButtonIcon.HEART, reveal = true, onClick = onFavorite)
            Spacer(Modifier.width(ActionGap))
        }
        if (more != null) LumenButton("More", ButtonIcon.MORE, Modifier.focusRequester(moreFocus), reveal = true, onClick = more)
    }
}

/** The gap between Details' action buttons (web `.det-actions`: 28 px). */
private val ActionGap = 14.dp

@Composable
private fun Versions(ui: DetailsUiState, vm: DetailsViewModel, modifier: Modifier) {
    Column(modifier) {
        Txt("Version · ${ui.versions.size} available".uppercase(Locale.ROOT), LumenType.Label)
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ui.versions.forEachIndexed { i, v ->
                val ver = v.versions.firstOrNull()
                val sub = listOfNotNull(v.server.kind.label(), ver?.container?.uppercase(Locale.ROOT), Format.size(ver?.sizeBytes)).joinToString(" · ")
                VersionChip(v.server.kind, Format.versionTitle(ver), sub, selected = i == ui.selected) { vm.select(i) }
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
private fun Episodes(
    ui: DetailsUiState,
    onPlay: (MediaItem, Long) -> Unit,
    onLongPress: (MediaItem) -> Unit,
    /** The card the menu was opened on, and the requester that brings focus back to it. */
    menuFromKey: String?,
    menuReturn: FocusRequester,
    /** A season tab picked (more than one season). */
    onSeason: (Int) -> Unit,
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
        if (ui.episodesLoading || ui.episodes.isEmpty()) {
            // a season switched to, still loading
            SkeletonCardRow(7, epH * (16f / 9f), epH, 18.dp, Modifier.padding(start = Grid.EdgeX, top = if (ui.seasonTabs) 12.dp else 20.dp, bottom = 10.dp))
            return@Column
        }
        // a new season = a new row (scrolled to its own start / to the episode being looked at)
        key(ui.seasonIndex) {
        val start = ui.episodes.indexOfFirst { it.key == current?.key }.coerceAtLeast(0)
        val listState = rememberLazyListState(initialFirstVisibleItemIndex = start)
        val currentReq = remember { FocusRequester() }
        LazyRow(
            // entering the row (Down from the buttons) lands on the episode being looked at,
            // not on whichever card happens to sit under the Play button
            Modifier
                .fillMaxWidth()
                .focusProperties { enter = { if (current != null && ui.episodes.any { it.key == current.key }) currentReq else FocusRequester.Default } }
                .focusGroup(),
            state = listState,
            // roomier than the other rows: a focused card scales up 1.1× and the 12 dp felt cramped
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            contentPadding = PaddingValues(start = Grid.EdgeX, end = Grid.EdgeX, top = if (ui.seasonTabs) 12.dp else 20.dp, bottom = 10.dp),
        ) {
            items(ui.episodes, key = { it.key }) { e ->
                PosterCard(
                    item = e, style = CardStyle.LANDSCAPE, height = epH, showBadge = false,
                    watchedOn = ui.episodeWatchedOn[e.key].orEmpty(),
                    modifier = (if (e.key == current?.key) Modifier.focusRequester(currentReq) else Modifier)
                        .then(if (e.key == menuFromKey) Modifier.focusRequester(menuReturn) else Modifier),
                    label = e.title.ifBlank { Format.episodeCode(e) ?: "" },
                    subLabel = listOfNotNull(Format.episodeCode(e), Format.runtime(e.durationMs)).joinToString(" · "),
                    // an episode tile is an implicit "play": Settings → Resume decides (may ask)
                    onClick = { onPlay(e, if (HomeRowsBuilder.isInProgress(e)) Routes.POS_AUTO else 0L) },
                    // hold OK: the card menu (Resume / Play / Play from start / Mark as watched)
                    onLongPress = { onLongPress(e) },
                )
            }
        }
        }
    }
}

@Composable
private fun Cast(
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
 * "More like this": the servers' similar titles as Home's poster cards (portrait, or landscape
 * with Settings → Display → Card artwork), merged across servers (stacked source marks). OK
 * opens the title's Details; hold OK opens the card menu.
 */
@Composable
private fun Similar(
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
private val FaceSize = 64.dp

/** Cast tile: 64 dp round face, name + role; focus zooms the face 1.1× with the white rim. */
@Composable
private fun PersonTile(item: MediaItem, p: Person, modifier: Modifier = Modifier, onOpen: (() -> Unit)? = null) {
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
private fun castKey(p: Person): String = "${p.name}|${p.role}|${p.kind}"
