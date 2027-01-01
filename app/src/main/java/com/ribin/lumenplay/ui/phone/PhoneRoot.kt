package com.ribin.lumenplay.ui.phone

import com.ribin.lumenplay.ui.nav.LiveTvOnly
import com.ribin.lumenplay.ui.nav.LockKidsSettings
import androidx.activity.compose.LocalActivity
import com.ribin.lumenplay.ui.components.metaParts
import com.ribin.lumenplay.ui.components.rememberFavoritesUi
import com.ribin.lumenplay.ui.components.LocalFavorites
import com.ribin.lumenplay.ui.components.navTabs
import com.ribin.lumenplay.ui.components.LocalNavTabs
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.ribin.lumenplay.DevFlags
import com.ribin.lumenplay.cast.CastHub
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.library.label
import com.ribin.lumenplay.data.TitleIndex
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.playback.Chapter
import com.ribin.lumenplay.core.playback.PlayMethod
import com.ribin.lumenplay.core.playback.TechLine
import com.ribin.lumenplay.core.prefs.SettingsSection
import com.ribin.lumenplay.data.AppGraph
import com.ribin.lumenplay.data.demo.DemoCatalog
import com.ribin.lumenplay.data.demo.DemoMode
import com.ribin.lumenplay.ui.components.Format
import com.ribin.lumenplay.ui.nav.AppNavEffects
import com.ribin.lumenplay.ui.nav.AppRootHost
import com.ribin.lumenplay.ui.nav.NavArgs
import com.ribin.lumenplay.ui.nav.rememberAppNavActions
import com.ribin.lumenplay.ui.nav.rememberStartRoute
import com.ribin.lumenplay.ui.nav.Routes
import com.ribin.lumenplay.ui.nav.openDetailsPage
import com.ribin.lumenplay.ui.nav.openPersonPage
import com.ribin.lumenplay.ui.components.NavTab
import com.ribin.lumenplay.ui.components.LocalHeaderTabs
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.ui.unit.dp
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.graphics.graphicsLayer
import com.ribin.lumenplay.ui.player.EpisodeShelfLoader
import com.ribin.lumenplay.core.player.UpNextUi
import com.ribin.lumenplay.ui.player.VideoSurface
import com.ribin.lumenplay.ui.requests.RequestsGate
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.together.TogetherHostEffects
import com.ribin.lumenplay.ui.together.TogetherRules
import com.ribin.lumenplay.ui.together.rememberTogether
import com.ribin.lumenplay.ui.player.rememberDemoPort
import com.ribin.lumenplay.ui.theme.Motion
import kotlinx.coroutines.flow.MutableSharedFlow

/**
 * The phone / tablet app root (FormFactor.PHONE): the same graph, view models and routes as
 * the TV's LumenPlayRoot (incl. "Who's watching?"), without the 960×540 canvas, D-pad focus or
 * screensaver. Sign-in → Home → Details → Player.
 */
@Composable
fun PhoneRoot(graph: AppGraph) {
    val switchFocus = remember { FocusRequester() }
    AppRootHost(graph, switchFocus) { root ->
        val videoHost = root.videoHost
        Box(Modifier.fillMaxSize().background(if (videoHost.active) Color.Black else LumenColors.Bg)) {
            VideoSurface(videoHost)
            val s = root.servers
            if (root.ready && s != null) {
                // a new profile gets a fresh navigation graph; at launch Home waits behind the picker
                if (!root.launchGate) androidx.compose.runtime.key(root.activeProfile) {
                    PhoneNav(graph, configured = !s.isEmpty, serverKeys = s.sessions.map { Routes.serverKey(it.server) }.toSet())
                }
                if (root.pickerOpen && !s.isEmpty) PhoneWhoIsWatching(graph.profiles, root.ownerServers)
                // a play link from another app: "Play <title>?" first
                PhonePlayLinkAsk(graph)
            }
        }
    }
}

