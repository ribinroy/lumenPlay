package com.ribin.lumenplay.ui.profiles

import com.ribin.lumenplay.data.KidsTile
import com.ribin.lumenplay.ui.kids.KidsPinPanel
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.ribin.lumenplay.core.jellyfin.JellyfinAuth
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.profiles.Profile
import com.ribin.lumenplay.core.profiles.ProfileUser
import com.ribin.lumenplay.core.store.StoredServers
import com.ribin.lumenplay.data.ProfileManager
import com.ribin.lumenplay.data.SelectResult
import com.ribin.lumenplay.ui.components.AmbientGlow
import com.ribin.lumenplay.ui.components.ArtworkResolver
import com.ribin.lumenplay.ui.components.HeaderLogo
import com.ribin.lumenplay.ui.components.LocalArtwork
import com.ribin.lumenplay.ui.components.LocalNavSound
import com.ribin.lumenplay.ui.components.LumenButton
import com.ribin.lumenplay.ui.components.SelectKeyState
import com.ribin.lumenplay.ui.components.ServerMark
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.components.Vignette
import com.ribin.lumenplay.ui.settings.connect.CodeTiles
import com.ribin.lumenplay.ui.settings.connect.TilesLarge
import com.ribin.lumenplay.ui.settings.connect.WaitingLine
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType
import com.ribin.lumenplay.ui.theme.Motion
import com.ribin.lumenplay.ui.theme.TextShadowSoft
import com.ribin.lumenplay.ui.components.requestWhenAttached
import com.ribin.lumenplay.ui.components.refocusEachFrame
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private sealed interface Step {
    data object Pick : Step
    data class Working(val profile: Profile) : Step
    data class Pin(val profile: Profile, val error: String? = null) : Step
    /** Kids is watching: its PIN before [profile] takes over. */
    data class KidsPin(val profile: Profile) : Step
    data class QuickConnect(val profile: Profile, val code: String? = null, val error: String? = null) : Step
}

/**
 * "Who's watching?" (LumenTV-styled): ambient glow, the profiles as round avatars in a
 * centred row (focus → 1.1× spring zoom + crisp 1.5 dp white rim, name brightens), server
 * marks and a lock for PIN-protected Plex users under each name. Picking runs the switch:
 * a PIN pad for protected Plex users, Quick Connect for a Jellyfin user not yet signed in
 * on this device. Back closes (at launch: carries on as the last profile).
 */
