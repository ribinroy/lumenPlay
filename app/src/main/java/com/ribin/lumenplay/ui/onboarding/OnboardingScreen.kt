package com.ribin.lumenplay.ui.onboarding

import com.ribin.lumenplay.core.store.RecentServers
import com.ribin.lumenplay.core.library.label
import android.app.Application
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ribin.lumenplay.LumenPlayApp
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.data.demo.DemoMode
import com.ribin.lumenplay.ui.components.AmbientGlow
import com.ribin.lumenplay.ui.components.HeaderLogo
import com.ribin.lumenplay.ui.components.LocalNavSound
import com.ribin.lumenplay.ui.components.LumenButton
import com.ribin.lumenplay.ui.components.SelectKeyState
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.settings.AddressSheet
import com.ribin.lumenplay.ui.settings.FieldsSheet
import com.ribin.lumenplay.ui.settings.GlassRow
import com.ribin.lumenplay.ui.settings.MarkTile
import com.ribin.lumenplay.ui.settings.OptionSheet
import com.ribin.lumenplay.ui.settings.PillButton
import com.ribin.lumenplay.ui.settings.RowText
import com.ribin.lumenplay.ui.settings.SK
import com.ribin.lumenplay.ui.settings.SheetOption
import com.ribin.lumenplay.ui.settings.Status
import com.ribin.lumenplay.ui.settings.StatusPill
import com.ribin.lumenplay.ui.settings.connect.CodeState
import com.ribin.lumenplay.ui.settings.connect.CodeTiles
import com.ribin.lumenplay.ui.settings.connect.EmbyConnect
import com.ribin.lumenplay.ui.settings.connect.JellyfinConnect
import com.ribin.lumenplay.ui.settings.connect.JellyfinPassword
import com.ribin.lumenplay.ui.settings.connect.PlexConnect
import com.ribin.lumenplay.ui.settings.connect.ServerChoice
import com.ribin.lumenplay.ui.settings.connect.SuccessMark
import com.ribin.lumenplay.ui.settings.connect.TilesLarge
import com.ribin.lumenplay.ui.settings.connect.WaitingLine
import com.ribin.lumenplay.ui.theme.LocalLightweight
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType
import com.ribin.lumenplay.ui.theme.Motion

/** Both sign-in flows for first run (the same classes as Settings → Servers). */
class OnboardingViewModel(app: Application) : AndroidViewModel(app) {
    private val graph = (app as LumenPlayApp).graph
    val plex = PlexConnect(graph, viewModelScope)
    val jellyfin = JellyfinConnect(graph, viewModelScope)
    var codes by mutableStateOf(false)
        private set

    // debug demo mode: fictional codes and server (no plex.tv, no LAN discovery, no Quick Connect)
    init { if (DemoMode.active) jellyfin.demo(DEMO_JF) else jellyfin.discover(autoStart = false) }

    /** The newest recent Emby server's address ("" = none): pre-fills the Emby form. */
    fun lastEmbyAddress(): String = if (DemoMode.active) "" else EmbyConnect.lastAddress(graph)

    /** Emby: address + user name + password (no link code on Emby). Null = signed in. */
    suspend fun connectEmby(v: List<String>): String? =
        EmbyConnect.connect(graph, v[0], v[1], v[2])

    fun startCodes() {
        codes = true
        newCodes()
    }

    /** Fresh codes for every pane that isn't signed in yet. */
    fun newCodes() {
        if (DemoMode.active) { plex.demo(DEMO_PLEX); jellyfin.demo(DEMO_JF); return }
        if (plex.state.value !is CodeState.Success) plex.start()
        if (jellyfin.state.value !is CodeState.Success) {
            val sel = jellyfin.discovery.value.selected
            if (sel != null) jellyfin.start(sel) else jellyfin.discover(autoStart = true)
        }
    }

    fun back() {
        codes = false
        if (plex.state.value !is CodeState.Success) plex.cancel()
        if (jellyfin.state.value !is CodeState.Success) jellyfin.cancel()
    }
}

private const val DEMO_PLEX = "N687"
private const val DEMO_JF = "427143"

private enum class OnbSheet { SERVERS, ADDRESS, EMBY, JF_PASSWORD, FORGET }

