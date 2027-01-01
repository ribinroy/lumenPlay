package com.ribin.lumenplay.ui.phone

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import com.ribin.lumenplay.LumenPlayApp
import com.ribin.lumenplay.cast.CastHub
import com.ribin.lumenplay.core.jellyfin.JellyfinAuth
import com.ribin.lumenplay.core.library.label
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.playback.Chapter
import com.ribin.lumenplay.core.playback.PlayMethod
import com.ribin.lumenplay.core.playback.TechLine
import com.ribin.lumenplay.core.player.UpNextUi
import com.ribin.lumenplay.data.demo.DemoCatalog
import com.ribin.lumenplay.data.demo.DemoMode
import com.ribin.lumenplay.ui.components.Format
import com.ribin.lumenplay.ui.components.metaParts
import com.ribin.lumenplay.ui.player.EpisodeShelfLoader
import com.ribin.lumenplay.ui.player.rememberDemoPort
import com.ribin.lumenplay.ui.settings.connect.CodeState
import com.ribin.lumenplay.ui.settings.connect.Discovery
import com.ribin.lumenplay.ui.settings.connect.ServerChoice
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.together.TogetherRules
import com.ribin.lumenplay.ui.together.rememberTogether
import kotlinx.coroutines.flow.MutableStateFlow

/** The title Play opened, from Home's rows or the demo catalogue, with the player chrome over its backdrop (nothing plays). */
@Composable
fun DemoPhonePlayer(serverKey: String, id: String, onExit: () -> Unit, together: Boolean = false) {
    val graph = (LocalContext.current.applicationContext as LumenPlayApp).graph
    val title = remember(serverKey, id) { graph.snapshot.value?.find("$serverKey:$id")?.primary ?: DemoCatalog.playable(serverKey, id) }
        ?.takeIf { graph.kids.gateNow()?.allows(it) != false }
    DemoPlayer(title, onExit, together)
}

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
                together = TogetherRules.chip(group).takeIf { groupRows.isNotEmpty() }, togetherOn = group.active, speedBlocked = group.active, quality = "4K",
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

/** The phone sign-in on fictional codes: nothing goes to plex.tv or the network. */
fun demoSignIn(): SignInModel = DemoSignIn()

/** Debug demo mode (screenshots): the web demo's fictional codes and "Media Room" server. */
private class DemoSignIn : SignInModel {
    override var codes by mutableStateOf(false)
        private set
    private val at = System.currentTimeMillis()
    override val plex = MutableStateFlow<CodeState>(CodeState.Idle)
    override val jellyfin = MutableStateFlow<CodeState>(CodeState.Idle)
    override val discovery = MutableStateFlow(Discovery(
        servers = DemoMode.recentServers.map { ServerChoice(it.name, it.url, it.id, recent = true) } +
            DemoMode.foundServer,
        selected = DemoMode.foundServer.url,
    ))
    override fun startCodes() { codes = true; newCodes() }
    override fun newCodes() {
        plex.value = CodeState.Code(DemoMode.PLEX_CODE, at + 15 * 60_000L)
        jellyfin.value = CodeState.Code(DemoMode.JELLYFIN_CODE, at + 10 * 60_000L)
    }
    override fun back() { codes = false }
    override fun pickPlex(c: ServerChoice) = Unit
    override fun selectJellyfin(url: String) = Unit
    override val lastEmbyAddress = ""
    override fun forgetRecent(url: String) { discovery.value = discovery.value.let { d -> d.copy(servers = d.servers.filterNot { it.recent && it.url == url }) } }
    override suspend fun addJellyfinAddress(raw: String): String? = "Demo mode: no server is contacted."
    override suspend fun jellyfinPassword(user: String, password: String): String? = JellyfinAuth.WRONG_CREDENTIALS
    override suspend fun connectEmby(address: String, user: String, password: String): String? = JellyfinAuth.WRONG_CREDENTIALS
}
