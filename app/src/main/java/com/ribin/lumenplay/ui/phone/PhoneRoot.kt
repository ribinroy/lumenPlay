package com.ribin.lumenplay.ui.phone

import com.ribin.lumenplay.core.library.ServerMarks
import com.ribin.lumenplay.ui.components.LocalOfflineServers
import com.ribin.lumenplay.ui.components.LocalSignedOutServers
import com.ribin.lumenplay.ui.components.LocalServerMarks
import com.ribin.lumenplay.ui.components.metaParts
import com.ribin.lumenplay.ui.components.rememberFavoritesUi
import com.ribin.lumenplay.ui.components.LocalFavorites
import com.ribin.lumenplay.ui.components.navTabs
import com.ribin.lumenplay.ui.components.LocalNavTabs
import android.app.Activity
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.ribin.lumenplay.DevFlags
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.library.label
import com.ribin.lumenplay.data.TitleIndex
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.playback.Chapter
import com.ribin.lumenplay.core.playback.PlayMethod
import com.ribin.lumenplay.core.playback.TechLine
import com.ribin.lumenplay.core.prefs.SettingsSection
import com.ribin.lumenplay.data.AppGraph
import com.ribin.lumenplay.data.DevSeed
import com.ribin.lumenplay.data.demo.DemoCatalog
import com.ribin.lumenplay.data.demo.DemoMode
import com.ribin.lumenplay.ui.components.ArtworkResolver
import com.ribin.lumenplay.ui.components.Format
import com.ribin.lumenplay.ui.components.LocalArtwork
import com.ribin.lumenplay.ui.components.LocalProfileSwitch
import com.ribin.lumenplay.ui.components.ProfileSwitch
import com.ribin.lumenplay.ui.nav.ConsumeDeepLinks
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
import com.ribin.lumenplay.ui.player.LocalVideoHost
import com.ribin.lumenplay.core.player.UpNextUi
import com.ribin.lumenplay.ui.player.VideoHostState
import com.ribin.lumenplay.ui.player.VideoSurface
import com.ribin.lumenplay.ui.theme.LocalAppSettings
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.Motion
import kotlinx.coroutines.flow.MutableSharedFlow

/**
 * The phone / tablet app root (FormFactor.PHONE): the same graph, view models and routes as
 * the TV's LumenPlayRoot (incl. "Who's watching?"), without the 960×540 canvas, D-pad focus or
 * screensaver. Sign-in → Home → Details → Player.
 */
@Composable
fun PhoneRoot(graph: AppGraph) {
    var seeded by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { DevSeed.seedIfNeeded(graph); seeded = true }
    val servers by graph.serverStore.servers.collectAsState(initial = null)
    val signedIn by graph.serverStore.signedInServers.collectAsState(initial = null)
    val settings by graph.settingsStore.state.collectAsState()
    val settingsLoaded by graph.settingsStore.isLoaded.collectAsState()
    val resolver = remember(signedIn) { ArtworkResolver(signedIn?.sessions.orEmpty().associateBy { ArtworkResolver.keyOf(it.server) }) }
    val videoHost = remember { VideoHostState() }

    // "Who's watching?" (as the TV root): restore / gate once servers + settings are known
    val profilesReady by graph.profiles.ready.collectAsState()
    val pickerOpen by graph.profiles.pickerOpen.collectAsState()
    val launchGate by graph.profiles.launchGate.collectAsState()
    val profileList by graph.profiles.profiles.collectAsState()
    val activeProfile by graph.profileId.collectAsState()
    val ownerServers by graph.serverStore.ownerServers.collectAsState(initial = null)
    LaunchedEffect(seeded, settingsLoaded, servers != null) {
        if (seeded && settingsLoaded && servers != null) graph.profiles.start(settings.home.profileOnLaunch)
    }
    // the top bar's avatars open the picker (only with more than one profile)
    val profileSwitch = remember(profileList.size > 1) {
        if (profileList.size > 1) ProfileSwitch(FocusRequester()) { graph.profiles.openPicker() } else null
    }

    // per-title server marks only with 2+ servers connected (one: every title is evidently from it);
    // an offline or signed-out server doesn't count (its titles are gone from every listing)
    val offlineServers by graph.serverHealth.offline.collectAsState()
    val unavailable by graph.serverHealth.unavailable.collectAsState()
    val signedOutKeys by graph.serverHealth.signedOut.collectAsState()
    val serverMarks = ServerMarks.visible(
        servers?.configs?.filter { it.toSession().server.key !in unavailable }?.map { it.kind }.orEmpty(),
    )
    // signed-out servers (they refuse our sign-in): header avatar mark + Home's "sign in again"
    val signedOut = remember(servers, signedOutKeys) {
        if (signedOutKeys.isEmpty()) emptyList() else servers?.sessions?.map { it.server }?.filter { it.key in signedOutKeys }.orEmpty()
    }
    CompositionLocalProvider(
        LocalServerMarks provides serverMarks,
        LocalOfflineServers provides offlineServers,
        LocalSignedOutServers provides signedOut,
        LocalArtwork provides resolver,
        LocalAppSettings provides settings,
        LocalVideoHost provides videoHost,
        LocalProfileSwitch provides profileSwitch,
    ) {
        Box(Modifier.fillMaxSize().background(if (videoHost.active) Color.Black else LumenColors.Bg)) {
            VideoSurface(videoHost)
            val s = servers
            if (seeded && s != null && settingsLoaded && profilesReady) {
                // a new profile gets a fresh navigation graph; at launch Home waits behind the picker
                if (!launchGate) androidx.compose.runtime.key(activeProfile) {
                    PhoneNav(graph, configured = !s.isEmpty, serverKeys = s.sessions.map { Routes.serverKey(it.server) }.toSet())
                }
                if (pickerOpen && !s.isEmpty) PhoneWhoIsWatching(graph.profiles, ownerServers)
                // a play link from another app: "Play <title>?" first
                PhonePlayLinkAsk(graph)
            }
        }
    }
}