private const val MANUAL = "manual"
private const val FORGET = "forget"

/**
 * First run (mock/onboarding*.png): Plex + Jellyfin + Emby marks → "Connect Plex" / "Connect
 * Jellyfin" → both code panes side by side (Plex PIN at plex.tv/link, Jellyfin Quick
 * Connect — one visual pattern) → "Signed in as …" → Continue to Home. Emby has no link code:
 * its card opens the address / user / password sheet (as in Settings) and goes Home on success.
 */
@Composable
fun OnboardingScreen(onDone: () -> Unit) {
    val vm: OnboardingViewModel = viewModel()
    var sheet by remember { mutableStateOf<OnbSheet?>(null) }
    // "Use a password" gets focus back when its sheet closes (gone after a sign-in: Continue does)
    val passwordButton = remember { FocusRequester() }
    var hadPasswordSheet by remember { mutableStateOf(false) }
    LaunchedEffect(sheet) {
        if (sheet == OnbSheet.JF_PASSWORD) hadPasswordSheet = true
        else if (sheet == null && hadPasswordSheet) { hadPasswordSheet = false; withFrameNanos { }; runCatching { passwordButton.requestFocus() } }
    }
    BackHandler(enabled = vm.codes && sheet == null) { vm.back() }
    Box(Modifier.fillMaxSize().background(LumenColors.Bg)) {
        AmbientGlow(if (vm.codes) Color(0xFF8A6A30) else Color(0xFFC9891E))
        AnimatedContent(
            targetState = vm.codes,
            transitionSpec = { fadeIn(tween(Motion.T_UI)) togetherWith fadeOut(tween(150)) },
            label = "onb",
        ) { codes ->
            Box(Modifier.fillMaxSize()) {
                if (codes) CodesPage(vm, onDone, passwordButton, openSheet = { sheet = it }) else WelcomePage(vm, openEmby = { sheet = OnbSheet.EMBY })
            }
        }
        HeaderLogo()
        when (sheet) {
            OnbSheet.SERVERS -> {
                val d by vm.jellyfin.discovery.collectAsState()
                val anyRecent = d.servers.any { it.recent }
                OptionSheet(
                    "Jellyfin server", if (anyRecent) "Recent servers and the ones answering on your network." else "Servers that answered on your network.",
                    d.servers.map { SheetOption(it.url, it.name, if (it.recent) "${it.address} · ${RecentServers.TAG}" else it.address) } +
                        SheetOption(MANUAL, "Enter address manually") +
                        listOfNotNull(if (anyRecent) SheetOption(FORGET, RecentServers.FORGET) else null),
                    listOfNotNull(d.selected),
                    onPick = { id ->
                        when (id) {
                            MANUAL -> sheet = OnbSheet.ADDRESS
                            FORGET -> sheet = OnbSheet.FORGET
                            else -> vm.jellyfin.select(id)
                        }
                    },
                    onClose = { if (sheet == OnbSheet.SERVERS) sheet = null },
                )
            }
            OnbSheet.FORGET -> {
                val d by vm.jellyfin.discovery.collectAsState()
                OptionSheet(
                    RecentServers.FORGET_TITLE, RecentServers.FORGET_HINT,
                    d.servers.filter { it.recent }.map { SheetOption(it.url, it.name, it.address) },
                    emptyList(),
                    onPick = { url -> vm.jellyfin.forgetRecent(url) },
                    onClose = { if (sheet == OnbSheet.FORGET) sheet = null },
                )
            }
            OnbSheet.ADDRESS -> AddressSheet(
                "Jellyfin server address",
                "Type the address of your Jellyfin server, e.g. 192.168.0.20:8096 or https://jellyfin.example.com.",
                onSubmit = { vm.jellyfin.addManual(it) },
                onClose = { sheet = null },
            )
            OnbSheet.EMBY -> FieldsSheet(
                EmbyConnect.TITLE,
                EmbyConnect.HINT,
                EmbyConnect.fields(vm.lastEmbyAddress()),
                "Connect",
                onSubmit = { v -> vm.connectEmby(v).also { if (it == null) onDone() } },
                onClose = { sheet = null },
            )
            OnbSheet.JF_PASSWORD -> FieldsSheet(
                JellyfinPassword.TITLE,
                JellyfinPassword.HINT,
                JellyfinPassword.fields(),
                JellyfinPassword.SUBMIT,
                onSubmit = { v -> vm.jellyfin.signInWithPassword(v[0], v[1]) },
                onClose = { sheet = null },
            )
            null -> Unit
        }
    }
}