@Composable
private fun PhoneNav(graph: AppGraph, configured: Boolean, serverKeys: Set<String>) {
    val nav = rememberNavController()
    val start = rememberStartRoute(configured, DevFlags.forceOnboarding)
    // every server signed out → back to sign-in; lumenplay:// links (LumenTV's cards), as on the TV
    AppNavEffects(nav, configured, serverKeys)
    // bottom tabs (web phone mode): Movies / Shows / Search / Settings sit one level above Home
    val actions = rememberAppNavActions(nav, settingsTab = true)
    val openDetails = actions.openDetails
    // connected to a Cast device: Play / Resume cast the title instead of opening the player
    val cast by CastHub.state.collectAsState()
    val castingNow = cast.connected
    val play: (MediaItem, Long) -> Unit = remember(actions, castingNow) {
        if (castingNow) { m, pos -> if (m.type == MediaType.CHANNEL) actions.play(m, pos) else if (CastHub.castable(m)) CastHub.cast(m, pos) else actions.play(m, pos) } else actions.play
    }
    val openTab = actions.openTab
    val openFromHeader = actions.openFromHeader
    val route = nav.currentBackStackEntryAsState().value?.destination?.route
    LockKidsSettings(graph, inSettings = route == null || route == Routes.SETTINGS || route == SETTINGS_SECTION)
    val tab = when (route) {
        Routes.HOME -> NavTab.HOME
        Routes.MOVIES -> NavTab.MOVIES
        Routes.SHOWS -> NavTab.SHOWS
        Routes.LIVE -> NavTab.LIVE
        Routes.FAVORITES -> NavTab.FAVORITES
        Routes.SEARCH -> NavTab.SEARCH
        Routes.SETTINGS, SETTINGS_SECTION -> NavTab.SETTINGS
        else -> null
    }
    val root = rememberBackdrop()
    val reselect = remember { MutableSharedFlow<NavTab>(extraBufferCapacity = 1) }
    val barScroll = remember { TabBarScroll() }
    // a new page always shows the bar
    LaunchedEffect(route) { barScroll.hidden = false }
    // an open bottom sheet (card menu, Sort, Identify…) has the whole bottom edge
    val openSheets = remember { mutableIntStateOf(0) }
    val hide by animateFloatAsState(
        if (barScroll.hidden || openSheets.intValue > 0) 1f else 0f,
        spring(dampingRatio = 0.9f, stiffness = 420f), label = "barHide",
    )
    val navInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    Box(Modifier.fillMaxSize()) {
    val favoritesActive by graph.favorites.active.collectAsState()
    val favoritesUi = rememberFavoritesUi(graph.favorites)
    val liveActive by graph.liveTv.active.collectAsState()
    CompositionLocalProvider(
        LocalNavTabs provides navTabs(favoritesActive, liveActive),
        LocalFavorites provides favoritesUi,
        LocalHeaderTabs provides openFromHeader,
        LocalTabBarSpace provides if (tab != null) TAB_BAR_H + navInset else 0.dp,
        LocalTabReselect provides reselect,
        LocalOpenSheets provides openSheets,
    ) {
    Box(Modifier.fillMaxSize().backdropSource(root).nestedScroll(barScroll.connection)) {
    NavHost(
        nav, startDestination = start,
        enterTransition = { fadeIn(tween(Motion.T_UI)) + slideInHorizontally(tween(260, easing = Motion.EaseOut)) { it / 12 } },
        exitTransition = { fadeOut(tween(150)) },
        popEnterTransition = { fadeIn(tween(Motion.T_UI)) },
        popExitTransition = { fadeOut(tween(Motion.T_FADE)) + slideOutHorizontally(tween(Motion.T_UI, easing = Motion.EaseIn)) { it / 12 } },
    ) {
        composable(Routes.ONBOARDING) {
            PhoneSignIn(onDone = actions.onboardingDone)
        }
        composable(Routes.HOME, enterTransition = { fadeIn(tween(Motion.T_DIM)) }, popEnterTransition = { fadeIn(tween(Motion.T_DIM)) }) {
            PhoneHome(viewModel(), onOpen = openDetails, onPlay = play, onOpenServers = { nav.navigate("psettings/${SettingsSection.SERVERS.id}") { launchSingleTop = true } })
        }
        listOf(Routes.MOVIES, Routes.SHOWS, Routes.FAVORITES).forEach { r ->
            composable(
                r,
                arguments = NavArgs.browseKind(r),
                enterTransition = { fadeIn(tween(Motion.T_DIM)) }, exitTransition = { fadeOut(tween(150)) }, popEnterTransition = { fadeIn(tween(Motion.T_DIM)) },
            ) { PhoneBrowse(viewModel(), onOpen = openDetails, onPlay = play) }
        }
        composable(Routes.LIVE, enterTransition = { fadeIn(tween(Motion.T_DIM)) }, exitTransition = { fadeOut(tween(150)) }, popEnterTransition = { fadeIn(tween(Motion.T_DIM)) }) {
            LiveTvOnly(graph, nav) { PhoneLiveTv(viewModel(), onWatch = actions.watchLive) }
        }
        composable(Routes.LIVE_PLAYER, arguments = NavArgs.details, enterTransition = { fadeIn(tween(Motion.T_DIM, easing = Motion.EaseIn)) }) {
            LiveTvOnly(graph, nav) { PhoneLivePlayer(viewModel(), onExit = actions.exitPlayer, onHome = actions.playerHome) }
        }
        composable(Routes.SEARCH, enterTransition = { fadeIn(tween(Motion.T_DIM)) }, exitTransition = { fadeOut(tween(150)) }, popEnterTransition = { fadeIn(tween(Motion.T_DIM)) }) {
            PhoneSearch(viewModel(), onOpen = openDetails, onPlay = play, onOpenPerson = { nav.openPersonPage(it) })
        }
        composable(Routes.SETTINGS, enterTransition = { fadeIn(tween(Motion.T_DIM)) }, popEnterTransition = { fadeIn(tween(Motion.T_DIM)) }) {
            PhoneKidsGate(graph, onExit = { nav.popBackStack() }) {
                PhoneSettingsList(onSection = { s -> nav.navigate("psettings/${s.id}") { launchSingleTop = true } })
            }
        }
        composable(SETTINGS_SECTION, arguments = listOf(navArgument("section") { type = NavType.StringType })) { entry ->
            val id = entry.arguments?.getString("section")
            val section = SettingsSection.entries.firstOrNull { it.id == id } ?: SettingsSection.SERVERS
            PhoneKidsGate(graph, onExit = { nav.popBackStack() }) {
                PhoneSettingsSection(viewModel(), section, onAddServer = { nav.navigate(Routes.ONBOARDING) { launchSingleTop = true } }, onOpenRequests = actions.openRequests)
            }
        }
        composable(
            Routes.DETAILS,
            arguments = NavArgs.details,
        ) {
            // "More like this" / a cast member: a new page on top (no launchSingleTop: it would reuse
            // this entry); a page already in the stack is popped back to instead, the run is capped (ChainNav)
            PhoneDetails(viewModel(), onBack = { nav.popBackStack() }, onPlay = play, onOpen = { t ->
                TitleIndex.put(t)
                nav.openDetailsPage(t)
            }, onOpenPerson = { nav.openPersonPage(it) })
        }
        composable(
            Routes.PERSON,
            arguments = NavArgs.person,
        ) {
            PhonePerson(viewModel(), onOpen = { nav.openDetailsPage(it) }, onPlay = play)
        }
        composable(
            Routes.COLLECTION,
            arguments = NavArgs.collection,
        ) {
            PhoneCollection(viewModel(), onOpen = openDetails, onPlay = play)
        }
        composable(Routes.REQUEST_TITLE, arguments = NavArgs.requestTitle) {
            RequestsGate(graph) { PhoneRequestTitle(viewModel(), onOpenOwned = { TitleIndex.put(it); nav.openDetailsPage(it) }, onOpenRequests = actions.openRequests) }
        }
        composable(Routes.REQUESTS) { RequestsGate(graph) { PhoneRequests(viewModel(), onOpen = openDetails) } }
        composable(
            Routes.PLAYER,
            arguments = NavArgs.player,
            enterTransition = { fadeIn(tween(Motion.T_DIM, easing = Motion.EaseIn)) },
        ) { entry ->
            val exit = actions.exitPlayer
            if (DemoMode.active) {
                // demo mode has no media: the chrome over the title's art (screenshots)
                val key = "${entry.arguments?.getString(Routes.ARG_SERVER)}:${entry.arguments?.getString(Routes.ARG_ID)}"
                val title = remember(key) {
                    graph.snapshot.value?.find(key)?.primary
                        ?: DemoCatalog.playable(entry.arguments?.getString(Routes.ARG_SERVER).orEmpty(), entry.arguments?.getString(Routes.ARG_ID).orEmpty())
                }?.takeIf { graph.kids.gateNow()?.allows(it) != false }
                DemoPlayer(title, exit, together = entry.arguments?.getBoolean(Routes.ARG_TOGETHER) == true)
            } else PhonePlayer(viewModel(), onExit = exit)
        }
    }
    }
    }
    TogetherHostEffects(nav, touch = true)
    // "Casting to …" above the tab bar (not over the player: it has its own Cast button)
    if (route != Routes.PLAYER && route != Routes.LIVE_PLAYER) CastMiniController(cast, bottom = (if (tab != null) TAB_BAR_H + 8.dp else 12.dp) + navInset)
    if (route != Routes.PLAYER && route != Routes.LIVE_PLAYER) CastSheet(cast)
    AnimatedVisibility(
        tab != null, Modifier.align(Alignment.BottomCenter),
        enter = fadeIn(tween(Motion.T_FADE)), exit = fadeOut(tween(Motion.T_FAST)),
    ) {
        CompositionLocalProvider(LocalNavTabs provides navTabs(favoritesActive, liveActive)) {
            TabBar(
                tab, root,
                onTab = { t -> if (t == tab) { barScroll.hidden = false; reselect.tryEmit(t) } else openTab(t) },
                modifier = Modifier.graphicsLayer { translationY = size.height * hide },
            )
        }
    }
    }
}

