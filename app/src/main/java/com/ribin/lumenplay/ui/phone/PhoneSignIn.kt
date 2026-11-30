package com.ribin.lumenplay.ui.phone

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ribin.lumenplay.R
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.onboarding.OnboardingViewModel
import com.ribin.lumenplay.ui.settings.MarkTile
import com.ribin.lumenplay.ui.settings.Spinner
import com.ribin.lumenplay.ui.settings.connect.CodeState
import com.ribin.lumenplay.ui.settings.connect.CodeTiles
import com.ribin.lumenplay.ui.settings.connect.Discovery
import com.ribin.lumenplay.core.jellyfin.JellyfinAuth
import com.ribin.lumenplay.ui.settings.connect.JellyfinPassword
import com.ribin.lumenplay.ui.settings.connect.ServerChoice
import com.ribin.lumenplay.ui.settings.connect.SuccessMark
import com.ribin.lumenplay.ui.settings.connect.TileSpec
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Code tiles at the web phone mode's size (`.tiles span` 42 × 58, 30 px, radius 12). */
private val TilesPhone = TileSpec(42.dp, 58.dp, 7.dp, 30.sp, 12.dp)

private enum class Sheet { NONE, EMBY, JF_PASSWORD, JF_SERVERS, JF_ADDRESS }

/**
 * First run / "Add a server" on phones — the web app's phone-mode onboarding: Welcome (three
 * glass connect cards with the server marks) → the code page (Plex + Jellyfin panes with the
 * big code tiles, which server the Jellyfin code is for, "Use a password"), Emby and the
 * password in bottom sheets. The sign-in logic is the TV's (OnboardingViewModel, ConnectFlows).
 */
@Composable
fun PhoneSignIn(onDone: () -> Unit) {
    // debug demo mode: fictional codes and server, nothing goes to plex.tv or the network
    val model: SignInModel = if (com.ribin.lumenplay.data.demo.DemoMode.active) remember { DemoSignIn() }
    else { val vm: OnboardingViewModel = viewModel(); remember(vm) { VmSignIn(vm) } }
    PhoneSignIn(model, onDone)
}

/** What the phone sign-in screen drives: the TV's flows ([VmSignIn]) or the demo ([DemoSignIn]). */
interface SignInModel {
    val codes: Boolean
    val plex: StateFlow<CodeState>
    val jellyfin: StateFlow<CodeState>
    val discovery: StateFlow<Discovery>
    fun startCodes()
    fun newCodes()
    fun back()
    fun pickPlex(c: ServerChoice)
    fun selectJellyfin(url: String)
    suspend fun addJellyfinAddress(raw: String): String?
    /** Jellyfin user name + password on the selected server (JellyfinConnect.signInWithPassword). Null = signed in. */
    suspend fun jellyfinPassword(user: String, password: String): String?
    suspend fun connectEmby(address: String, user: String, password: String): String?
}

/** The real flows: the TV's OnboardingViewModel (PlexConnect / JellyfinConnect / EmbyConnect). */
class VmSignIn(private val vm: OnboardingViewModel) : SignInModel {
    override val codes get() = vm.codes
    override val plex get() = vm.plex.state
    override val jellyfin get() = vm.jellyfin.state
    override val discovery get() = vm.jellyfin.discovery
    override fun startCodes() = vm.startCodes()
    override fun newCodes() = vm.newCodes()
    override fun back() = vm.back()
    override fun pickPlex(c: ServerChoice) = vm.plex.pick(c)
    override fun selectJellyfin(url: String) = vm.jellyfin.select(url)
    override suspend fun addJellyfinAddress(raw: String) = vm.jellyfin.addManual(raw)
    override suspend fun jellyfinPassword(user: String, password: String) = vm.jellyfin.signInWithPassword(user, password)
    override suspend fun connectEmby(address: String, user: String, password: String) = vm.connectEmby(listOf(address, user, password))
}