// ------------------------------------------------------------------------------ welcome

@Composable
private fun BoxScope.WelcomePage(vm: OnboardingViewModel, openEmby: () -> Unit) {
    val discovery by vm.jellyfin.discovery.collectAsState()
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    PosterWall(Modifier.align(Alignment.TopEnd))
    Column(Modifier.offset(48.dp, 100.dp).width(560.dp)) {
        Txt("WELCOME TO LUMEN PLAY", LumenType.style(10.sp, FontWeight.Bold, LumenColors.Accent, letterSpacing = 1.2.sp))
        Txt("Connect your libraries", LumenType.style(38.sp, FontWeight.ExtraBold, LumenColors.Text, letterSpacing = (-0.6).sp), Modifier.padding(top = 6.dp))
        Txt(
            "Sign in to Plex, Jellyfin or Emby — or all three. Everything lands in one Home, with one player.",
            LumenType.style(13.sp, FontWeight.Medium, LumenColors.Muted, lineHeight = 19.sp), Modifier.padding(top = 10.dp), maxLines = 2,
        )
    }
    Row(Modifier.offset(48.dp, 262.dp).focusGroup(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        OptionCard(
            ServerKind.PLEX, "Connect Plex", "Enter a short code at\nplex.tv/link — no typing on the TV.",
            LumenColors.Plex, null, Modifier.focusRequester(first),
        ) { vm.startCodes() }
        val found = discovery.servers.count { !it.recent } // on the network: recent ones aren't "found"
        OptionCard(
            ServerKind.JELLYFIN, "Connect Jellyfin", "Approve a Quick Connect code\nfrom any signed-in device.",
            Color(0xFF7A5CD0), if (found > 0) "$found server${if (found == 1) "" else "s"} found" else null, Modifier,
        ) { vm.startCodes() }
        OptionCard(
            ServerKind.EMBY, "Connect Emby", "Sign in once with your Emby\nuser — the password isn't kept.",
            LumenColors.Emby, null, Modifier, onClick = openEmby,
        )
    }
    val later = buildAnnotatedString {
        append("Connect one now and add the others any time in ")
        pushStyle(SpanStyle(color = Color(0xFFCFD6E2), fontWeight = FontWeight.SemiBold)); append("Settings → Servers"); pop()
        append(".")
    }
    BasicText(later, Modifier.offset(48.dp, 446.dp), style = LumenType.style(11.sp, FontWeight.Medium, Color(0xD98A93A6)))
}

/**
 * `.opt` card: frosted glass, a soft brand-tinted glow, mark, title + text. Focus highlights in
 * place (no zoom, nothing moves): crisp white rim, slightly brighter glass, white "go" chevron. Rim / glow are drawn from a
 * cached brush; focus animations are layer / draw-phase only.
 */
@Composable
private fun OptionCard(
    kind: ServerKind, title: String, text: String, glow: Color, found: String?, modifier: Modifier, onClick: () -> Unit,
) {
    val sound = LocalNavSound.current
    var focused by remember { mutableStateOf(false) }
    val keys = remember { SelectKeyState() }
    val rim = animateFloatAsState(if (focused) 1f else 0f, tween(Motion.T_FAST), label = "optRim")
    Box(
        modifier
            .onFocusChanged { val f = it.isFocused; if (f && !focused) sound.play(); focused = f }
            .onKeyEvent { keys.handle(it.nativeKeyEvent, onClick) }
            .focusable()
            .size(236.dp, 156.dp)
            .drawWithCache {
                val cr = CornerRadius(16.dp.toPx())
                val g = Brush.radialGradient(
                    0f to glow.copy(alpha = 0.38f), 0.4f to glow.copy(alpha = 0.18f), 0.7f to glow.copy(alpha = 0.05f), 1f to Color.Transparent,
                    center = Offset(size.width - 45.dp.toPx(), 25.dp.toPx()), radius = 120.dp.toPx(),
                )
                val clip = Path().apply { addRoundRect(RoundRect(0f, 0f, size.width, size.height, cr)) }
                onDrawBehind {
                    val r = rim.value
                    // frosted base: the poster wall behind the right-hand card shouldn't show through
                    // (no backdrop blur on Android 11, so a dark near-opaque fill stands in for it)
                    drawRoundRect(FrostBase, cornerRadius = cr)
                    drawRoundRect(Color.White.copy(alpha = 0.06f + 0.04f * r), cornerRadius = cr)
                    clipPath(clip) { drawRect(g) }
                    drawRoundRect(Color.White.copy(alpha = 0.10f * (1f - r)), cornerRadius = cr, style = Stroke(1.dp.toPx()))
                    if (r > 0f) {
                        val w = 1.5.dp.toPx()
                        drawRoundRect(Color.White.copy(alpha = 0.95f * r), topLeft = Offset(w / 2, w / 2), size = Size(size.width - w, size.height - w), cornerRadius = CornerRadius(cr.x - w / 2), style = Stroke(w))
                    }
                }
            }
            .padding(18.dp),
    ) {
        Column {
            MarkTile(kind, 44.dp)
            Txt(title, LumenType.style(17.sp, FontWeight.ExtraBold, LumenColors.Text, letterSpacing = (-0.2).sp), Modifier.padding(top = 16.dp))
            Txt(text, LumenType.style(11.sp, FontWeight.Medium, LumenColors.Muted, lineHeight = 16.sp), Modifier.padding(top = 4.dp), maxLines = 2)
        }
        if (found != null) StatusPill(found, Status.OK, Modifier.align(Alignment.TopEnd).graphicsLayer { alpha = 1f - rim.value; compositingStrategy = CompositingStrategy.ModulateAlpha })
        Box(
            Modifier.align(Alignment.TopEnd).size(26.dp)
                .graphicsLayer { alpha = rim.value; scaleX = 0.8f + 0.2f * rim.value; scaleY = 0.8f + 0.2f * rim.value; compositingStrategy = CompositingStrategy.ModulateAlpha }
                .background(Color.White, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.size(12.dp)) {
                val s = size.width / 24f
                drawPath(Path().apply { moveTo(9f * s, 5f * s); lineTo(16f * s, 12f * s); lineTo(9f * s, 19f * s) }, LumenColors.OnLight, style = Stroke(3.2f * s, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
    }
}

private val FrostBase = Color(0xFF0B0E15).copy(alpha = 0.86f)

/**
 * Teaser wall (mock `.wall`): 6×4 poster tiles in the mock art's palettes, tilted in
 * perspective and masked to fade in from the left. Static: recorded once into one layer.
 */
@Composable
private fun PosterWall(modifier: Modifier) {
    val lightweight = LocalLightweight.current
    Box(
        modifier
            .offset(x = 60.dp, y = 40.dp)
            .size(560.dp, 520.dp)
            .graphicsLayer {
                rotationY = if (lightweight) 0f else -16f
                rotationZ = 2f
                cameraDistance = 12f * density
                transformOrigin = TransformOrigin(1f, 0.5f)
                alpha = 0.5f
                compositingStrategy = CompositingStrategy.Offscreen
            }
            .drawWithCache {
                val tile = Size(84.dp.toPx(), 126.dp.toPx())
                val cr = CornerRadius(10.dp.toPx())
                val tiles = buildList {
                    var k = 0
                    for (c in 0 until 6) for (r in 0 until 4) {
                        val p = WALL[(k++ * 5 + c) % WALL.size]
                        val tl = Offset(c * 96.dp.toPx(), r * 138.dp.toPx() - (c % 2) * 60.dp.toPx())
                        add(tl to Brush.verticalGradient(p, startY = tl.y, endY = tl.y + tile.height))
                    }
                }
                val maskX = Brush.horizontalGradient(0f to Color.Transparent, 0.35f to Color.Black.copy(alpha = 0.55f), 0.7f to Color.Black)
                val maskY = Brush.verticalGradient(0f to Color.Transparent, 0.22f to Color.Black, 0.7f to Color.Black, 1f to Color.Transparent)
                onDrawBehind {
                    tiles.forEach { (tl, b) -> drawRoundRect(b, topLeft = tl, size = tile, cornerRadius = cr) }
                    drawRect(maskX, blendMode = BlendMode.DstIn)
                    drawRect(maskY, blendMode = BlendMode.DstIn)
                }
            },
    )
}

/** Palettes of the mock's generated art (dunes, hall, moon, city, neon, forest, road…). */
private val WALL: List<List<Color>> = listOf(
    listOf(0xFF3A1C0C, 0xFFC46A28, 0xFFF0A04A, 0xFF7A3A14),
    listOf(0xFFDFE7E4, 0xFF3F6D68, 0xFF1D3B38),
    listOf(0xFF0B0D1A, 0xFF3B2238, 0xFF1A1020),
    listOf(0xFF1A2340, 0xFF6A4A7A, 0xFF0C0F1C),
    listOf(0xFF0B0614, 0xFF2A1030, 0xFFFF5FA8),
    listOf(0xFF4A5A55, 0xFF9DB0A6, 0xFF141C1A),
    listOf(0xFF2B0F1A, 0xFFB4472E, 0xFF3A1A14),
    listOf(0xFF1A0D08, 0xFF8C4A22, 0xFFF0B070),
    listOf(0xFFE0A070, 0xFF3A8AA0, 0xFF14485A),
    listOf(0xFFC8D0D8, 0xFF8090A0, 0xFF2A343E),
    listOf(0xFF14080A, 0xFF6A1018, 0xFF0C0406),
    listOf(0xFF0A0C14, 0xFF2A3A5A, 0xFF0C0E16),
).map { p -> p.map { Color(it) } }

// ------------------------------------------------------------------------------ codes

@Composable
private fun BoxScope.CodesPage(vm: OnboardingViewModel, onDone: () -> Unit, passwordButton: FocusRequester, openSheet: (OnbSheet) -> Unit) {
    val plex by vm.plex.state.collectAsState()
    val jf by vm.jellyfin.state.collectAsState()
    val discovery by vm.jellyfin.discovery.collectAsState()
    val anyDone = plex is CodeState.Success || jf is CodeState.Success
    val bothDone = plex is CodeState.Success && jf is CodeState.Success
    val primary = remember { FocusRequester() }
    // also when Jellyfin signs in after Plex (e.g. from the password sheet): its button is gone
    LaunchedEffect(anyDone, jf is CodeState.Success) { runCatching { primary.requestFocus() } }

    Column(Modifier.offset(48.dp, 50.dp)) {
        Txt("Connect your libraries", LumenType.style(26.sp, FontWeight.ExtraBold, LumenColors.Text, letterSpacing = (-0.3).sp))
        Txt("Use your phone to approve a code, or sign in with your Jellyfin password.", LumenType.style(12.5.sp, FontWeight.Medium, LumenColors.Muted), Modifier.padding(top = 4.dp))
    }
    Row(Modifier.offset(48.dp, 136.dp).width(864.dp).height(310.dp).focusGroup(), horizontalArrangement = Arrangement.spacedBy(22.dp)) {
        Pane(Modifier.weight(1f), ServerKind.PLEX, LumenColors.Plex) {
            PaneHeader(ServerKind.PLEX, if (plex is CodeState.Success) "Signed in" else "Sign in with a link code") {}
            PaneBody(
                plex, ServerKind.PLEX,
                instructions = { Instr("On your phone or computer go to ", "plex.tv/link", " and enter this code.", accent = true) },
                onPick = { vm.plex.pick(it) },
                onRetry = { vm.plex.start() },
            )
        }
        Pane(Modifier.weight(1f), ServerKind.JELLYFIN, Color(0xFF7A5CD0)) {
            val sel = discovery.servers.firstOrNull { it.url == discovery.selected }
            PaneHeader(ServerKind.JELLYFIN, if (jf is CodeState.Success) "Signed in" else "Quick Connect") {
                if (jf !is CodeState.Success) ServerChip(sel?.name, sel?.address, discovery.searching) { openSheet(OnbSheet.SERVERS) }
            }
            if (discovery.selected == null && !discovery.searching && jf == CodeState.Idle) {
                Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    Txt("No Jellyfin server answered on this network.", SK.Body)
                    Spacer(Modifier.height(12.dp))
                    PillButton("Enter address") { openSheet(OnbSheet.ADDRESS) }
                }
                Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0x14FFFFFF)))
                Spacer(Modifier.height(14.dp))
                WaitingLine(null, text = "Waiting for a server…")
            } else PaneBody(
                jf, ServerKind.JELLYFIN,
                instructions = { Instr("On a signed-in device open ", "Jellyfin → Settings → Quick Connect", " (or LumenPlay → Settings → Servers → Sign in a device) and enter this code.", accent = false) },
                onPick = {},
                onRetry = { vm.jellyfin.start() },
            )
        }
    }
    Row(
        Modifier.align(Alignment.BottomEnd).padding(end = 48.dp, bottom = 38.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Jellyfin also takes a user name + password for the selected server (as in the web app)
        val password: @Composable () -> Unit = {
            if (jf !is CodeState.Success && discovery.selected != null) {
                LumenButton(JellyfinPassword.BUTTON, null, Modifier.focusRequester(passwordButton)) { openSheet(OnbSheet.JF_PASSWORD) }
            }
        }
        if (anyDone) {
            if (!bothDone) Txt(
                if (plex is CodeState.Success) "Jellyfin can finish later." else "Plex can finish later.",
                LumenType.style(11.5.sp, FontWeight.Medium, LumenColors.Muted2), Modifier.padding(end = 6.dp),
            )
            password()
            LumenButton("Continue to Home", null, Modifier.focusRequester(primary)) { onDone() }
        } else {
            LumenButton("Get new codes", null, Modifier.focusRequester(primary)) { vm.newCodes() }
            password()
            LumenButton("Back", null) { vm.back() }
        }
    }
}

@Composable
private fun Pane(modifier: Modifier, kind: ServerKind, tint: Color, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxSize().drawWithCache {
            val cr = CornerRadius(18.dp.toPx())
            val g = Brush.radialGradient(
                0f to tint.copy(alpha = 0.22f), 0.45f to tint.copy(alpha = 0.08f), 1f to Color.Transparent,
                center = Offset(if (kind == ServerKind.PLEX) 70.dp.toPx() else size.width * 0.5f, 30.dp.toPx()), radius = 300.dp.toPx(),
            )
            val clip = Path().apply { addRoundRect(RoundRect(0f, 0f, size.width, size.height, cr)) }
            onDrawBehind {
                drawRoundRect(Color(0x0DFFFFFF), cornerRadius = cr)
                clipPath(clip) { drawRect(g) }
                drawRoundRect(Color(0x17FFFFFF), cornerRadius = cr, style = Stroke(1.dp.toPx()))
            }
        }.padding(22.dp),
        content = content,
    )
}

@Composable
private fun PaneHeader(kind: ServerKind, sub: String, trailing: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        MarkTile(kind, 36.dp)
        Column(Modifier.padding(start = 13.dp).weight(1f)) {
            Txt(kind.label(), LumenType.style(17.sp, FontWeight.ExtraBold, LumenColors.Text))
            Txt(sub, LumenType.style(11.sp, FontWeight.Medium, LumenColors.Muted2), Modifier.padding(top = 1.dp))
        }
        trailing()
    }
}

