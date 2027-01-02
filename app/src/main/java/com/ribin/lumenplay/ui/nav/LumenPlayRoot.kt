package com.ribin.lumenplay.ui.nav

import com.ribin.lumenplay.core.music.NavSoundRule
import com.ribin.lumenplay.ui.kids.KidsSettingsGate
import com.ribin.lumenplay.ui.components.SilentNavSound
import com.ribin.lumenplay.ui.components.rememberFavoritesUi
import com.ribin.lumenplay.ui.components.LocalFavorites
import com.ribin.lumenplay.LumenPlayApp
import com.ribin.lumenplay.ui.components.navTabs
import com.ribin.lumenplay.ui.components.LocalNavTabs
import androidx.compose.runtime.key
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.focus.FocusRequester
import com.ribin.lumenplay.DevFlags
import com.ribin.lumenplay.data.TitleIndex
import com.ribin.lumenplay.ui.collection.CollectionScreen
import com.ribin.lumenplay.ui.live.LivePlayerScreen
import com.ribin.lumenplay.ui.live.LiveTvScreen
import com.ribin.lumenplay.ui.person.PersonScreen
import com.ribin.lumenplay.ui.person.PersonViewModel
import com.ribin.lumenplay.ui.collection.CollectionViewModel
import com.ribin.lumenplay.ui.components.HeaderStatus
import com.ribin.lumenplay.ui.components.LocalHeaderTabs
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import com.ribin.lumenplay.link.DeepLinks
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.ribin.lumenplay.data.AppGraph
import com.ribin.lumenplay.data.UiFlags
import com.ribin.lumenplay.ui.components.DesignCanvas
import com.ribin.lumenplay.ui.components.HeaderUser
import com.ribin.lumenplay.ui.components.LaunchIntro
import com.ribin.lumenplay.ui.components.LocalNavSound
import com.ribin.lumenplay.ui.components.NavTab
import com.ribin.lumenplay.ui.browse.BrowseScreen
import com.ribin.lumenplay.ui.browse.BrowseViewModel
import com.ribin.lumenplay.ui.components.ProvideSkeletonClock
import com.ribin.lumenplay.ui.profiles.WhoIsWatching
import com.ribin.lumenplay.ui.search.SearchScreen
import com.ribin.lumenplay.ui.search.SearchViewModel
import com.ribin.lumenplay.ui.requests.RequestTitleScreen
import com.ribin.lumenplay.ui.requests.RequestsGate
import com.ribin.lumenplay.ui.requests.RequestsScreen
import com.ribin.lumenplay.ui.search.VoiceSearch
import com.ribin.lumenplay.ui.screensaver.ScreensaverHost
import androidx.compose.ui.draw.drawWithContent
import com.ribin.lumenplay.ui.components.rememberNavSound
import com.ribin.lumenplay.ui.details.DetailsScreen
import com.ribin.lumenplay.ui.details.DetailsViewModel
import com.ribin.lumenplay.ui.home.HomeScreen
import com.ribin.lumenplay.ui.home.HomeViewModel
import com.ribin.lumenplay.ui.onboarding.OnboardingScreen
import com.ribin.lumenplay.data.demo.DemoMode
import com.ribin.lumenplay.ui.player.DemoTvPlayer
import com.ribin.lumenplay.ui.player.PlayerScreen
import com.ribin.lumenplay.ui.player.VideoSurface
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.music.BackToMusic
import com.ribin.lumenplay.ui.music.LocalMusicUi
import com.ribin.lumenplay.ui.music.leadsToMusic
import com.ribin.lumenplay.ui.music.MusicHost
import com.ribin.lumenplay.ui.music.MusicFolderScreen
import com.ribin.lumenplay.ui.music.MusicItemScreen
import com.ribin.lumenplay.ui.music.MusicTabScreen
import com.ribin.lumenplay.ui.music.NowPlayingScreen
import com.ribin.lumenplay.ui.music.rememberMusicUi
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.navigation.NavBackStackEntry
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import com.ribin.lumenplay.ui.together.TogetherHostEffects
import androidx.compose.ui.graphics.Color
import com.ribin.lumenplay.ui.settings.SettingsScreen
import com.ribin.lumenplay.ui.theme.LocalLightweight
import com.ribin.lumenplay.ui.theme.Motion
import com.ribin.lumenplay.ui.update.LocalUpdateCard
import com.ribin.lumenplay.ui.update.UpdateCard
import com.ribin.lumenplay.ui.update.UpdateCardState
import com.ribin.lumenplay.ui.components.requestWhenAttached