/** Debug demo mode (screenshots): the web demo's fictional codes and "Media Room" server. */
class DemoSignIn : SignInModel {
    override var codes by mutableStateOf(false)
        private set
    private val at = System.currentTimeMillis()
    override val plex = MutableStateFlow<CodeState>(CodeState.Idle)
    override val jellyfin = MutableStateFlow<CodeState>(CodeState.Idle)
    override val discovery = MutableStateFlow(Discovery(servers = listOf(ServerChoice("Media Room", "http://192.168.0.20:8096", "demo-jellyfin")), selected = "http://192.168.0.20:8096"))
    override fun startCodes() { codes = true; newCodes() }
    override fun newCodes() {
        plex.value = CodeState.Code("N687", at + 15 * 60_000L)
        jellyfin.value = CodeState.Code("427143", at + 10 * 60_000L)
    }
    override fun back() { codes = false }
    override fun pickPlex(c: ServerChoice) = Unit
    override fun selectJellyfin(url: String) = Unit
    override suspend fun addJellyfinAddress(raw: String): String? = "Demo mode: no server is contacted."
    override suspend fun jellyfinPassword(user: String, password: String): String? = JellyfinAuth.WRONG_CREDENTIALS
    override suspend fun connectEmby(address: String, user: String, password: String): String? = JellyfinAuth.WRONG_CREDENTIALS
}

@Composable
private fun PhoneSignIn(vm: SignInModel, onDone: () -> Unit) {
    var sheet by rememberSaveable { mutableStateOf(Sheet.NONE) }
    val plex by vm.plex.collectAsState()
    val jf by vm.jellyfin.collectAsState()
    val discovery by vm.discovery.collectAsState()
    val ctx = LocalContext.current
    val tint = when {
        jf is CodeState.Success || plex is CodeState.Success -> LumenColors.On
        else -> LumenColors.Plex
    }
    // a password sign-in that worked closes its sheet (the pane shows the success)
    LaunchedEffect(jf) { if (jf is CodeState.Success && sheet == Sheet.JF_PASSWORD) sheet = Sheet.NONE }

    val amb = rememberBackdrop()
    val page = rememberBackdrop()
    Box(Modifier.fillMaxSize().background(LumenColors.Bg)) {
      androidx.compose.runtime.CompositionLocalProvider(LocalPageBackdrop provides amb, LocalScreenBackdrop provides page) {
       Box(Modifier.fillMaxSize().backdropSource(page)) {
        PhoneAmbient(tint, Modifier.backdropSource(amb))
        AnimatedContent(vm.codes, transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(160)) }, label = "onbPage") { codes ->
            if (!codes) Welcome(
                onPick = { k -> if (k == ServerKind.EMBY) sheet = Sheet.EMBY else vm.startCodes() },
            ) else CodesPage(
                plex = plex, jf = jf, discovery = discovery,
                onOpenLink = { runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(PLEX_LINK)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } },
                onPickPlexServer = vm::pickPlex,
                onServerChip = { sheet = Sheet.JF_SERVERS },
                onPassword = { sheet = Sheet.JF_PASSWORD },
                onRetry = vm::newCodes,
                onBack = vm::back,
                onDone = onDone,
            )
        }
       }
        // fixed header: the logo over a fading band (the page scrolls under it)
        Box(
            Modifier.fillMaxWidth()
                .background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color(0xF205070D), Color(0xB305070D), Color.Transparent)))
                .windowInsetsPadding(WindowInsets.safeDrawing.only(androidx.compose.foundation.layout.WindowInsetsSides.Top))
                .height(64.dp),
        ) {
            Image(
                painterResource(R.drawable.logo_mark), contentDescription = "LumenPlay",
                modifier = Modifier.padding(start = 16.dp).align(Alignment.CenterStart).size(36.dp),
            )
        }
        Sheets(sheet, { sheet = it }, vm, discovery, onEmbyDone = onDone)
      }
    }
}

private const val PLEX_LINK = "https://plex.tv/link"

// ── Welcome ────────────────────────────────────────────────────────────────────────────

