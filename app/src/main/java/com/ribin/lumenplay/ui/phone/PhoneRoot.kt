package com.ribin.lumenplay.ui.phone

import com.ribin.lumenplay.ui.nav.LiveTvOnly
import com.ribin.lumenplay.ui.nav.LockKidsSettings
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.zIndex
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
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
import com.ribin.lumenplay.core.prefs.SettingsSection
import com.ribin.lumenplay.data.AppGraph
import com.ribin.lumenplay.data.demo.DemoMode
import com.ribin.lumenplay.ui.nav.AppNavEffects
import com.ribin.lumenplay.ui.nav.AppRootHost
import com.ribin.lumenplay.ui.nav.NavArgs
import com.ribin.lumenplay.ui.nav.rememberAppNavActions
import com.ribin.lumenplay.ui.nav.rememberStartRoute
import com.ribin.lumenplay.ui.nav.Routes
import com.ribin.lumenplay.ui.nav.openDetailsPage
import com.ribin.lumenplay.ui.nav.openPersonPage
import com.ribin.lumenplay.ui.components.NavTab
import com.ribin.lumenplay.ui.components.HeaderUser
import com.ribin.lumenplay.ui.music.LocalMusicUi
import com.ribin.lumenplay.ui.music.MusicHost
import com.ribin.lumenplay.ui.music.MusicFolderScreen
import com.ribin.lumenplay.ui.music.MusicItemScreen
import com.ribin.lumenplay.ui.music.MusicTabScreen
import com.ribin.lumenplay.ui.music.MusicUi
import com.ribin.lumenplay.ui.music.NowPlayingScreen
import com.ribin.lumenplay.ui.music.rememberMusicUi
import com.ribin.lumenplay.ui.nav.MusicOnly
import com.ribin.lumenplay.ui.nav.NO_BAR
import com.ribin.lumenplay.ui.nav.page
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import com.ribin.lumenplay.ui.components.LocalHeaderTabs
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.ui.unit.dp
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.graphics.graphicsLayer
import com.ribin.lumenplay.ui.player.VideoSurface
import com.ribin.lumenplay.ui.requests.RequestsGate
import com.ribin.lumenplay.ui.theme.LumenColors
import androidx.compose.ui.platform.LocalContext
import com.ribin.lumenplay.ui.theme.LocalLightweight
import com.ribin.lumenplay.data.UiFlags
import com.ribin.lumenplay.ui.together.TogetherHostEffects
import com.ribin.lumenplay.ui.theme.Motion
import com.ribin.lumenplay.ui.update.UpdateCard
import com.ribin.lumenplay.ui.update.UpdateCardState
import kotlinx.coroutines.flow.MutableSharedFlow

/**
 * The phone / tablet app root (FormFactor.PHONE): the same graph, view models and routes as
 * the TV's LumenPlayRoot (incl. "Who's watching?"), without the 960×540 canvas, D-pad focus or
 * screensaver. Sign-in → Home → Details → Player.
 */
@Composable
fun PhoneRoot(graph: AppGraph) {
    val switchFocus = remember { FocusRequester() }
    AppRootHost(graph, switchFocus, extraLocals = arrayOf(LocalLightweight provides stillPhone())) { root ->
        val videoHost = root.videoHost
        Box(Modifier.fillMaxSize().background(if (videoHost.active) Color.Black else LumenColors.Bg)) {
            VideoSurface(videoHost)
            val s = root.servers
            if (root.ready && s != null) {
                // a new profile gets a fresh navigation graph; at launch Home waits behind the picker
                if (!root.launchGate) androidx.compose.runtime.key(root.activeProfile) {
                    PhoneNav(graph, configured = !s.isEmpty, serverKeys = s.sessions.map { Routes.serverKey(it.server) }.toSet(), users = s.users.map { (server, user) -> HeaderUser(server, user) })
                }
                if (root.pickerOpen && !s.isEmpty) PhoneWhoIsWatching(graph.profiles, root.ownerServers)
                // a play link from another app: "Play <title>?" first
                PhonePlayLinkAsk(graph)
            }
        }
    }
}