/**
 * App root: provides the design canvas, artwork resolver (sessions → header-token image
 * requests), nav chime and lightweight flag, then the navigation graph. Starts at
 * Onboarding when no server is configured (after the debug-only dev seed had its chance).
 */
@Composable
fun LumenPlayRoot(graph: AppGraph) {
    val lightweight by UiFlags.lightweight.collectAsState()
    val soundOn by UiFlags.navSoundEnabled.collectAsState()
    val volume by UiFlags.navSoundVolume.collectAsState()
    val sound = rememberNavSound(soundOn, volume) { graph.musicIfMade?.let { NavSoundRule.silent(it.player) } == true }

    // cold-start intro (not for lumenplay:// links from LumenTV, not after a config change)
    var introShowing by rememberSaveable { mutableStateOf(DeepLinks.pending.value == null) }
    var introSkip by remember { mutableStateOf(false) }

    val switchFocus = remember { FocusRequester() }
    AppRootHost(
        graph, switchFocus,
        extraLocals = arrayOf(LocalNavSound provides sound, LocalLightweight provides lightweight),
    ) { root ->
        // closing the picker without switching: focus goes back to the header avatar
        var pickerWasOpen by remember { mutableStateOf(false) }
        LaunchedEffect(root.pickerOpen) {
            if (root.pickerOpen) { pickerWasOpen = true; return@LaunchedEffect }
            if (!pickerWasOpen) return@LaunchedEffect
            pickerWasOpen = false
            switchFocus.requestWhenAttached(frames = 6)
        }
        val videoHost = root.videoHost
        ProvideSkeletonClock {
        Box(Modifier.fillMaxSize().onPreviewKeyEvent { if (introShowing) { introSkip = true; true } else false }) {
            // full-screen video layer under the (then transparent) design canvas
            VideoSurface(videoHost)
            DesignCanvas(background = if (videoHost.active) Color.Transparent else LumenColors.Bg) {
                val s = root.servers
                // brief: DataStore + seed + settings (black, like the window) — never a flash of
                // the wrong lightweight / sound state
                if (!root.ready || s == null) return@DesignCanvas
                // a new profile gets a fresh navigation graph (its own Home, rows, focus memory);
                // at launch Home waits behind the picker (not even loaded) until someone is picked
                if (!root.launchGate) Box(
                    // while the picker is open nothing behind it takes keys
                    Modifier.fillMaxSize().onPreviewKeyEvent { root.pickerOpen },
                ) {
                    key(root.activeProfile) {
                        AppNav(
                            startAtOnboarding = s.isEmpty || DevFlags.forceOnboarding,
                            configured = !s.isEmpty,
                            videoActive = videoHost.active,
                            serverKeys = s.sessions.map { Routes.serverKey(it.server) }.toSet(),
                            headerUsers = s.users.map { (server, user) -> HeaderUser(server, user) },
                        )
                    }
                }
                if (root.pickerOpen && !s.isEmpty) WhoIsWatching(graph.profiles, root.ownerServers)
                // a play link from another app: "Play <title>?" first
                PlayLinkAsk(graph)
            }
            if (introShowing) LaunchIntro(
                ready = root.ready,
                skip = introSkip,
                onDone = { introShowing = false },
            )
        }
        }
    }
}