/** Jellyfin server picker chip ("● Living Room NAS 192.168.0.20 ⌄"). */
@Composable
private fun ServerChip(name: String?, address: String?, searching: Boolean, onClick: () -> Unit) {
    Box(Modifier.width(206.dp)) {
        GlassRow(radius = 10.dp, minHeight = 30.dp, onClick = onClick) {
            Box(Modifier.size(6.dp).background(if (name != null) LumenColors.On else SK.Wait, CircleShape))
            Txt(name ?: if (searching) "Searching…" else "Choose server", LumenType.style(11.sp, FontWeight.Bold, LumenColors.Text), Modifier.padding(start = 8.dp).weight(1f, fill = false))
            if (address != null) Txt(address.substringBefore(':'), LumenType.style(9.5.sp, FontWeight.SemiBold, LumenColors.Muted2), Modifier.padding(start = 8.dp))
            Spacer(Modifier.weight(1f))
            Canvas(Modifier.size(9.dp)) {
                val s = size.width / 24f
                drawPath(Path().apply { moveTo(6f * s, 9f * s); lineTo(12f * s, 15f * s); lineTo(18f * s, 9f * s) }, LumenColors.Text2, style = Stroke(3f * s, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
    }
}

@Composable
private fun ColumnScope.PaneBody(
    state: CodeState,
    kind: ServerKind,
    instructions: @Composable () -> Unit,
    onPick: (ServerChoice) -> Unit,
    onRetry: () -> Unit,
) {
    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
        AnimatedContent(targetState = state, contentKey = { it::class }, transitionSpec = { fadeIn(tween(Motion.T_UI)) togetherWith fadeOut(tween(150)) }, label = "pane") { st ->
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                when (st) {
                    is CodeState.Code -> {
                        Txt("YOUR CODE", LumenType.style(10.sp, FontWeight.Bold, Color(0xB3AEB6C4), letterSpacing = 1.4.sp))
                        Spacer(Modifier.height(14.dp))
                        CodeTiles(st.code, TilesLarge)
                        Spacer(Modifier.height(18.dp))
                        instructions()
                    }
                    is CodeState.Success -> SuccessMark(st, kind, 74.dp)
                    is CodeState.PickServer -> {
                        Txt("CHOOSE YOUR SERVER", LumenType.style(10.sp, FontWeight.Bold, Color(0xB3AEB6C4), letterSpacing = 1.4.sp))
                        Spacer(Modifier.height(10.dp))
                        st.servers.take(4).forEach { c ->
                            GlassRow(Modifier.padding(bottom = 6.dp), radius = 10.dp, minHeight = 34.dp, onClick = { onPick(c) }) { RowText(c.name, c.address) }
                        }
                    }
                    is CodeState.Error -> {
                        Txt(st.message, SK.Body.copy(color = SK.Danger, textAlign = TextAlign.Center), maxLines = 3)
                        Spacer(Modifier.height(12.dp))
                        if (st.retry) PillButton("Try again", onClick = onRetry)
                    }
                    CodeState.Loading, CodeState.Idle -> WaitingLine(null, Modifier.width(180.dp), text = "Getting a code…")
                }
            }
        }
    }
    Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0x14FFFFFF)))
    Spacer(Modifier.height(14.dp))
    when (state) {
        is CodeState.Success -> Row(verticalAlignment = Alignment.CenterVertically) {
            Canvas(Modifier.size(13.dp)) { drawCheck(LumenColors.On) }
            Txt("Connected", LumenType.style(11.5.sp, FontWeight.SemiBold, LumenColors.On), Modifier.padding(start = 10.dp).weight(1f))
            Txt(state.detail.split(" · ").getOrNull(1).orEmpty(), LumenType.style(11.sp, FontWeight.SemiBold, LumenColors.Muted2))
        }
        is CodeState.Code -> WaitingLine(state.expiresAtMs, text = "Waiting for you to approve…")
        is CodeState.Error -> WaitingLine(null, text = "Not connected")
        else -> WaitingLine(null, text = "Waiting for you to approve…")
    }
}

private fun DrawScope.drawCheck(c: Color) {
    val s = size.width / 24f
    drawPath(Path().apply { moveTo(4.5f * s, 12.5f * s); lineTo(9.5f * s, 17.5f * s); lineTo(19.5f * s, 6.5f * s) }, c, style = Stroke(3f * s, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

@Composable
private fun Instr(pre: String, bold: String, post: String, accent: Boolean) {
    val t = buildAnnotatedString {
        append(pre)
        pushStyle(SpanStyle(color = if (accent) LumenColors.Accent else LumenColors.Text, fontWeight = FontWeight.Bold)); append(bold); pop()
        append(post)
    }
    BasicText(
        t, Modifier.width(330.dp),
        style = LumenType.style(12.5.sp, FontWeight.Medium, LumenColors.Muted, lineHeight = 19.sp).copy(textAlign = TextAlign.Center),
        maxLines = 3,
    )
}