@Composable
private fun PhoneNav(graph: AppGraph, configured: Boolean, serverKeys: Set<String>, users: List<HeaderUser>) {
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
    val entry = nav.currentBackStackEntryAsState().value
    val route = entry?.destination?.route
    val musicUi = rememberMusicUi(graph.music, phone = true, nav)
    val seen = seenRoute(musicUi, nav, route)
    LockKidsSettings(graph, inSettings = route == null || route == Routes.SETTINGS || route == SETTINGS_SECTION)
    val tab = when (seen) {
        Routes.HOME -> NavTab.HOME
        Routes.MOVIES -> NavTab.MOVIES
        Routes.SHOWS -> NavTab.SHOWS
        Routes.LIVE -> NavTab.LIVE
        Routes.MUSIC -> NavTab.MUSIC
        Routes.FAVORITES -> NavTab.FAVORITES
        Routes.SEARCH -> NavTab.SEARCH
        Routes.SETTINGS, SETTINGS_SECTION -> NavTab.SETTINGS
        else -> null
    }
    val root = rememberBackdrop()
    val reselect = remember { MutableSharedFlow<NavTab>(extraBufferCapacity = 1) }
    val barScroll = remember { TabBarScroll() }
    // a new page always shows the bar
    LaunchedEffect(seen) { barScroll.hidden = false }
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
    val musicActive by graph.music.active.collectAsState()
    val update = remember { UpdateCardState() }
    val tabs = navTabs(favoritesActive, liveActive, musicActive)
    CompositionLocalProvider(
        LocalNavTabs provides tabs,
        LocalMusicUi provides musicUi,
        LocalMusicBarSpace provides if (musicUi.bar.shown) 66.dp else 0.dp,
        LocalFavorites provides favoritesUi,
        LocalHeaderTabs provides openFromHeader,
        LocalTabBarSpace provides if (tab != null) TAB_BAR_H + navInset + (if (musicUi.bar.shown) 66.dp else 0.dp) else 0.dp,
        LocalTabReselect provides reselect,
        LocalOpenSheets provides openSheets,
    ) {
    // (the mini player lies between the page and the tab bar: PhoneBar)
    Box(Modifier.zIndex(-2f).fillMaxSize().backdropSource(root).nestedScroll(barScroll.connection)) {
    NavHost(
        nav, startDestination = start,
        enterTransition = { fadeIn(tween(Motion.T_UI)) + slideInHorizontally(tween(260, easing = Motion.EaseOut)) { it / 12 } },
        exitTransition = { fadeOut(tween(150)) },
        popEnterTransition = { fadeIn(tween(Motion.T_UI)) },
        popExitTransition = { fadeOut(tween(Motion.T_FADE)) + slideOutHorizontally(tween(Motion.T_UI, easing = Motion.EaseIn)) { it / 12 } },
    ) {
        page(Routes.ONBOARDING) {
            PhoneSignIn(onDone = actions.onboardingDone)
        }
        page(Routes.HOME, enterTransition = { fadeIn(tween(Motion.T_DIM)) }, popEnterTransition = { fadeIn(tween(Motion.T_DIM)) }) {
            PhoneHome(viewModel(), onOpen = openDetails, onPlay = play, onOpenServers = { nav.navigate("psettings/${SettingsSection.SERVERS.id}") { launchSingleTop = true } })
        }
        listOf(Routes.MOVIES, Routes.SHOWS, Routes.FAVORITES).forEach { r ->
            page(
                r,
                arguments = NavArgs.browseKind(r),
                enterTransition = { fadeIn(tween(Motion.T_DIM)) }, exitTransition = { fadeOut(tween(150)) }, popEnterTransition = { fadeIn(tween(Motion.T_DIM)) },
            ) { PhoneBrowse(viewModel(), onOpen = openDetails, onPlay = play) }
        }
        page(Routes.LIVE, enterTransition = { fadeIn(tween(Motion.T_DIM)) }, exitTransition = { fadeOut(tween(150)) }, popEnterTransition = { fadeIn(tween(Motion.T_DIM)) }) {
            LiveTvOnly(graph, nav) { PhoneLiveTv(viewModel(), onWatch = actions.watchLive) }
        }
        page(Routes.MUSIC, enterTransition = { fadeIn(tween(Motion.T_DIM)) }, exitTransition = { fadeOut(tween(150)) }, popEnterTransition = { fadeIn(tween(Motion.T_DIM)) }) {
            MusicOnly(graph, nav) { MusicTabScreen(viewModel(), musicUi, users, openTab) }
        }
        musicPages(graph, nav, musicUi)
        page(Routes.LIVE_PLAYER, arguments = NavArgs.details, enterTransition = { fadeIn(tween(Motion.T_DIM, easing = Motion.EaseIn)) }) {
            LiveTvOnly(graph, nav) { PhoneLivePlayer(viewModel(), onExit = actions.exitPlayer, onHome = actions.playerHome) }
        }
        page(Routes.SEARCH, enterTransition = { fadeIn(tween(Motion.T_DIM)) }, exitTransition = { fadeOut(tween(150)) }, popEnterTransition = { fadeIn(tween(Motion.T_DIM)) }) {
            PhoneSearch(viewModel(), onOpen = openDetails, onPlay = play, onOpenPerson = { nav.openPersonPage(it) })
        }
        page(Routes.SETTINGS, enterTransition = { fadeIn(tween(Motion.T_DIM)) }, popEnterTransition = { fadeIn(tween(Motion.T_DIM)) }) {
            PhoneKidsGate(graph, onExit = { nav.popBackStack() }) {
                PhoneSettingsList(onSection = { s -> nav.navigate("psettings/${s.id}") { launchSingleTop = true } })
            }
        }
        page(SETTINGS_SECTION, arguments = listOf(navArgument("section") { type = NavType.StringType })) { entry ->
            val id = entry.arguments?.getString("section")
            val section = SettingsSection.entries.firstOrNull { it.id == id } ?: SettingsSection.SERVERS
            PhoneKidsGate(graph, onExit = { nav.popBackStack() }) {
                PhoneSettingsSection(viewModel(), section, onAddServer = { nav.navigate(Routes.ONBOARDING) { launchSingleTop = true } }, onOpenRequests = actions.openRequests)
            }
        }
        page(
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
        page(
            Routes.PERSON,
            arguments = NavArgs.person,
        ) {
            PhonePerson(viewModel(), onOpen = { nav.openDetailsPage(it) }, onPlay = play)
        }
        page(
            Routes.COLLECTION,
            arguments = NavArgs.collection,
        ) {
            PhoneCollection(viewModel(), onOpen = openDetails, onPlay = play)
        }
        page(Routes.REQUEST_TITLE, arguments = NavArgs.requestTitle) {
            RequestsGate(graph) { PhoneRequestTitle(viewModel(), onOpenOwned = { TitleIndex.put(it); nav.openDetailsPage(it) }, onOpenRequests = actions.openRequests) }
        }
        page(Routes.REQUESTS) { RequestsGate(graph) { PhoneRequests(viewModel(), onOpen = openDetails) } }
        page(
            Routes.PLAYER,
            arguments = NavArgs.player,
            enterTransition = { fadeIn(tween(Motion.T_DIM, easing = Motion.EaseIn)) },
        ) { entry ->
            val exit = actions.exitPlayer
            if (DemoMode.active) {
                // demo mode has no media: the chrome over the title's art (screenshots)
                DemoPhonePlayer(
                    entry.arguments?.getString(Routes.ARG_SERVER).orEmpty(), entry.arguments?.getString(Routes.ARG_ID).orEmpty(), exit,
                    together = entry.arguments?.getBoolean(Routes.ARG_TOGETHER) == true,
                )
            } else PhonePlayer(viewModel(), onExit = exit)
        }
    }
    }
    }
    UpdateCard(update, graph, route, phone = true, away = openSheets.intValue > 0)
    TogetherHostEffects(nav, touch = true)
    // "Casting to …" above the tab bar (not over the player: it has its own Cast button)
    if (route != Routes.PLAYER && route != Routes.LIVE_PLAYER) CastMiniController(cast, bottom = (if (tab != null) TAB_BAR_H + 8.dp else 12.dp) + (if (musicUi.bar.shown) 66.dp else 0.dp) + navInset)
    if (route != Routes.PLAYER && route != Routes.LIVE_PLAYER) CastSheet(cast)
    AnimatedVisibility(
        tab != null, Modifier.align(Alignment.BottomCenter),
        enter = fadeIn(tween(Motion.T_FADE)), exit = fadeOut(tween(Motion.T_FAST)),
    ) {
        CompositionLocalProvider(LocalNavTabs provides tabs) {
            TabBar(
                tab, root,
                onTab = { t -> if (t == tab) { barScroll.hidden = false; reselect.tryEmit(t) } else openTab(t) },
                modifier = Modifier.graphicsLayer { translationY = size.height * maxOf(hide, musicUi.bar.tabsAway) },
            )
        }
    }
    // the tab bar slides away while scrolling: music's bar comes down to its place; an open sheet has the whole edge
    val sheet by animateFloatAsState(if (openSheets.intValue > 0) 1f else 0f, tween(Motion.T_DIM), label = "musicAway")
    CompositionLocalProvider(LocalOpenSheets provides openSheets) {
        MusicHost(musicUi, barOk = seen != null && seen !in NO_BAR, page = entry?.id, bottom = navInset + (if (tab != null) TAB_BAR_H * (1f - hide) else 2.dp), away = sheet)
    }
    }
}