@Composable
private fun AppNav(
    startAtOnboarding: Boolean,
    configured: Boolean,
    videoActive: Boolean,
    serverKeys: Set<String>,
    headerUsers: List<HeaderUser>,
) {
    val nav = rememberNavController()
    val start = rememberStartRoute(configured = !startAtOnboarding, forceOnboarding = false)
    val slidePx = with(LocalDensity.current) { 24.dp.roundToPx() }
    AppNavEffects(nav, configured, serverKeys)
    val actions = rememberAppNavActions(nav, settingsTab = false)
    val openDetails = actions.openDetails
    val play = actions.play
    val openTab = actions.openTab
    val openFromHeader = actions.openFromHeader

    // remote mic / search key: allowed everywhere but playback and onboarding; a recognised
    // query (or a device without a recogniser) opens the Search tab
    val entry = nav.currentBackStackEntryAsState().value
    val route = entry?.destination?.route
    LaunchedEffect(route) { VoiceSearch.keyEnabled = route != null && route != Routes.PLAYER && route != Routes.LIVE_PLAYER && route != Routes.ONBOARDING }
    LaunchedEffect(Unit) { VoiceSearch.openRequests.collect { openTab(NavTab.SEARCH) } }

    // ambient screensaver: only on the browsing screens, never with video up
    val screensaverOk = !videoActive && (route == Routes.HOME || route == Routes.MOVIES || route == Routes.SHOWS || route == Routes.FAVORITES)
    // the Favorites nav item shows while some server takes part in favorites
    val graph = (LocalContext.current.applicationContext as LumenPlayApp).graph
    val favorites = graph.favorites
    LockKidsSettings(graph, inSettings = route == null || route == Routes.SETTINGS)
    val favoritesActive by favorites.active.collectAsState()
    val favoritesUi = rememberFavoritesUi(favorites)
    // the Live TV item while a server offers it
    val liveActive by graph.liveTv.active.collectAsState()
    var covered by remember { mutableStateOf(false) }

    val musicActive by graph.music.active.collectAsState()
    val musicUi = rememberMusicUi(graph.music, phone = false, nav)
    val update = remember { UpdateCardState() }

    CompositionLocalProvider(LocalNavTabs provides navTabs(favoritesActive, liveActive, musicActive), LocalMusicUi provides musicUi, LocalUpdateCard provides update, LocalFavorites provides favoritesUi, LocalHeaderTabs provides openFromHeader) {
    Box(Modifier.fillMaxSize()) {
        // fully hidden under the screensaver: skip drawing the screens underneath
        Box(Modifier.fillMaxSize().leadsToMusic(musicUi.bar).drawWithContent { if (!covered) drawContent() }) {
        NavHost(
            navController = nav,
            startDestination = start,
            // defaults: cross-fade (§7 "Top nav tab" / generic); per-route overrides below
            enterTransition = { fadeIn(tween(Motion.T_UI)) },
            exitTransition = { fadeOut(tween(150)) },
            popEnterTransition = { fadeIn(tween(160)) },
            popExitTransition = { fadeOut(tween(184)) },
        ) {
            page(Routes.ONBOARDING) {
                OnboardingScreen(onDone = actions.onboardingDone)
            }
            page(
                Routes.HOME,
                // Home fades out 150 ms under Details / Player; back fades it in (0.8×)
                exitTransition = { fadeOut(tween(150)) },
                popEnterTransition = { fadeIn(tween(184)) },
            ) {
                BackToMusic(musicUi.bar)
                val vm: HomeViewModel = viewModel()
                HomeScreen(
                    vm = vm,
                    onOpenDetails = { openDetails(it.primary) },
                    onPlay = play,
                    onOpenSettings = { nav.navigate(Routes.SETTINGS) { launchSingleTop = true } },
                    onOpenTab = openTab,
                )
            }
            listOf(Routes.MOVIES, Routes.SHOWS, Routes.FAVORITES).forEach { route ->
                page(
                    route,
                    arguments = NavArgs.browseKind(route),
                    // tab content cross-fades 180 ms (§7); under Details it fades out like Home
                    enterTransition = { fadeIn(tween(Motion.T_DIM)) },
                    exitTransition = { fadeOut(tween(150)) },
                    popEnterTransition = { fadeIn(tween(184)) },
                ) {
                    BackToMusic(musicUi.bar)
                    val vm: BrowseViewModel = viewModel()
                    BrowseScreen(vm, onOpenDetails = { openDetails(it.primary) }, onPlay = play, onOpenTab = openTab)
                }
            }
            page(
                Routes.LIVE,
                enterTransition = { fadeIn(tween(Motion.T_DIM)) },
                exitTransition = { fadeOut(tween(150)) },
                popEnterTransition = { fadeIn(tween(184)) },
            ) { LiveTvOnly(graph, nav) { LiveTvScreen(viewModel(), onWatch = actions.watchLive, onOpenTab = openTab) } }
            page(Routes.MUSIC, enterTransition = { menuIn() ?: fadeIn(tween(Motion.T_DIM)) }, exitTransition = { menuOut() ?: fadeOut(tween(150)) }, popEnterTransition = { menuIn() ?: fadeIn(tween(Motion.T_DIM)) }) {
                BackToMusic(musicUi.bar)
                MusicOnly(graph, nav) { MusicTabScreen(viewModel(), musicUi, emptyList(), openTab) }
            }
            page(Routes.MUSIC_ITEM, NavArgs.musicItem, { menuIn() }, { menuOut() }) { MusicOnly(graph, nav) { MusicItemScreen(viewModel(), musicUi, actions.openFromMusic) } }
            page(Routes.MUSIC_FOLDER, NavArgs.musicFolder, { menuIn() }, { menuOut() }) { MusicOnly(graph, nav) { MusicFolderScreen(viewModel(), musicUi, actions.openFromMusic) } }
            composable(
                Routes.MUSIC_PLAYING,
                // it moves by itself, the page under it stays
                enterTransition = { EnterTransition.None }, exitTransition = { ExitTransition.None }, popEnterTransition = { EnterTransition.None }, popExitTransition = { ExitTransition.None },
            ) { entry ->
                MusicOnly(graph, nav) {
                    NowPlayingScreen(
                        musicUi,
                        covered = { runCatching { nav.getBackStackEntry(Routes.MUSIC_PLAYING) }.isSuccess }, onBack = { nav.popBackStack() },
                    )
                }
            }
            page(
                Routes.LIVE_PLAYER,
                arguments = NavArgs.details,
                enterTransition = { fadeIn(tween(Motion.T_DIM, easing = Motion.EaseIn)) },
            ) {
                CompositionLocalProvider(LocalNavSound provides SilentNavSound) {
                    LiveTvOnly(graph, nav) { LivePlayerScreen(viewModel(), onExit = actions.exitPlayer, onHome = actions.playerHome) }
                }
            }
            page(
                Routes.SEARCH,
                enterTransition = { fadeIn(tween(Motion.T_DIM)) },
                exitTransition = { fadeOut(tween(150)) },
                popEnterTransition = { fadeIn(tween(184)) },
            ) {
                BackToMusic(musicUi.bar)
                val vm: SearchViewModel = viewModel()
                SearchScreen(vm, onOpenDetails = { openDetails(it.primary) }, onOpenTab = openTab, onPlay = play,
                    onOpenPersonPage = { ref -> nav.openPersonPage(ref) })
            }
            page(
                Routes.DETAILS,
                arguments = NavArgs.details,
                // Details animates its own backdrop/text entry; the container just fades
                enterTransition = { fadeIn(tween(1)) },
                exitTransition = { fadeOut(tween(Motion.T_DIM, easing = Motion.EaseIn)) },
                popExitTransition = { fadeOut(tween(184)) },
            ) {
                val vm: DetailsViewModel = viewModel()
                // "More like this" / a cast member: a new page on top (not launchSingleTop — that
                // would reuse this entry with the new arguments), so Back returns to this title; a
                // page already in the stack is popped back to instead, the run is capped (ChainNav)
                DetailsScreen(vm, onPlay = play, onOpen = { t ->
                    TitleIndex.put(t)
                    nav.openDetailsPage(t)
                }, onOpenPerson = { ref -> nav.openPersonPage(ref) })
            }
            page(
                Routes.PERSON,
                arguments = NavArgs.person,
                enterTransition = { fadeIn(tween(Motion.T_DIM)) },
                exitTransition = { fadeOut(tween(150)) },
                popEnterTransition = { fadeIn(tween(184)) },
            ) {
                val vm: PersonViewModel = viewModel()
                PersonScreen(vm, onOpenDetails = { nav.openDetailsPage(it) })
            }
            page(
                Routes.COLLECTION,
                arguments = NavArgs.collection,
                enterTransition = { fadeIn(tween(Motion.T_DIM)) },
                exitTransition = { fadeOut(tween(150)) },
                popEnterTransition = { fadeIn(tween(184)) },
            ) {
                val vm: CollectionViewModel = viewModel()
                CollectionScreen(vm, onOpenDetails = { openDetails(it.primary) })
            }
            page(
                Routes.REQUEST_TITLE,
                arguments = NavArgs.requestTitle,
                enterTransition = { fadeIn(tween(1)) },
                exitTransition = { fadeOut(tween(Motion.T_DIM, easing = Motion.EaseIn)) },
                popExitTransition = { fadeOut(tween(184)) },
            ) { RequestsGate(graph) { RequestTitleScreen(viewModel(), onOpenOwned = { TitleIndex.put(it); nav.openDetailsPage(it) }, onOpenRequests = actions.openRequests) } }
            page(
                Routes.REQUESTS,
                enterTransition = { fadeIn(tween(Motion.T_DIM)) },
                exitTransition = { fadeOut(tween(150)) },
                popEnterTransition = { fadeIn(tween(184)) },
            ) { RequestsGate(graph) { RequestsScreen(viewModel(), onOpen = openDetails) } }
            page(
                Routes.SETTINGS,
                // Settings enters from the right: cross-fade 200 ms + 24 dp slide
                enterTransition = { fadeIn(tween(Motion.T_UI)) + slideInHorizontally(tween(Motion.T_UI)) { slidePx } },
                popExitTransition = { fadeOut(tween(160)) + slideOutHorizontally(tween(160)) { slidePx } },
            ) { KidsSettingsGate(graph, onExit = { nav.popBackStack() }) { SettingsScreen(onExit = { nav.popBackStack() }, onOpenRequests = actions.openRequests) } }
            page(
                Routes.PLAYER,
                arguments = NavArgs.player,
                // Details → Player: everything fades to black 180 ms (easeIn); no zoom
                enterTransition = { fadeIn(tween(Motion.T_DIM, easing = Motion.EaseIn)) },
            ) { entry ->
              // the player is silent: no nav chime while moving between the controls over the film
              CompositionLocalProvider(LocalNavSound provides SilentNavSound) {
                // debug demo mode has no media: the OSD + episode shelf over the title's art
                if (DemoMode.active) {
                    DemoTvPlayer(
                        entry.arguments?.getString(Routes.ARG_SERVER).orEmpty(), entry.arguments?.getString(Routes.ARG_ID).orEmpty(),
                        onExit = actions.exitPlayer,
                        together = entry.arguments?.getBoolean(Routes.ARG_TOGETHER) == true,
                    )
                } else {
                // a deep-linked player is the only entry: leaving it returns to LumenTV
                PlayerScreen(
                    viewModel(),
                    onExit = actions.exitPlayer,
                    // sleep timer: straight back to Home (the device then idles normally)
                    onHome = actions.playerHome,
                )
                }
              }
            }
        }
        }
        // The status header (avatars · clock · Wi-Fi) is drawn ONCE here, above the pages, so a
        // page change never re-creates it (it used to cross-fade out and back in with every
        // screen, the new clock blank until the transition ended). Shown on the browsing
        // screens; it fades out for Settings and the player.
        val headerOn = route in HEADER_ROUTES
        val headerA by animateFloatAsState(if (headerOn) 1f else 0f, tween(if (headerOn) 180 else 150), label = "appHeader")
        if (headerA > 0.001f) Box(Modifier.fillMaxSize().graphicsLayer { alpha = headerA }.drawWithContent { if (!covered) drawContent() }) {
            HeaderStatus(headerUsers)
        }
        Box(Modifier.fillMaxSize().drawWithContent { if (!covered) drawContent() }) {
            MusicHost(musicUi, barOk = route != null && route !in NO_BAR, page = entry?.id, tab = route in BACK_TO_MUSIC, rowPage = route == Routes.MUSIC)
        }
        Box(Modifier.fillMaxSize().drawWithContent { if (!covered) drawContent() }) { UpdateCard(update, graph, route, phone = false) }
        TogetherHostEffects(nav, touch = false)
        ScreensaverHost(enabled = screensaverOk, onCovered = { covered = it })
    }
    }
}