@Composable
private fun Welcome(onPick: (ServerKind) -> Unit) {
    Column(
        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp).padding(top = 64.dp, bottom = 24.dp),
    ) {
        // heading + cards stay together, a little above the middle of a tall screen
        Spacer(Modifier.weight(0.45f))
        Column(Modifier.widthIn(max = 640.dp)) {
            Txt("WELCOME TO LUMENPLAY", PT.Eyebrow)
            Txt("Connect your libraries", PT.H1, Modifier.padding(top = 8.dp), maxLines = 2)
            Txt(
                "Sign in to Plex, Jellyfin or Emby — or all three. Everything lands in one Home, with one player.",
                PT.Lead, Modifier.padding(top = 10.dp), maxLines = 4,
            )
        }
        Spacer(Modifier.height(28.dp))
        Column(Modifier.widthIn(max = 640.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            OptCard(ServerKind.PLEX, "Connect Plex", "Enter a short code at plex.tv/link — no password typed here.", onPick)
            OptCard(ServerKind.JELLYFIN, "Connect Jellyfin", "Approve a Quick Connect code from any signed-in device, or use a password.", onPick)
            OptCard(ServerKind.EMBY, "Connect Emby", "Sign in once with your Emby user — the password isn't kept.", onPick)
        }
        val foot = buildAnnotatedString {
            append("Connect one now and add the others any time in ")
            withStyle(SpanStyle(color = LumenColors.Text, fontWeight = FontWeight.Bold)) { append("Settings → Servers") }
            append(".")
        }
        BasicText(foot, Modifier.padding(top = 20.dp, start = 2.dp), style = PT.Body)
        Spacer(Modifier.weight(1f))
    }
}

/** `.opt` — mark tile | title + text | white go circle; the server's glow from the right. */
@Composable
private fun OptCard(kind: ServerKind, title: String, text: String, onPick: (ServerKind) -> Unit) {
    Row(
        Modifier
            .press(0.98f) { onPick(kind) }
            .fillMaxWidth()
            .defaultMinSize(minHeight = 92.dp)
            .glass(20.dp, tintOf(kind), glowRadius = 260.dp, glowX = 0.82f, glowY = 40.dp, strength = 0.38f, base = Color(0x0FFFFFFF), under = Color(0xDB0B0E15))
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MarkTile(kind, size = 48.dp)
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Txt(title, PT.OptTitle)
            Txt(text, PT.OptText, Modifier.padding(top = 2.dp), maxLines = 3)
        }
        Box(Modifier.size(32.dp).background(Color.White, CircleShape), contentAlignment = Alignment.Center) {
            GlyphIcon(Glyph.CHEVRON, LumenColors.OnLight, size = 16.dp, stroke = 2.6.dp)
        }
    }
}

// ── the code page ──────────────────────────────────────────────────────────────────────