/** A Settings section page on phones (the TV shows sections side by side instead). */
private const val SETTINGS_SECTION = "psettings/{section}"

/** Debug demo mode only: the player chrome over the title's backdrop (nothing plays). */
@Composable
private fun DemoPlayer(start: MediaItem?, onExit: () -> Unit, together: Boolean = false) {
    val dims = rememberDims()
    // the episode shelf from the demo catalogue (a pick switches the shown title)
    var current by remember(start) { mutableStateOf(start) }
    val item = current
    val scope = rememberCoroutineScope()
    val shelfLoader = remember { EpisodeShelfLoader(scope) }
    LaunchedEffect(item?.key) { val m = item; shelfLoader.reset(m, prefetchMs = 600L) { m?.let(DemoCatalog::showEpisodes) } }
    val shelf by shelfLoader.state.collectAsState()
    // `--ez demo_bright true`: a bright, near-white frame instead of the art (readability check)
    val bright = LocalActivity.current?.intent?.getBooleanExtra("demo_bright", false) == true
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (bright) Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(LumenColors.Text, Color(0xFFE8EEF6), Color(0xFFFFF6E0)))))
        else if (item != null) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            val w = LocalConfiguration.current.screenWidthDp
            PhoneArt(item, item.backdrop ?: item.poster, w.toInt().let { Dp(it.toFloat()) }, Dp(w * 9f / 16f),
                Modifier.fillMaxSize())
        }
        val overlay = LocalActivity.current?.intent?.getStringExtra("demo_overlay")
        var playing by remember { mutableStateOf(true) }
        var zoom by remember { mutableStateOf(false) }
        var at by remember(item?.key) { mutableLongStateOf(item?.resumePositionMs?.takeIf { it > 0 } ?: 1_432_000L) }
        // Watch together: a fictional group drives a pretend player (chip, sheet, notices)
        val hub = rememberTogether().hub
        val group by hub.state.collectAsState()
        var notice by remember { mutableStateOf<String?>(null) }
        var noticeId by remember { mutableIntStateOf(0) }
        val port = rememberDemoPort(item, together, { playing = it }, { notice = it; noticeId++ }, onExit)
        LaunchedEffect(Unit) { hub.refresh() }
        val groupRows = TogetherRules.rows(group, item, hub, port::positionMs)
        var groupOpen by remember { mutableStateOf(false) }
        // the Cast button as in the live player (demo devices: `--es demo_cast devices`)
        val cast by CastHub.state.collectAsState()
        PlayerChrome(
            ChromeState(
                kind = item?.server?.kind ?: ServerKind.JELLYFIN,
                title = item?.let { Format.cardTitle(it) } ?: "Demo",
                sub = item?.let { metaParts(it).take(2).joinToString(" · ") { p -> p.text } },
                playing = playing,
                positionMs = at,
                durationMs = item?.durationMs ?: 6_480_000L,
                chapters = (1..6).map { Chapter(null, it * 1_000_000L, it * 1_000_000L + 1_000_000L) },
                audio = "English" to "7.1",
                tech = TechLine(
                    item?.server?.kind?.label() ?: "Jellyfin",
                    PlayMethod.DIRECT_PLAY, "4K HEVC", "HDR10",
                ),
                zoom = zoom,
                together = TogetherRules.chip(group).takeIf { groupRows.isNotEmpty() }, togetherOn = group.active, speedBlocked = group.active,
            ),
            onBack = onExit, onToggle = { if (!hub.toggle()) playing = !playing }, onSeek = { if (!hub.seek(it)) at = it }, onTogether = { groupOpen = true }, onAudio = {}, onSubtitles = {}, onSleep = {},
            onZoom = { zoom = it }, pinned = true,
            shelf = shelf, onShelfOpen = shelfLoader::ensure, onEpisode = { current = it },
            topEnd = if (cast.buttonVisible) { { CastRound(cast) } } else null,
        ) { _, lift ->
            // `--es demo_overlay skip|next`: the Skip / Up Next overlays (screenshots)
            when (overlay) {
                "skip" -> PhoneSkipButton("Skip intro", lift) {}
                "next" -> if (item != null) PhoneUpNextCard(UpNextUi(item, 10_000L, 6_000L, true), lift, {}, {})
            }
        }
        PhoneNotice(notice, noticeId)
        PhoneTogetherSheet(groupOpen && groupRows.isNotEmpty(), groupRows) { groupOpen = false }
        CastSheet(cast) { item?.let { CastHub.cast(it, it.resumePositionMs) }; onExit() }
        if (dims.tablet) Unit
    }
    val activity = LocalActivity.current
    DisposableEffect(activity) {
        if (activity != null) PhoneWindow.player(activity, true)
        onDispose { if (activity != null) PhoneWindow.player(activity, false) }
    }
}