@Composable
fun WhoIsWatching(manager: ProfileManager, owner: StoredServers?) {
    val profiles by manager.profiles.collectAsState()
    val scope = rememberCoroutineScope()
    var step by remember { mutableStateOf<Step>(Step.Pick) }
    var focusedId by remember { mutableStateOf(manager.active?.id ?: Profile.OWNER) }
    // an error line under the title (cleared on the next focus move)
    var lastError by remember { mutableStateOf<String?>(null) }
    val activeId = manager.active?.id ?: Profile.OWNER

    // avatars of every server's users, with the owner's sign-ins (a profile may hide a server)
    val resolver = remember(owner) {
        ArtworkResolver(owner?.sessions.orEmpty().associateBy { ArtworkResolver.keyOf(it.server) })
    }
    val jellyfinServer = owner?.jellyfin?.toSession()?.server

    fun handle(p: Profile, r: SelectResult) {
        step = when (r) {
            SelectResult.Done -> Step.Pick
            SelectResult.NeedPin -> Step.Pin(p)
            SelectResult.WrongPin -> Step.Pin(p, "Wrong PIN — try again")
            SelectResult.NeedQuickConnect -> Step.QuickConnect(p)
            SelectResult.NeedKidsPin -> Step.KidsPin(p)
            is SelectResult.Failed -> if (step is Step.QuickConnect) Step.QuickConnect(p, null, r.message) else Step.Pick.also { _ -> lastError = r.message }
        }
    }

    // the Kids PIN was given for this pick (a Plex PIN may still be asked after it)
    var leaveKids by remember { mutableStateOf(false) }
    LaunchedEffect(step) { if (step == Step.Pick) leaveKids = false } // given up: asked again next time
    fun pick(p: Profile, pin: String? = null) {
        step = Step.Working(p)
        scope.launch { handle(p, manager.select(p, pin, leaveKids)) }
    }

    BackHandler {
        when (step) {
            is Step.Pin, is Step.QuickConnect, is Step.KidsPin -> { step = Step.Pick; leaveKids = false }
            else -> manager.closePicker()
        }
    }

    CompositionLocalProvider(LocalArtwork provides resolver) {
        // the picker owns focus while open: anything behind it (Home loading its rows) that
        // takes focus is answered by focusing the current tile again
        val requesters = remember { HashMap<String, FocusRequester>() }
        var hasFocus by remember { mutableStateOf(false) }
        LaunchedEffect(hasFocus, step, profiles) {
            if (hasFocus || step != Step.Pick) return@LaunchedEffect
            refocusEachFrame(30, { hasFocus }) {
                (requesters[focusedId] ?: requesters[profiles.firstOrNull()?.id])?.requestFocus()
            }
        }
        Box(Modifier.fillMaxSize().background(LumenColors.Bg).onFocusChanged { hasFocus = it.hasFocus }) {
            AmbientGlow(LumenColors.DefaultAmbient, Modifier.fillMaxSize())
            Vignette(Modifier.fillMaxSize())
            HeaderLogo()

            val dim by animateFloatAsState(if (step is Step.Pin || step is Step.QuickConnect || step is Step.KidsPin) 1f else 0f, tween(Motion.T_DIM), label = "dim")
            Column(
                Modifier.fillMaxWidth().padding(top = 128.dp).graphicsLayer { alpha = 1f - 0.75f * dim; compositingStrategy = CompositingStrategy.ModulateAlpha },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Txt("Who's watching?", LumenType.HeroTitle.copy(fontSize = 30.sp))
                val sub = lastError ?: if (step is Step.Working) "Switching to ${(step as Step.Working).profile.name}…" else "Choose a profile"
                Txt(sub, LumenType.Meta.copy(color = if (lastError != null) ErrorColor else LumenColors.Muted, shadow = TextShadowSoft), Modifier.padding(top = 8.dp))
                Row(Modifier.padding(top = 44.dp), horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                    profiles.forEachIndexed { i, p ->
                        ProfileTile(
                            profile = p,
                            index = i,
                            active = p.id == activeId,
                            jellyfinServer = jellyfinServer,
                            kids = manager.kidsTile(p),
                            requester = requesters.getOrPut(p.id) { FocusRequester() },
                            enabled = step == Step.Pick,
                            onFocused = { focusedId = p.id; lastError = null },
                            onClick = { pick(p) },
                        )
                    }
                }
            }

            when (val s = step) {
                is Step.Pin -> PinPad(s.profile, s.error, jellyfinServer, onCancel = { step = Step.Pick; leaveKids = false }, onSubmit = { pin -> pick(s.profile, pin) })
                is Step.KidsPin -> KidsPinPanel(manager.graph, choose = false, onCancel = { step = Step.Pick }) { leaveKids = true; pick(s.profile) }
                is Step.QuickConnect -> QuickConnectPanel(
                    manager = manager,
                    step = s,
                    onCode = { code -> step = s.copy(code = code, error = null) },
                    onResult = { r -> handle(s.profile, r) },
                    onSkip = { scope.launch { handle(s.profile, manager.skipJellyfin()) } },
                    onCancel = { step = Step.Pick },
                )
                else -> Unit
            }
        }
    }
}

internal val ErrorColor = Color(0xFFFF9C8A)

