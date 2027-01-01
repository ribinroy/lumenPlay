package com.ribin.lumenplay.ui.phone

import com.ribin.lumenplay.Edition
import com.ribin.lumenplay.edition
import com.ribin.lumenplay.data.KidsTile
import com.ribin.lumenplay.ui.kids.KidsPinTouch
import com.ribin.lumenplay.core.kids.KidsCopy
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.ribin.lumenplay.core.jellyfin.JellyfinAuth
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.profiles.Profile
import com.ribin.lumenplay.core.store.StoredServers
import com.ribin.lumenplay.data.ProfileManager
import com.ribin.lumenplay.data.SelectResult
import com.ribin.lumenplay.ui.components.ArtworkResolver
import com.ribin.lumenplay.ui.components.LocalArtwork
import com.ribin.lumenplay.ui.components.ServerMark
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.profiles.LockGlyph
import com.ribin.lumenplay.ui.profiles.ProfileAvatar
import com.ribin.lumenplay.ui.settings.connect.CodeTiles
import com.ribin.lumenplay.ui.settings.connect.WaitingLine
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenTokens
import com.ribin.lumenplay.ui.theme.LumenType
import com.ribin.lumenplay.ui.theme.Motion
import com.ribin.lumenplay.ui.theme.TextShadowSoft
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private sealed interface PStep {
    data object Pick : PStep
    data class Working(val profile: Profile) : PStep
    data class Pin(val profile: Profile, val error: String? = null) : PStep
    data class KidsPin(val profile: Profile) : PStep
    data class QuickConnect(val profile: Profile, val code: String? = null, val error: String? = null) : PStep
}

/**
 * "Who's watching?" on phones — the TV picker (ui/profiles/WhoIsWatching) for touch: the
 * ambient glow, the TV's round avatars (rising in with a 40 ms stagger, the active profile in
 * the TV focus look: white rim + accent dot), server marks and a lock under each name. A tap
 * picks; a PIN-protected Plex user gets the TV keypad and a Jellyfin user not yet signed in
 * here gets Quick Connect, both in the phone's glass bottom sheet. Logic: the TV's
 * ProfileManager. Back closes (at launch: carries on as the last profile).
 */
