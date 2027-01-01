package com.ribin.lumenplay.ui.details

import com.ribin.lumenplay.ui.music.barRoom
import com.ribin.lumenplay.core.kids.KidsCopy
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ribin.lumenplay.LumenPlayApp
import com.ribin.lumenplay.core.library.HomeRowsBuilder
import com.ribin.lumenplay.core.library.MergedTitle
import com.ribin.lumenplay.core.library.MissingEpisode
import com.ribin.lumenplay.core.library.PersonRef
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.playback.PlayableFiles
import com.ribin.lumenplay.core.model.Person
import com.ribin.lumenplay.ui.components.CardMenu
import com.ribin.lumenplay.ui.components.CardMenuRules
import com.ribin.lumenplay.ui.components.Format
import com.ribin.lumenplay.ui.components.HeaderLogo
import com.ribin.lumenplay.ui.components.HeaderTabs
import com.ribin.lumenplay.ui.components.LocalFavorites
import com.ribin.lumenplay.ui.components.MenuId
import com.ribin.lumenplay.ui.components.MenuPlace
import com.ribin.lumenplay.ui.components.NavInput
import com.ribin.lumenplay.ui.components.Notice
import com.ribin.lumenplay.ui.components.ProgressBar
import com.ribin.lumenplay.ui.components.SkeletonFade
import com.ribin.lumenplay.ui.components.Txt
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
import kotlinx.coroutines.Job
import com.ribin.lumenplay.core.watch.WatchTogether
import com.ribin.lumenplay.ui.together.TogetherRules
import com.ribin.lumenplay.ui.together.TogetherSheet
import com.ribin.lumenplay.ui.together.rememberTogether
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch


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
    // an extra played: back here, focus returns to its card (anything else opened after it: not anymore)
    var extraReturnKey by rememberSaveable { mutableStateOf<String?>(null) }
    val extraReturn = remember { FocusRequester() }
    val play: (MediaItem, Long) -> Unit = remember(onPlay, theme) { { m, pos -> extraReturnKey = null; theme.stopForPlayback(block = false); onPlay(m, pos) } }
    val light = LocalLightweight.current
    val display = LocalAppSettings.current.display
    val primaryFocus = remember { FocusRequester() }
    var pageHasFocus by remember { mutableStateOf(false) }
    // episode card long press → card menu; focus returns to [menuReturn] (on that card) after
    var menuFor by remember { mutableStateOf<MediaItem?>(null) }
    var menuFromKey by remember { mutableStateOf<String?>(null) }
    val menuReturn = remember { FocusRequester() }
    // "Choose version…" of an episode card; and the episode the show page's version row stands for
    // (the focused card's; null = the one Play plays)
    var versionsFor by remember { mutableStateOf<MediaItem?>(null) }
    var versionKey by remember { mutableStateOf<String?>(null) }
    var notice by rememberNotice()
    val favs = LocalFavorites.current
    // an episode no server has: OK shows what is known about it (nothing to play or mark)
    var missingInfo by remember { mutableStateOf<MissingEpisode?>(null) }
    val onMissing = remember { { e: MissingEpisode -> menuFromKey = e.key; missingInfo = e } }
    val onEpisodeLongPress = remember { { e: MediaItem -> menuFromKey = e.key; menuFor = e } }
    // "More like this": a card opens that title's Details; back here, focus returns to that card
    // (saved with the page, like its scroll position); hold OK → the grids' card menu
    var similarReturnKey by rememberSaveable { mutableStateOf<String?>(null) }
    val similarReturn = remember { FocusRequester() }
    var similarMenu by remember { mutableStateOf<MergedTitle?>(null) }
    // Identify… / Delete… picked on a similar card: focus returns to that card, not to "More"
    var sheetFromCard by remember { mutableStateOf(false) }
    val onSimilarOpen: (MergedTitle) -> Unit = remember(onOpen) { { t -> extraReturnKey = null; similarReturnKey = t.key; onOpen(t) } }
    // a cast tile opens the person's page; back here, focus returns to that tile
    var castReturnKey by rememberSaveable { mutableStateOf<String?>(null) }
    val castReturn = remember { FocusRequester() }
    val onCastOpen: (Person, PersonRef) -> Unit = remember(onOpenPerson) { { p, ref -> extraReturnKey = null; castReturnKey = castKey(p); onOpenPerson(ref) } }
    val onSimilarLongPress = remember { { t: MergedTitle -> menuFromKey = t.key; similarMenu = t } }
    // "⋯ More" → Identify… · Refresh metadata · Unmatch (on every server that has the title)
    val fix = rememberFixMatch()
    var moreOpen by remember { mutableStateOf(false) }
    val moreFocus = remember { FocusRequester() }
    val title = remember(ui.versions) { ui.versions.firstOrNull()?.let { MergedTitle(it, PlayableFiles.copies(ui.versions)) } }
    val canFix = title != null && fix.canFix(title)
    // "⋯ More" → Delete… (admins only): this title, or a show's shown season; episode cards: that episode
    val del = rememberDelete()
    val season = remember(ui.episodes, item) { DetailsDeletes.season(item, ui.episodes) }
    val moreEntries = DetailsDeletes.moreEntries(canFix, item?.takeIf { title != null && del.canDelete(title) }, season?.takeIf(del::canDelete))

    // Watch together: the title's Jellyfin copy, whichever is shown
    val together = rememberTogether()
    val group by together.hub.state.collectAsState()
    val togetherCopy = remember(ui, group) { TogetherRules.target(ui, group) }
    var togetherOpen by remember { mutableStateOf(false) }
    val togetherFocus = remember { FocusRequester() }
    val onTogether: (() -> Unit)? = togetherCopy?.let { copy ->
        {
            when {
                group.active -> together.hub.leave(WatchTogether.LEFT) // (a group without a title)
                group.groupsOn(copy.server.id).isEmpty() -> { theme.stopForPlayback(block = false); together.start(copy, TogetherRules.startAt(copy)) }
                else -> togetherOpen = true
            }
        }
    }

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
        val rowsFocused = remember { booleanArrayOf(false) } // (the episodes; read while laying out, not state)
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
            if (ui.error) Txt(if (ui.blocked) KidsCopy.BLOCKED else "Couldn't load this title", LumenType.Meta, Modifier.align(Alignment.Center))
            return@Box
        }

        val pageScope = rememberCoroutineScope()
        var topJob by remember { mutableStateOf<Job?>(null) }
        // The page scrolls only when the focused element would be cut off (Compose's TV
        // default pivots every focus move to 30 % of the height, which scrolled the title
        // under the header on open). Rows inside keep the platform default.
        val rowsSpec = LocalBringIntoViewSpec.current
        val density = LocalDensity.current
        val foot = 24.dp + barRoom()
        val onlyIfNeeded = remember(density, foot) { with(density) { onlyIfNeeded(top = 76.dp.toPx(), bottom = foot.toPx()) } }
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
                .padding(top = 66.dp, bottom = foot),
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
                    if (it.hasFocus) versionKey = null
                    if (!it.hasFocus) { topJob?.cancel(); topJob = null }
                    else if (scroll.value > 0 && topJob?.isActive != true) topJob = pageScope.launch { scrollToTop(scroll) }
                }, more = if (moreEntries.isNotEmpty()) ({ moreOpen = true }) else null, moreFocus = moreFocus,
                favorite = favs.state(title), onFavorite = { title?.let { t -> favs.toggle(t, favs.state(t) != true) { notice = it } } },
                together = onTogether, togetherFocus = togetherFocus)
            if (ui.versions.size > 1) Versions(ui, vm, Modifier.padding(start = Grid.EdgeX, top = 20.dp))
            versionEpisode(ui, versionKey)?.let { e ->
                // it can come in late (the season just opened is the first with several files): with focus
                // on the season tabs or an episode, the page scrolls by its height so these stay put
                val arrived = remember { booleanArrayOf(false) }
                EpisodeVersions(ui, e, vm::chooseFile, Modifier.onSizeChanged {
                    if (!arrived[0] && rowsFocused[0]) scroll.dispatchRawDelta(it.height.toFloat())
                    arrived[0] = true
                }.padding(start = Grid.EdgeX, top = 20.dp))
            }
            if (ui.episodes.isNotEmpty() || ui.missing.isNotEmpty() || ui.seasonTabs) Episodes(ui, play, onEpisodeLongPress, menuFromKey, menuReturn, vm::selectSeason, onMissing, { versionKey = it }, Modifier.onFocusChanged { rowsFocused[0] = it.hasFocus }.padding(top = 18.dp))
            else if (ui.loading && item.type.hasEpisodes()) EpisodesSkeleton(Modifier.padding(top = 18.dp))
            val cast = item.people.take(16)
            if (cast.isNotEmpty()) Cast(item, cast, castReturnKey, castReturn, onCastOpen, Modifier.padding(top = 16.dp))
            else if (ui.loading) CastSkeleton(Modifier.padding(top = 16.dp))
            if (ui.extras.isNotEmpty()) Extras(ui.extras, extraReturnKey, extraReturn, { e -> play(e.item, 0L); extraReturnKey = e.key }, Modifier.padding(top = 14.dp))
            // loaded after the rest of the page; nothing found → no row at all (no empty header)
            if (ui.similar.isNotEmpty()) Similar(ui.similar, similarReturnKey, similarReturn, menuFromKey, menuReturn, onSimilarOpen, onSimilarLongPress, Modifier.padding(top = 14.dp))
        } } }
        }

        Notice(notice)

        // long press on an episode card: the card menu (no "Details": this is the page)
        menuFor?.let { e ->
            val canWrite = Routes.serverKey(e.server) in ui.writable
            val options = menuOptions(CardMenuRules.entries(e, MenuPlace.EPISODES, canWrite, canDelete = del.canDelete(e), versions = ui.episodeFiles[e.key]?.size ?: 1)) { id ->
                menuFor = null
                when (id) {
                    MenuId.RESUME -> play(ui.toPlay(e), e.resumePositionMs)
                    MenuId.PLAY, MenuId.START -> play(ui.toPlay(e), 0L)
                    MenuId.VERSION -> versionsFor = e
                    MenuId.WATCHED, MenuId.UNWATCHED ->
                        vm.setWatched(e, id == MenuId.WATCHED) { notice = CardMenuRules.WRITE_FAILED }
                    MenuId.DELETE -> del.start(ui.toPlay(e), ui.episodeFiles[e.key].orEmpty()) // (the chosen file's entry)
                    MenuId.DETAILS, MenuId.OPEN, MenuId.IDENTIFY, MenuId.REFRESH, MenuId.UNMATCH, MenuId.DELETE_SEASON,
                    MenuId.FAVORITE, MenuId.UNFAVORITE -> Unit
                }
            }
            CardMenu(remember(e) { MergedTitle(e) }, options, onDismiss = { menuFor = null })
        }

        missingInfo?.let { e -> MissingEpisodeInfo(e, onDismiss = { missingInfo = null }) }

        // long press on a "More like this" card: the grids' card menu (movies play, shows open)
        similarMenu?.let { t ->
            val s = t.primary
            val canWrite = Routes.serverKey(s.server) in ui.writable
            val options = menuOptions(CardMenuRules.entries(s, MenuPlace.GRID, canWrite, canFix = fix.canFix(t), canDelete = del.canDelete(t), favorite = favs.state(t))) { id ->
                similarMenu = null
                when (id) {
                    MenuId.RESUME -> play(s, s.resumePositionMs)
                    MenuId.PLAY, MenuId.START -> play(s, 0L)
                    MenuId.VERSION -> Unit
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
        EpisodeVersionSheet(ui, versionsFor, touch = false, onClose = { versionsFor = null }, onChoose = vm::chooseFile)
        FixMatchSheets(fix)
        DeleteSheets(del)
        if (togetherCopy != null) TogetherSheet(togetherOpen, TogetherRules.detailsRows(together, group, togetherCopy), touch = false) {
            togetherOpen = false
            pageScope.launch { togetherFocus.requestWhenAttached() }
        }
    }
    BackHandler(enabled = menuFor != null) { menuFor = null }
    BackHandler(enabled = missingInfo != null) { missingInfo = null }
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
    val cardMenuOpen = menuFor != null || similarMenu != null || missingInfo != null || versionsFor != null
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
        // back from an extra: its card again
        val extraBack = extraReturnKey
        if (extraBack != null && ui.extras.any { it.key == extraBack } && extraReturn.requestWhenAttached(frames = 20)) return@LaunchedEffect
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
internal fun onlyIfNeeded(top: Float, bottom: Float) = object : BringIntoViewSpec {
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

internal val ScrimLeft = Brush.horizontalGradient(
    0f to Color(0xF705070D), 0.32f to Color(0xE005070D), 0.56f to Color(0x6605070D), 0.74f to Color(0x0005070D),
)
/** Rows veil (web `.det-scrim-rows`): fully in after 300 dp of scroll. */
private val VeilRamp = 300.dp
private val RowsVeil = Brush.verticalGradient(
    0f to Color(0xB805070D), 0.35f to Color(0xD905070D), 1f to Color(0xF205070D),
)
internal val ScrimBottom = Brush.verticalGradient(
    0f to Color(0x8C05070D), 0.22f to Color(0x0005070D), 0.5f to Color(0x0005070D), 0.82f to Color(0xEB05070D), 1f to LumenColors.Bg,
)