/** The Music tab and the pages opened from it stand under the same menu. */
private val MUSIC_MENU = setOf(Routes.MUSIC, Routes.MUSIC_ITEM, Routes.MUSIC_FOLDER)

/** From one of them to another the old page goes only once the new one is nearly there, so the menu, drawn by both, doesn't blink. Null: the usual. */
private fun AnimatedContentTransitionScope<NavBackStackEntry>.sameMenu() = initialState.destination.route in MUSIC_MENU && targetState.destination.route in MUSIC_MENU
private fun AnimatedContentTransitionScope<NavBackStackEntry>.menuIn(): EnterTransition? = if (sameMenu()) fadeIn(tween(160)) else null
private fun AnimatedContentTransitionScope<NavBackStackEntry>.menuOut(): ExitTransition? = if (sameMenu()) fadeOut(tween(90, delayMillis = 90)) else null

/** Screens that show the app-wide status header (not Settings, not the player). */
private val HEADER_ROUTES = setOf(
    Routes.HOME, Routes.MOVIES, Routes.SHOWS, Routes.LIVE, Routes.FAVORITES, Routes.SEARCH, Routes.DETAILS, Routes.COLLECTION, Routes.PERSON, Routes.ONBOARDING,
    Routes.REQUEST_TITLE, Routes.REQUESTS, Routes.MUSIC, Routes.MUSIC_ITEM, Routes.MUSIC_FOLDER, Routes.MUSIC_PLAYING,
)

/** The menu's own pages, where Back goes to the mini player first (not Live TV's guide). */
internal val BACK_TO_MUSIC = setOf(Routes.HOME, Routes.MOVIES, Routes.SHOWS, Routes.FAVORITES, Routes.MUSIC, Routes.SEARCH)

/** Screens without the now-playing bar: a video's, signing in, and Now playing itself. */
internal val NO_BAR = setOf(Routes.PLAYER, Routes.LIVE_PLAYER, Routes.ONBOARDING, Routes.MUSIC_PLAYING)