@Composable
fun PhoneWhoIsWatching(manager: ProfileManager, owner: StoredServers?) {
    val profiles by manager.profiles.collectAsState()
    val scope = rememberCoroutineScope()
    var step by remember { mutableStateOf<PStep>(PStep.Pick) }
    var lastError by remember { mutableStateOf<String?>(null) }
    val activeId = manager.active?.id ?: Profile.OWNER
    val resolver = remember(owner) { ArtworkResolver(owner?.sessions.orEmpty().associateBy { ArtworkResolver.keyOf(it.server) }) }
    val jellyfinServer = owner?.jellyfin?.toSession()?.server
    val dims = rememberDims()

    fun handle(p: Profile, r: SelectResult) {
        step = when (r) {
            SelectResult.Done -> PStep.Pick
            SelectResult.NeedPin -> PStep.Pin(p)
            SelectResult.WrongPin -> PStep.Pin(p, "Wrong PIN — try again")
            SelectResult.NeedQuickConnect -> PStep.QuickConnect(p)
            SelectResult.NeedKidsPin -> PStep.KidsPin(p)
            is SelectResult.Failed -> if (step is PStep.QuickConnect) PStep.QuickConnect(p, null, r.message) else PStep.Pick.also { lastError = r.message }
        }
    }

    // the Kids PIN was given for this pick (a Plex PIN may still be asked after it)
    var leaveKids by remember { mutableStateOf(false) }
    LaunchedEffect(step) { if (step == PStep.Pick) leaveKids = false } // given up: asked again next time
    fun pick(p: Profile, pin: String? = null) {
        lastError = null
        step = PStep.Working(p)
        scope.launch { handle(p, manager.select(p, pin, leaveKids)) }
    }

    BackHandler(enabled = step !is PStep.Pin && step !is PStep.QuickConnect && step !is PStep.KidsPin) { manager.closePicker() }

    CompositionLocalProvider(LocalArtwork provides resolver) {
        val page = rememberBackdrop()
        val amb = rememberBackdrop()
        val scroll = rememberScrollState()
        // opaque to touch: nothing under the picker (Home) takes a tap
        Box(Modifier.fillMaxSize().background(LumenColors.Bg).clickable(remember { MutableInteractionSource() }, null) { }) {
            CompositionLocalProvider(LocalPageBackdrop provides amb, LocalScreenBackdrop provides page) {
                Box(Modifier.fillMaxSize().backdropSource(page)) {
                    PhoneAmbient(LumenColors.DefaultAmbient, Modifier.backdropSource(amb))
                    Column(
                        Modifier.fillMaxSize().verticalScroll(scroll)
                            .windowInsetsPadding(WindowInsets.statusBars)
                            .padding(horizontal = dims.gutter)
                            .padding(top = TOP_BAR_H + if (dims.landscape && !dims.tablet) 8.dp else 72.dp, bottom = 32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Txt(edition.words.profiles, PT.H1)
                        val sub = lastError ?: (step as? PStep.Working)?.let { "Switching to ${it.profile.name}…" } ?: "Choose a profile"
                        Txt(sub, PT.HeroMeta.copy(color = if (lastError != null) PinError else LumenColors.Muted, shadow = TextShadowSoft), Modifier.padding(top = 8.dp))
                        @OptIn(ExperimentalLayoutApi::class)
                        FlowRow(
                            Modifier.padding(top = 40.dp).widthIn(max = 640.dp),
                            horizontalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterHorizontally),
                            verticalArrangement = Arrangement.spacedBy(28.dp),
                        ) {
                            profiles.forEachIndexed { i, p ->
                                Tile(p, i, active = p.id == activeId, jellyfinServer = jellyfinServer, kids = manager.kidsTile(p), enabled = step == PStep.Pick) { pick(p) }
                            }
                        }
                    }
                }
                TopBar(emptyList(), scroll::value)
                val s = step
                PhoneSheet(s is PStep.KidsPin, KidsCopy.NAME, onDismiss = { step = PStep.Pick }) {
                    if (Edition.KIDS && s is PStep.KidsPin) KidsPinTouch(manager.graph, choose = false, onCancel = { step = PStep.Pick }) { leaveKids = true; pick(s.profile) }
                }
                PhoneSheet(s is PStep.Pin, "Enter PIN", onDismiss = { step = PStep.Pick; leaveKids = false }) {
                    if (s is PStep.Pin) PinPad(s, jellyfinServer, onCancel = { step = PStep.Pick; leaveKids = false }) { pin -> pick(s.profile, pin) }
                }
                PhoneSheet(s is PStep.QuickConnect, "Sign in on Jellyfin", onDismiss = { step = PStep.Pick }) {
                    if (s is PStep.QuickConnect) QuickConnect(
                        manager, s,
                        onCode = { code -> step = s.copy(code = code, error = null) },
                        onResult = { r -> handle(s.profile, r) },
                        onSkip = { scope.launch { handle(s.profile, manager.skipJellyfin()) } },
                        onCancel = { step = PStep.Pick },
                    )
                }
            }
        }
    }
}

internal val PinError = Color(0xFFFF9C8A)
private val AVATAR = 96.dp