/** No movement on this phone: Lightweight mode, or the phone's own animations are off. */
@Composable
internal fun stillPhone(): Boolean {
    val lightweight by UiFlags.lightweight.collectAsState()
    val resolver = LocalContext.current.contentResolver
    val still = remember { android.provider.Settings.Global.getFloat(resolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
    return lightweight || still
}

/** The page the bars go by, at [route]: while a finger pulls Now playing up, the page under it stays as it is, tabs and all. */
@Composable
internal fun seenRoute(ui: MusicUi, nav: NavHostController, route: String?): String? {
    return if (ui.bar.hand != null && route == Routes.MUSIC_PLAYING) nav.previousBackStackEntry?.destination?.route else route
}

/** What the Music tab leads to. */
internal fun NavGraphBuilder.musicPages(graph: AppGraph, nav: NavHostController, musicUi: MusicUi) {
    page(Routes.MUSIC_ITEM, arguments = NavArgs.musicItem) { MusicOnly(graph, nav) { MusicItemScreen(viewModel(), musicUi) } }
    page(Routes.MUSIC_FOLDER, arguments = NavArgs.musicFolder) { MusicOnly(graph, nav) { MusicFolderScreen(viewModel(), musicUi) } }
    composable(
        Routes.MUSIC_PLAYING,
        // it moves by itself, the page under it stays
        enterTransition = { EnterTransition.None }, exitTransition = { ExitTransition.None }, popEnterTransition = { EnterTransition.None }, popExitTransition = { ExitTransition.None },
    ) {
        MusicOnly(graph, nav) {
            NowPlayingScreen(
                musicUi,
                covered = { runCatching { nav.getBackStackEntry(Routes.MUSIC_PLAYING) }.isSuccess }, onBack = { nav.popBackStack() },
            )
        }
    }
}

/** A Settings section page on phones (the TV shows sections side by side instead). */
internal const val SETTINGS_SECTION = "psettings/{section}"