@Composable
private fun CodesPage(
    plex: CodeState,
    jf: CodeState,
    discovery: Discovery,
    onOpenLink: () -> Unit,
    onPickPlexServer: (ServerChoice) -> Unit,
    onServerChip: () -> Unit,
    onPassword: () -> Unit,
    onRetry: () -> Unit,
    onBack: () -> Unit,
    onDone: () -> Unit,
) {
    val anySuccess = plex is CodeState.Success || jf is CodeState.Success
    Column(
        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp).padding(top = 64.dp, bottom = 28.dp),
    ) {
        Txt("Connect your libraries", PT.H2)
        Txt("Approve with a code — no password is typed here.", PT.Body, Modifier.padding(top = 6.dp), maxLines = 2)
        Spacer(Modifier.height(18.dp))
        Pane(ServerKind.PLEX, "Plex", "Sign in with a link code", plex, onRetry, onPickPlexServer) { st ->
            if (st is CodeState.Code) {
                Instr(buildAnnotatedString {
                    append("On your phone or computer go to ")
                    withStyle(SpanStyle(color = LumenColors.Accent, fontWeight = FontWeight.Bold)) { append("plex.tv/link") }
                    append(" and enter this code.")
                })
                PillBtn(
                    "Open plex.tv/link", Modifier.padding(top = 16.dp), height = 52.dp,
                    trailing = { GlyphIcon(Glyph.EXTERNAL, LumenColors.Accent, size = 18.dp) }, onClick = onOpenLink,
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        Pane(
            ServerKind.JELLYFIN, "Jellyfin", "Quick Connect", jf, onRetry, {},
            chip = { ServerChip(discovery, jf, onServerChip) },
            footer = { st ->
                if (st !is CodeState.Success) PillBtn(
                    "Use a password", Modifier.fillMaxWidth().padding(top = 14.dp), height = 52.dp,
                    leading = { GlyphIcon(Glyph.KEY, LumenColors.Accent, size = 20.dp) }, onClick = onPassword,
                )
            },
        ) { st ->
            if (st is CodeState.Code) Instr(buildAnnotatedString {
                append("On a signed-in device open ")
                withStyle(SpanStyle(color = LumenColors.Text, fontWeight = FontWeight.Bold)) { append("Jellyfin → Settings → Quick Connect") }
                append(" and enter this code.")
            })
            if (st == CodeState.Idle && !discovery.searching && discovery.servers.isEmpty()) {
                Txt("No Jellyfin server found on this network.", PT.Body.copy(textAlign = TextAlign.Center), Modifier.padding(top = 8.dp), maxLines = 2)
                PillBtn("Enter its address", Modifier.padding(top = 14.dp), onClick = onServerChip)
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 18.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (anySuccess) {
                LumenBtn("Back", Modifier.weight(1f), onClick = onBack)
                LumenBtn("Continue", Modifier.weight(1f), primary = true, onClick = onDone)
            } else {
                LumenBtn("Get new codes", Modifier.weight(1f), onClick = onRetry)
                LumenBtn("Back", Modifier.weight(1f), onClick = onBack)
            }
        }
    }
}

@Composable
private fun Instr(text: androidx.compose.ui.text.AnnotatedString) {
    BasicText(text, Modifier.padding(top = 16.dp).widthIn(max = 440.dp), style = PT.Instr.copy(textAlign = TextAlign.Center))
}

/** `.pane` — glass with the server's glow; head, optional chip, state body, waiting footer. */
@Composable
private fun Pane(
    kind: ServerKind,
    title: String,
    sub: String,
    st: CodeState,
    onRetry: () -> Unit,
    onPick: (ServerChoice) -> Unit,
    chip: (@Composable () -> Unit)? = null,
    footer: @Composable (CodeState) -> Unit = {},
    codeExtra: @Composable (CodeState) -> Unit,
) {
    Column(Modifier.fillMaxWidth().glass(22.dp, tintOf(kind), glowRadius = 300.dp, glowX = 0.15f, glowY = 30.dp, strength = 0.2f).padding(18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            MarkTile(kind, size = 44.dp)
            Column(Modifier.padding(start = 14.dp)) {
                Txt(title, PT.PaneTitle)
                Txt(sub, PT.PaneSub, Modifier.padding(top = 1.dp))
            }
        }
        chip?.invoke()
        Box(Modifier.fillMaxWidth().heightIn(min = 180.dp).padding(vertical = 18.dp), contentAlignment = Alignment.Center) {
            AnimatedContent(st::class, transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(120)) }, label = "pane") { _ ->
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    when (st) {
                        CodeState.Idle, CodeState.Loading -> Spinner(size = 26.dp)
                        is CodeState.Code -> {
                            Txt("YOUR CODE", PT.Label)
                            CodeTiles(st.code, TilesPhone, Modifier.padding(top = 12.dp))
                            codeExtra(st)
                        }
                        is CodeState.PickServer -> {
                            Txt("CHOOSE A SERVER", PT.Label)
                            st.servers.forEach { s -> PickRow(s) { onPick(s) } }
                        }
                        is CodeState.Success -> SuccessMark(st, kind, 88.dp)
                        is CodeState.Error -> {
                            Txt(st.message, PT.Body.copy(color = Color(0xFFFF8A80), textAlign = TextAlign.Center), maxLines = 4)
                            if (st.retry) PillBtn("Try again", Modifier.padding(top = 14.dp), onClick = onRetry)
                        }
                    }
                    if (st == CodeState.Idle) codeExtra(st)
                }
            }
        }
        if (st is CodeState.Code) {
            Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0x14FFFFFF)))
            Row(Modifier.fillMaxWidth().padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Spinner(size = 18.dp)
                Txt("Waiting for you to approve…", PT.Waiting, Modifier.padding(start = 10.dp).weight(1f))
                ExpiresPhone(st.expiresAtMs)
            }
        }
        footer(st)
    }
}