/** A TV profile tile for touch: avatar (press 0.94×), name, marks + lock, the active accent dot. */
@Composable
private fun Tile(profile: Profile, index: Int, active: Boolean, jellyfinServer: Server?, kids: KidsTile, enabled: Boolean, onClick: () -> Unit) {
    val enter = remember { Animatable(0f) }
    LaunchedEffect(Unit) { delay(60L + 40L * index); enter.animateTo(1f, tween(Motion.T_ENTER, easing = Motion.EaseOut)) }
    val density = LocalDensity.current
    Column(
        Modifier.width(112.dp)
            .graphicsLayer { alpha = enter.value; translationY = with(density) { 12.dp.toPx() } * (1f - enter.value) }
            .press(0.94f, enabled = enabled, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(AVATAR).drawBehind {
                // the TV focus rim (crisp, just outside the picture) marks who is watching now
                if (active) {
                    val w = 1.5.dp.toPx()
                    drawCircle(Color.White, radius = size.minDimension / 2 + w * 1.5f, style = Stroke(w))
                }
            },
        ) { ProfileAvatar(profile.avatarUser, profile.name, AVATAR, jellyfinServer) }
        Spacer(Modifier.height(14.dp))
        Txt(profile.name, LumenType.style(TvScale.sp(13.5f), FontWeight.Bold, if (active) Color.White else Color(0xD9EEF1F6), shadow = TextShadowSoft))
        Row(Modifier.padding(top = 3.dp).height(18.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            profile.kinds.forEach { ServerMark(it, size = 11.dp) }
            kids.age?.let { Txt(it, PT.Small.copy(color = LumenColors.Muted)) }
            if (profile.needsPin || kids.locked) LockGlyph(Modifier.size(11.dp))
        }
        Box(Modifier.padding(top = 5.dp).size(5.dp).graphicsLayer { alpha = if (active) 1f else 0f }.background(LumenColors.Accent, CircleShape))
    }
}

/** Plex Home PIN: the TV's four dots and 3 × 4 glass keypad; the fourth digit submits, a wrong PIN shakes. */
@Composable
private fun PinPad(step: PStep.Pin, jellyfinServer: Server?, onCancel: () -> Unit, onSubmit: (String) -> Unit) {
    var pin by remember(step) { mutableStateOf("") }
    val shake = remember { Animatable(0f) }
    LaunchedEffect(step.error) {
        if (step.error == null) return@LaunchedEffect
        for (x in listOf(10f, -8f, 6f, -4f, 2f, 0f)) shake.animateTo(x, tween(45))
    }
    fun press(d: Char) { if (pin.length < 4) { pin += d; if (pin.length == 4) onSubmit(pin) } }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        ProfileAvatar(step.profile.avatarUser, step.profile.name, 52.dp, jellyfinServer)
        Txt("PIN for ${step.profile.name}", PT.OptTitle, Modifier.padding(top = 10.dp))
        Txt(step.error ?: "Plex Home PIN", PT.Small.copy(color = if (step.error != null) PinError else LumenColors.Muted), Modifier.padding(top = 4.dp))
        val density = LocalDensity.current
        Row(
            Modifier.padding(top = 16.dp).graphicsLayer { translationX = with(density) { shake.value.dp.toPx() } },
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            repeat(4) { i ->
                val on = i < pin.length
                Box(Modifier.size(13.dp).border(1.5.dp, if (on) Color.White else Color(0x66FFFFFF), CircleShape).background(if (on) Color.White else Color.Transparent, CircleShape))
            }
        }
        Column(Modifier.padding(top = 18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            listOf("123", "456", "789", "x0<").forEach { line ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    line.forEach { k ->
                        val label = when (k) { '<' -> "⌫"; 'x' -> "Cancel"; else -> k.toString() }
                        PadKey(label) { when (k) { '<' -> pin = pin.dropLast(1); 'x' -> onCancel(); else -> press(k) } }
                    }
                }
            }
        }
    }
}

/** A keypad key: the TV's glass key at touch size. */
@Composable
internal fun PadKey(label: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(TvScale.dp(10f))
    Box(
        Modifier.press(0.92f, onClick = onClick).size(84.dp, 52.dp)
            .backdropBlur(shape).background(LumenColors.Fill, shape).border(1.dp, LumenColors.Border, shape),
        contentAlignment = Alignment.Center,
    ) { Txt(label, LumenType.style(if (label.length > 1) TvScale.sp(10.5f) else TvScale.sp(15f), FontWeight.Bold, LumenTokens.Colors.Button)) }
}

/** Jellyfin Quick Connect for the profile's user (the sign-in's code tiles and waiting line). */
@Composable
private fun QuickConnect(
    manager: ProfileManager,
    step: PStep.QuickConnect,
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
    val jfName = p.jellyfin?.name ?: p.name
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ServerMark(ServerKind.JELLYFIN, size = 14.dp)
            Txt("as $jfName", PT.OptTitle, Modifier.padding(start = 8.dp))
        }
        Txt(
            "Open Jellyfin (Settings → Quick Connect) or ${edition.name} (Settings → Servers → Sign in a device) signed in as $jfName and enter this code.",
            PT.Instr.copy(textAlign = TextAlign.Center), Modifier.padding(top = 8.dp), maxLines = 4,
        )
        Box(Modifier.padding(top = 14.dp).height(58.dp), contentAlignment = Alignment.Center) {
            step.code?.takeIf { it.isNotEmpty() }?.let { CodeTiles(it, TilesPhone) }
        }
        if (step.error != null) Txt(step.error, PT.Small.copy(color = PinError, textAlign = TextAlign.Center), Modifier.padding(top = 14.dp), maxLines = 2)
        else WaitingLine(null, Modifier.padding(top = 14.dp).width(200.dp), text = if (step.code.isNullOrEmpty()) "Getting a code…" else "Waiting for approval…")
        Row(Modifier.padding(top = 18.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (step.error != null) PillBtn("Try again", primary = true) { attempt++; onCode("") }
            else PillBtn("Cancel") { onCancel() }
            if (p.plex != null) PillBtn("Continue without Jellyfin") { onSkip() }
        }
    }
}