@Composable
private fun PhoneNav(graph: AppGraph, configured: Boolean, serverKeys: Set<String>) {
    val nav = rememberNavController()
    val activity = LocalContext.current as? Activity
    val start = remember { if (configured && !DevFlags.forceOnboarding) Routes.HOME else Routes.ONBOARDING }
    // every server signed out → back to sign-in
    LaunchedEffect(configured) {
        if (!configured && nav.currentDestination?.route != Routes.ONBOARDING) nav.navigate(Routes.ONBOARDING) { popUpTo(0) { inclusive = true } }
    }
    // lumenplay:// links (LumenTV's cards), as on the TV: the target becomes the only entry
    ConsumeDeepLinks(nav, serverKeys)
    val openDetails: (MediaItem) -> Unit = {
        val route = if (it.type == MediaType.COLLECTION) Routes.collection(it) else Routes.details(it)
        nav.navigate(route) { launchSingleTop = true }
    }
    val play: (MediaItem, Long) -> Unit = { item, pos -> nav.navigate(Routes.player(item, pos)) { launchSingleTop = true } }
    // bottom tabs (web phone mode): Movies / Shows / Search / Settings sit one level above Home;
    // switching saves the tab being left and restores the one opened (as the TV's top nav does)
    val openTab: (NavTab) -> Unit = { tab ->
        fun tabRoute(route: String) = nav.navigate(route) {
            popUpTo(Routes.HOME) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
        when (tab) {
            NavTab.HOME -> nav.popBackStack(Routes.HOME, inclusive = false)
            NavTab.MOVIES -> tabRoute(Routes.MOVIES)
            NavTab.SHOWS -> tabRoute(Routes.SHOWS)
            NavTab.FAVORITES -> tabRoute(Routes.FAVORITES)
            NavTab.SEARCH -> tabRoute(Routes.SEARCH)
            NavTab.SETTINGS -> tabRoute(Routes.SETTINGS)
        }
    }
    // a pushed page's search / settings buttons: on top of the page, so Back returns to it
    // (a tab switch pops to Home first)
    val openFromHeader: (NavTab) -> Unit = { t ->
        when (t) {
            NavTab.SEARCH -> nav.navigate(Routes.SEARCH) { launchSingleTop = true }
            NavTab.SETTINGS -> nav.navigate(Routes.SETTINGS) { launchSingleTop = true }
            else -> openTab(t)
        }
    }
    val route = nav.currentBackStackEntryAsState().value?.destination?.route
    val tab = when (route) {
        Routes.HOME -> NavTab.HOME
        Routes.MOVIES -> NavTab.MOVIES
        Routes.SHOWS -> NavTab.SHOWS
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
    CompositionLocalProvider(
        LocalNavTabs provides navTabs(favoritesActive),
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
            PhoneSignIn(onDone = { nav.navigate(Routes.HOME) { popUpTo(Routes.ONBOARDING) { inclusive = true } } })
        }
        composable(Routes.HOME, enterTransition = { fadeIn(tween(Motion.T_DIM)) }, popEnterTransition = { fadeIn(tween(Motion.T_DIM)) }) {
            PhoneHome(viewModel(), onOpen = openDetails, onPlay = play, onOpenServers = { nav.navigate("psettings/${SettingsSection.SERVERS.id}") { launchSingleTop = true } })
        }
        listOf(Routes.MOVIES, Routes.SHOWS, Routes.FAVORITES).forEach { r ->
            composable(
                r,
                arguments = listOf(navArgument(Routes.ARG_KIND) { type = NavType.StringType; defaultValue = r }),
                enterTransition = { fadeIn(tween(Motion.T_DIM)) }, exitTransition = { fadeOut(tween(150)) }, popEnterTransition = { fadeIn(tween(Motion.T_DIM)) },
            ) { PhoneBrowse(viewModel(), onOpen = openDetails, onPlay = play) }
        }
        composable(Routes.SEARCH, enterTransition = { fadeIn(tween(Motion.T_DIM)) }, exitTransition = { fadeOut(tween(150)) }, popEnterTransition = { fadeIn(tween(Motion.T_DIM)) }) {
            PhoneSearch(viewModel(), onOpen = openDetails, onPlay = play, onOpenPerson = { nav.openPersonPage(it) })
        }
        composable(Routes.SETTINGS, enterTransition = { fadeIn(tween(Motion.T_DIM)) }, popEnterTransition = { fadeIn(tween(Motion.T_DIM)) }) {
            PhoneSettingsList(onSection = { s -> nav.navigate("psettings/${s.id}") { launchSingleTop = true } })
        }
        composable(SETTINGS_SECTION, arguments = listOf(navArgument("section") { type = NavType.StringType })) { entry ->
            val id = entry.arguments?.getString("section")
            val section = SettingsSection.entries.firstOrNull { it.id == id } ?: SettingsSection.SERVERS
            PhoneSettingsSection(viewModel(), section, onAddServer = { nav.navigate(Routes.ONBOARDING) { launchSingleTop = true } })
        }
        composable(
            Routes.DETAILS,
            arguments = listOf(navArgument(Routes.ARG_SERVER) { type = NavType.StringType }, navArgument(Routes.ARG_ID) { type = NavType.StringType }),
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
            arguments = listOf(
                navArgument(Routes.ARG_SERVER) { type = NavType.StringType },
                navArgument(Routes.ARG_ID) { type = NavType.StringType },
                navArgument(Routes.ARG_NAME) { type = NavType.StringType; defaultValue = "" },
                navArgument(Routes.ARG_ROLE) { type = NavType.StringType; defaultValue = "" },
            ),
        ) {
            PhonePerson(viewModel(), onOpen = { nav.openDetailsPage(it) }, onPlay = play)
        }
        composable(
            Routes.COLLECTION,
            arguments = listOf(navArgument(Routes.ARG_SERVER) { type = NavType.StringType }, navArgument(Routes.ARG_ID) { type = NavType.StringType }),
        ) {
            PhoneCollection(viewModel(), onOpen = openDetails, onPlay = play)
        }
        composable(
            Routes.PLAYER,
            arguments = listOf(
                navArgument(Routes.ARG_SERVER) { type = NavType.StringType },
                navArgument(Routes.ARG_ID) { type = NavType.StringType },
                navArgument(Routes.ARG_POS) { type = NavType.LongType; defaultValue = 0L },
                navArgument(Routes.ARG_TRAILER) { type = NavType.BoolType; defaultValue = false },
            ),
            enterTransition = { fadeIn(tween(Motion.T_DIM, easing = Motion.EaseIn)) },
        ) { entry ->
            val exit: () -> Unit = { if (nav.previousBackStackEntry == null) activity?.finish() else nav.popBackStack() }
            if (DemoMode.active) {
                // demo mode has no media: the chrome over the title's art (screenshots)
                val key = "${entry.arguments?.getString(Routes.ARG_SERVER)}:${entry.arguments?.getString(Routes.ARG_ID)}"
                val title = remember(key) {
                    graph.snapshot.value?.find(key)?.primary
                        ?: DemoCatalog.playable(entry.arguments?.getString(Routes.ARG_SERVER).orEmpty(), entry.arguments?.getString(Routes.ARG_ID).orEmpty())
                }
                DemoPlayer(title, exit)
            } else PhonePlayer(viewModel(), onExit = exit)
        }
    }
    }
    }
    AnimatedVisibility(
        tab != null, Modifier.align(Alignment.BottomCenter),
        enter = fadeIn(tween(Motion.T_FADE)), exit = fadeOut(tween(Motion.T_FAST)),
    ) {
        CompositionLocalProvider(LocalNavTabs provides navTabs(favoritesActive)) {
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
private fun DemoPlayer(start: MediaItem?, onExit: () -> Unit) {
    val dims = rememberDims()
    // the episode shelf from the demo catalogue (a pick switches the shown title)
    var current by remember(start) { mutableStateOf(start) }
    val item = current
    val scope = rememberCoroutineScope()
    val shelfLoader = remember { EpisodeShelfLoader(scope) }
    LaunchedEffect(item?.key) { val m = item; shelfLoader.reset(m, prefetchMs = 600L) { m?.let(DemoCatalog::showEpisodes) } }
    val shelf by shelfLoader.state.collectAsState()
    // `--ez demo_bright true`: a bright, near-white frame instead of the art (readability check)
    val bright = (LocalContext.current as? Activity)?.intent?.getBooleanExtra("demo_bright", false) == true
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (bright) Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(LumenColors.Text, Color(0xFFE8EEF6), Color(0xFFFFF6E0)))))
        else if (item != null) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            val w = LocalConfiguration.current.screenWidthDp
            PhoneArt(item, item.backdrop ?: item.poster, w.toInt().let { Dp(it.toFloat()) }, Dp(w * 9f / 16f),
                Modifier.fillMaxSize())
        }
        val overlay = (LocalContext.current as? Activity)?.intent?.getStringExtra("demo_overlay")
        var playing by remember { mutableStateOf(true) }
        var zoom by remember { mutableStateOf(false) }
        PlayerChrome(
            ChromeState(
                kind = item?.server?.kind ?: ServerKind.JELLYFIN,
                title = item?.let { Format.cardTitle(it) } ?: "Demo",
                sub = item?.let { metaParts(it).take(2).joinToString(" · ") { p -> p.text } },
                playing = playing,
                positionMs = item?.resumePositionMs?.takeIf { it > 0 } ?: 1_432_000L,
                durationMs = item?.durationMs ?: 6_480_000L,
                chapters = (1..6).map { Chapter(null, it * 1_000_000L, it * 1_000_000L + 1_000_000L) },
                audio = "English" to "7.1",
                tech = TechLine(
                    item?.server?.kind?.label() ?: "Jellyfin",
                    PlayMethod.DIRECT_PLAY, "4K HEVC", "HDR10",
                ),
                zoom = zoom,
            ),
            onBack = onExit, onToggle = { playing = !playing }, onSeek = {}, onAudio = {}, onSubtitles = {}, onSleep = {},
            onZoom = { zoom = it }, pinned = true,
            shelf = shelf, onShelfOpen = shelfLoader::ensure, onEpisode = { current = it },
        ) { _, lift ->
            // `--es demo_overlay skip|next`: the Skip / Up Next overlays (screenshots)
            when (overlay) {
                "skip" -> PhoneSkipButton("Skip intro", lift) {}
                "next" -> if (item != null) PhoneUpNextCard(UpNextUi(item, 10_000L, 6_000L, true), lift, {}, {})
            }
        }
        if (dims.tablet) Unit
    }
    val activity = LocalContext.current as? Activity
    DisposableEffect(activity) {
        if (activity != null) PhoneWindow.player(activity, true)
        onDispose { if (activity != null) PhoneWindow.player(activity, false) }
    }
}