@Composable
private fun ProfileTile(
    profile: Profile,
    index: Int,
    active: Boolean,
    jellyfinServer: Server?,
    kids: KidsTile,
    requester: FocusRequester,
    enabled: Boolean,
    onFocused: () -> Unit,
    onClick: () -> Unit,
) {
    val sound = LocalNavSound.current
    val fr = requester
    var focused by remember { mutableStateOf(false) }
    val keys = remember { SelectKeyState() }
    val zoom by animateFloatAsState(if (focused) 1.1f else 1f, Motion.springFocus(), label = "pz")
    val rim by animateFloatAsState(if (focused) 1f else 0f, tween(Motion.T_FAST), label = "pr")
    // entry: fade + rise, 40 ms stagger
    val enter = remember { Animatable(0f) }
    LaunchedEffect(Unit) { delay(60L + 40L * index); enter.animateTo(1f, tween(Motion.T_ENTER, easing = Motion.EaseOut)) }
    val density = LocalDensity.current
    Column(
        Modifier
            .width(112.dp)
            .graphicsLayer {
                alpha = enter.value
                translationY = with(density) { 12.dp.toPx() } * (1f - enter.value)
            }
            .focusRequester(fr)
            .onFocusChanged {
                val f = it.isFocused
                if (f && !focused) { sound.play(); onFocused() }
                focused = f
            }
            .onKeyEvent { keys.handle(it.nativeKeyEvent, { if (enabled) onClick() }) }
            .focusable(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .size(AVATAR)
                .graphicsLayer { scaleX = zoom; scaleY = zoom }
                .drawBehind {
                    // crisp white rim (no glow halo), drawn just outside the picture
                    if (rim > 0.01f) {
                        val w = 1.5.dp.toPx()
                        drawCircle(Color.White.copy(alpha = rim), radius = size.minDimension / 2 + w * 1.5f, style = Stroke(w))
                    }
                },
        ) {
            ProfileAvatar(profile.avatarUser, profile.name, AVATAR, jellyfinServer)
        }
        Spacer(Modifier.height(14.dp))
        val nameColor = lerp(Color(0xB3EEF1F6), Color.White, rim)
        Txt(profile.name, LumenType.style(13.5.sp, FontWeight.Bold, nameColor, shadow = TextShadowSoft))
        Row(Modifier.padding(top = 3.dp).height(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            profile.kinds.forEach { ServerMark(it, size = 9.dp) }
            kids.age?.let { Txt(it, LumenType.style(9.5.sp, FontWeight.SemiBold, LumenColors.Muted)) }
            if (profile.needsPin || kids.locked) LockGlyph(Modifier.size(9.dp))
        }
        // the active profile: TopNav's 4 dp accent dot
        Box(Modifier.padding(top = 5.dp).size(4.dp).graphicsLayer { alpha = if (active) 1f else 0f }.background(LumenColors.Accent, CircleShape))
    }
}

private val AVATAR = 84.dp

/** Round avatar: the user's picture over a name-tinted gradient with their initial. */
@Composable
fun ProfileAvatar(user: ProfileUser?, name: String, size: Dp, jellyfinServer: Server?, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val resolver = LocalArtwork.current
    val px = (size.value * 2).toInt()
    val request = remember(user, jellyfinServer) {
        user?.avatarUrl?.let { resolver.public(ctx, it, px) }
            ?: if (jellyfinServer != null) user?.avatar?.let { resolver.coil(ctx, jellyfinServer, it, px, px) } else null
    }
    val (a, b) = Palette[(name.hashCode() and 0x7fffffff) % Palette.size]
    Box(
        modifier.size(size).clip(CircleShape).background(Brush.linearGradient(listOf(a, b))),
        contentAlignment = Alignment.Center,
    ) {
        Txt((name.firstOrNull() ?: '?').uppercaseChar().toString(), LumenType.style((size.value * 0.4f).sp, FontWeight.ExtraBold, Color(0xFFE8EEF8)))
        if (request != null) AsyncImage(request, null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
    }
}

private val Palette = listOf(
    Color(0xFF3B4F7A) to Color(0xFF1C2540),
    Color(0xFF4A3F6E) to Color(0xFF262040),
    Color(0xFF2F5E6E) to Color(0xFF15303A),
    Color(0xFF6E4A3F) to Color(0xFF3A2219),
    Color(0xFF3F6E52) to Color(0xFF1B3A28),
)

@Composable
internal fun LockGlyph(modifier: Modifier) {
    Canvas(modifier) {
        val s = size.width / 20f
        val c = Color(0xCCAEB6C4)
        drawRoundRect(c, topLeft = Offset(4f * s, 9f * s), size = Size(12f * s, 9f * s), cornerRadius = CornerRadius(2f * s))
        drawArc(c, 180f, 180f, false, topLeft = Offset(6.5f * s, 3f * s), size = Size(7f * s, 12f * s), style = Stroke(2f * s, cap = StrokeCap.Round))
    }
}

// ---------------------------------------------------------------- PIN pad

/**
 * Plex Home PIN: four dots and a 3 × 4 glass keypad (D-pad + OK, or the remote's digit
 * keys). The fourth digit submits; a wrong PIN shakes the dots and clears them.
 */
@Composable
private fun PinPad(profile: Profile, error: String?, jellyfinServer: Server?, onCancel: () -> Unit, onSubmit: (String) -> Unit) {
    var pin by remember(profile.id, error) { mutableStateOf("") }
    val shake = remember { Animatable(0f) }
    LaunchedEffect(error) {
        if (error == null) return@LaunchedEffect
        for (x in listOf(10f, -8f, 6f, -4f, 2f, 0f)) shake.animateTo(x, tween(45))
    }
    fun press(d: Char) {
        if (pin.length >= 4) return
        pin += d
        if (pin.length == 4) onSubmit(pin)
    }
    fun back() { pin = pin.dropLast(1) }
    val first = remember { FocusRequester() }
    LaunchedEffect(profile.id) { first.requestWhenAttached() }

    Panel(width = 300.dp, modifier = Modifier.onPreviewKeyEvent { e ->
        val ev = e.nativeKeyEvent
        if (ev.action != KeyEvent.ACTION_DOWN) return@onPreviewKeyEvent false
        when (ev.keyCode) {
            in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> { press('0' + (ev.keyCode - KeyEvent.KEYCODE_0)); true }
            KeyEvent.KEYCODE_DEL -> { back(); true }
            else -> false
        }
    }) {
        ProfileAvatar(profile.avatarUser, profile.name, 44.dp, jellyfinServer)
        Txt("Enter PIN for ${profile.name}", LumenType.style(15.sp, FontWeight.Bold, Color.White), Modifier.padding(top = 10.dp))
        Txt(error ?: "Plex Home PIN", LumenType.style(11.sp, FontWeight.Medium, if (error != null) ErrorColor else LumenColors.Muted), Modifier.padding(top = 4.dp))
        val density = LocalDensity.current
        Row(
            Modifier.padding(top = 14.dp).graphicsLayer { translationX = with(density) { shake.value.dp.toPx() } },
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            repeat(4) { i ->
                val on = i < pin.length
                Box(
                    Modifier.size(11.dp)
                        .border(1.5.dp, if (on) Color.White else Color(0x66FFFFFF), CircleShape)
                        .background(if (on) Color.White else Color.Transparent, CircleShape),
                )
            }
        }
        Column(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("123", "456", "789", "<0x").forEachIndexed { r, line ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    line.forEach { k ->
                        val label = when (k) { '<' -> "⌫"; 'x' -> "Cancel"; else -> k.toString() }
                        PadKey(label, if (r == 0 && k == '1') Modifier.focusRequester(first) else Modifier) {
                            when (k) { '<' -> back(); 'x' -> onCancel(); else -> press(k) }
                        }
                    }
                }
            }
        }
    }
}

/** A keypad key: glass at rest; focus → white fill, near-black text, 1.06× springPress (TopNav pill style). */
@Composable
internal fun PadKey(label: String, modifier: Modifier, width: Dp = 64.dp, onClick: () -> Unit) {
    val sound = LocalNavSound.current
    var focused by remember { mutableStateOf(false) }
    val keys = remember { SelectKeyState() }
    val fill by animateFloatAsState(if (focused) 1f else 0f, tween(110), label = "kf")
    val scale by animateFloatAsState(if (focused) 1.06f else 1f, Motion.springPress(), label = "ks")
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .onFocusChanged { val f = it.isFocused; if (f && !focused) sound.play(); focused = f }
            .onKeyEvent { keys.handle(it.nativeKeyEvent, onClick) }
            .focusable()
            .size(width, 36.dp)
            .background(lerp(Color(0x14FFFFFF), Color.White, fill), shape)
            .border(1.dp, lerp(LumenColors.Border, Color.White, fill), shape),
        contentAlignment = Alignment.Center,
    ) {
        val fg = lerp(Color(0xFFE6EAF2), LumenColors.OnLight, fill)
        Txt(label, LumenType.style(if (label.length > 1) 11.5.sp else 15.sp, FontWeight.Bold, fg))
    }
}