@Composable
private fun ExpiresPhone(at: Long) {
    val left by androidx.compose.runtime.produceState(((at - System.currentTimeMillis()) / 1000).coerceAtLeast(0), at) {
        while (true) { value = ((at - System.currentTimeMillis()) / 1000).coerceAtLeast(0); kotlinx.coroutines.delay(1000) }
    }
    Txt("expires ${left / 60}:${(left % 60).toString().padStart(2, '0')}", PT.Small)
}

/** `.server-chip` — which server the Jellyfin code is for; tap to pick another / type one. */
@Composable
private fun ServerChip(d: Discovery, st: CodeState, onClick: () -> Unit) {
    val sel = d.servers.firstOrNull { it.url == d.selected }
    Row(
        Modifier.padding(top = 12.dp).fillMaxWidth().press(0.98f, onClick = onClick).heightIn(min = 48.dp)
            .glass(14.dp, base = Color(0x0AFFFFFF)).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val ok = sel != null && st !is CodeState.Error
        Box(Modifier.size(9.dp).background(if (ok) LumenColors.On else Color(0xFFE7B24A), CircleShape))
        when {
            sel != null -> {
                Txt(sel.name, PT.Button.copy(color = LumenColors.Text, fontSize = 15.sp), Modifier.padding(start = 10.dp))
                Txt(sel.address.substringBefore(':'), PT.Small, Modifier.padding(start = 10.dp).weight(1f))
            }
            d.searching -> Txt("Looking for servers…", PT.Small, Modifier.padding(start = 10.dp).weight(1f))
            else -> Txt("Choose a server", PT.Button.copy(color = LumenColors.Text, fontSize = 15.sp), Modifier.padding(start = 10.dp).weight(1f))
        }
        GlyphIcon(Glyph.CHEVRON_DOWN, LumenColors.Text2, size = 16.dp)
    }
}

@Composable
private fun PickRow(s: ServerChoice, onClick: () -> Unit) {
    Row(
        Modifier.padding(top = 10.dp).fillMaxWidth().press(0.98f, onClick = onClick).heightIn(min = 52.dp)
            .glass(14.dp, base = Color(0x0AFFFFFF)).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Txt(s.name, PT.Button.copy(color = LumenColors.Text, fontSize = 15.sp))
            Txt(s.address, PT.Small)
        }
        GlyphIcon(Glyph.CHEVRON, LumenColors.Muted, size = 16.dp)
    }
}

// ── sheets ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun Sheets(
    sheet: Sheet,
    set: (Sheet) -> Unit,
    vm: SignInModel,
    discovery: Discovery,
    onEmbyDone: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val close = { set(Sheet.NONE) }

    // Emby: address, user, password (used once)
    var eAddr by rememberSaveable { mutableStateOf("") }
    var eUser by rememberSaveable { mutableStateOf("") }
    var ePass by remember { mutableStateOf("") }
    var eErr by remember { mutableStateOf<String?>(null) }
    var eBusy by remember { mutableStateOf(false) }
    PhoneSheet(sheet == Sheet.EMBY, "Connect Emby", close) {
        PhoneField("Server address", eAddr, { eAddr = it }, "192.168.0.20:8096", keyboard = KeyboardType.Uri)
        PhoneField("User name", eUser, { eUser = it }, "user")
        PhoneField("Password", ePass, { ePass = it }, "password", secret = true, ime = ImeAction.Done)
        SheetError(eErr)
        SheetActions("Connect", eBusy, close) {
            eBusy = true; eErr = null
            scope.launch {
                val err = vm.connectEmby(eAddr, eUser, ePass)
                eBusy = false
                if (err == null) { ePass = ""; close(); onEmbyDone() } else eErr = if ("didn't accept" in err) JellyfinAuth.WRONG_CREDENTIALS else err
            }
        }
        Txt("Sign in with your Emby user. The password is used once to get a sign-in token and is never stored.", PT.Body, Modifier.padding(top = 16.dp), maxLines = 3)
    }

    // Jellyfin password (the TV's JellyfinConnect.signInWithPassword): for the server the code
    // is for; with none picked yet, a typed address is added (and selected) first
    val selected = discovery.servers.firstOrNull { it.url == discovery.selected }
    var jAddr by rememberSaveable { mutableStateOf("") }
    var jUser by rememberSaveable { mutableStateOf("") }
    var jPass by remember { mutableStateOf("") }
    var jErr by remember { mutableStateOf<String?>(null) }
    var jBusy by remember { mutableStateOf(false) }
    PhoneSheet(sheet == Sheet.JF_PASSWORD, JellyfinPassword.TITLE, close) {
        if (selected != null) {
            Row(Modifier.padding(top = 4.dp).fillMaxWidth().heightIn(min = 48.dp).glass(14.dp, base = Color(0x0AFFFFFF)).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                MarkTile(ServerKind.JELLYFIN, size = 28.dp)
                Txt(selected.name, PT.Button.copy(color = LumenColors.Text, fontSize = 15.sp), Modifier.padding(start = 10.dp))
                Txt(selected.address, PT.Small, Modifier.padding(start = 10.dp))
            }
        } else PhoneField("Server address", jAddr, { jAddr = it }, "192.168.0.20:8096", keyboard = KeyboardType.Uri)
        PhoneField("User name", jUser, { jUser = it }, "user")
        PhoneField("Password", jPass, { jPass = it }, "password", secret = true, ime = ImeAction.Done)
        SheetError(jErr)
        SheetActions(JellyfinPassword.SUBMIT, jBusy, close) {
            jBusy = true; jErr = null
            scope.launch {
                val err = (if (selected == null) vm.addJellyfinAddress(jAddr) else null) ?: vm.jellyfinPassword(jUser, jPass)
                jBusy = false
                if (err == null) { jPass = ""; close() } else jErr = err
            }
        }
        Txt(JellyfinPassword.HINT, PT.Body, Modifier.padding(top = 16.dp), maxLines = 3)
    }

    // Jellyfin server picker (discovered servers + type an address)
    PhoneSheet(sheet == Sheet.JF_SERVERS, "Jellyfin server", close) {
        if (discovery.searching) Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Spinner(size = 16.dp)
            Txt("Looking for servers on this network…", PT.Body, Modifier.padding(start = 10.dp))
        }
        discovery.servers.forEach { s -> PickRow(s) { vm.selectJellyfin(s.url); close() } }
        PillBtn("Enter an address", Modifier.fillMaxWidth().padding(top = 16.dp), onClick = { set(Sheet.JF_ADDRESS) })
    }

    var addr by rememberSaveable { mutableStateOf("") }
    var addrErr by remember { mutableStateOf<String?>(null) }
    var addrBusy by remember { mutableStateOf(false) }
    PhoneSheet(sheet == Sheet.JF_ADDRESS, "Jellyfin server address", close) {
        PhoneField("Server address", addr, { addr = it }, "192.168.0.20:8096", keyboard = KeyboardType.Uri, ime = ImeAction.Done)
        SheetError(addrErr)
        SheetActions("Connect", addrBusy, close) {
            addrBusy = true; addrErr = null
            scope.launch {
                addrErr = vm.addJellyfinAddress(addr)
                addrBusy = false
                if (addrErr == null) close()
            }
        }
    }
}