// ---------------------------------------------------------------- Quick Connect

/** Jellyfin Quick Connect for the profile's user (same code look as Settings / Onboarding). */
@Composable
private fun QuickConnectPanel(
    manager: ProfileManager,
    step: Step.QuickConnect,
    onCode: (String) -> Unit,
    onResult: (SelectResult) -> Unit,
    onSkip: () -> Unit,
    onCancel: () -> Unit,
) {
    val p = step.profile
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(p.id, attempt) {
        val qc: JellyfinAuth.QuickConnect = manager.quickConnectCode().getOrElse {
            onResult(SelectResult.Failed("Quick Connect isn't available on this Jellyfin server.")); return@LaunchedEffect
        }
        onCode(qc.code)
        onResult(manager.awaitQuickConnect(qc))
    }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { first.requestWhenAttached() }
    val jfName = p.jellyfin?.name ?: p.name
    Panel(width = 400.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ServerMark(ServerKind.JELLYFIN, size = 14.dp)
            Txt("Sign in as $jfName on Jellyfin", LumenType.style(15.sp, FontWeight.Bold, Color.White), Modifier.padding(start = 8.dp))
        }
        Txt(
            "Open Jellyfin (Settings → Quick Connect) or LumenPlay (Settings → Servers → Sign in a device) signed in as $jfName and enter this code.",
            LumenType.style(11.5.sp, FontWeight.Medium, LumenColors.Muted, lineHeight = 16.sp).copy(textAlign = TextAlign.Center),
            Modifier.padding(top = 8.dp).width(330.dp), maxLines = 4,
        )
        Box(Modifier.padding(top = 16.dp).height(58.dp), contentAlignment = Alignment.Center) {
            val code = step.code
            if (code != null) CodeTiles(code, TilesLarge)
        }
        if (step.error != null) {
            Txt(step.error, LumenType.style(11.5.sp, FontWeight.SemiBold, ErrorColor).copy(textAlign = TextAlign.Center), Modifier.padding(top = 14.dp).width(340.dp), maxLines = 2)
        } else {
            WaitingLine(null, Modifier.padding(top = 14.dp).width(200.dp), text = if (step.code == null) "Getting a code…" else "Waiting for approval…")
        }
        Row(Modifier.padding(top = 18.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (step.error != null) {
                LumenButton("Try again", null, Modifier.focusRequester(first)) { attempt++; onCode("") }
            } else {
                LumenButton("Cancel", null, Modifier.focusRequester(first)) { onCancel() }
            }
            if (p.plex != null) LumenButton("Continue without Jellyfin", null) { onSkip() }
        }
    }
}

/** Centred glass panel over a dark scrim (LumenTV sheet look), entering with a short rise. */
@Composable
internal fun Panel(width: Dp, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val enter = remember { Animatable(0f) }
    LaunchedEffect(Unit) { enter.animateTo(1f, tween(220, easing = Motion.EaseOut)) }
    val density = LocalDensity.current
    Box(
        Modifier.fillMaxSize().background(Color(0x9905070D)).then(modifier),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .graphicsLayer {
                    alpha = enter.value
                    translationY = with(density) { 10.dp.toPx() } * (1f - enter.value)
                }
                .width(width)
                .background(Color(0xE6101520), RoundedCornerShape(18.dp))
                .border(1.dp, LumenColors.CardFocus, RoundedCornerShape(18.dp))
                .padding(horizontal = 22.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) { content() }
    }
}
