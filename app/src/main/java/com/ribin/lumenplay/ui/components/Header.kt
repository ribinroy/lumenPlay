package com.ribin.lumenplay.ui.components

import androidx.compose.runtime.compositionLocalOf
import android.content.Context
import com.ribin.lumenplay.ui.theme.LocalLightweight
import kotlin.math.roundToInt
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.zIndex
import androidx.compose.ui.layout.layout
import androidx.compose.animation.core.snap
import android.os.SystemClock
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.view.KeyEvent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import coil3.compose.AsyncImage
import com.ribin.lumenplay.R
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.model.SignedInUser
import com.ribin.lumenplay.core.prefs.ClockFormat
import com.ribin.lumenplay.ui.update.leadsToUpdate
import com.ribin.lumenplay.ui.theme.Grid
import com.ribin.lumenplay.ui.theme.LocalAppSettings
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType
import com.ribin.lumenplay.ui.theme.Motion
import java.text.SimpleDateFormat
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Date

enum class NetStatus { CONNECTED, ATTENTION, DISCONNECTED }

fun netStatus(ctx: Context): NetStatus {
    val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return NetStatus.DISCONNECTED
    val caps = cm.getNetworkCapabilities(cm.activeNetwork ?: return NetStatus.DISCONNECTED) ?: return NetStatus.DISCONNECTED
    val internet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    return when {
        internet && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) -> NetStatus.CONNECTED
        internet -> NetStatus.ATTENTION
        else -> NetStatus.DISCONNECTED
    }
}

/** Who is signed in where, for the header chips. */
data class HeaderUser(val server: Server, val user: SignedInUser?)

/**
 * Servers found unreachable ("kind:id", see ServerHealth): their header avatar dims with a
 * crossed mark, so it's clear why their titles left the listings. Provided by the roots.
 */
val LocalOfflineServers = compositionLocalOf<Set<String>> { emptySet() }

/**
 * "Who's watching?" from the header: provided by the root only when there is more than one
 * profile. The avatar chips then take focus (1.1× + white rim) and OK opens the picker.
 */
class ProfileSwitch(val focus: FocusRequester, val open: () -> Unit)

val LocalProfileSwitch = staticCompositionLocalOf<ProfileSwitch?> { null }

/** Logo top-left (48 = the content edge, 22, 26 dp): LumenPlay's own "Spectrum" mark (the R mark is the maker credit in About). */
@Composable
fun BoxScope.HeaderLogo() {
    Image(
        painterResource(R.drawable.logo_mark), contentDescription = "LumenPlay",
        modifier = Modifier.align(Alignment.TopStart).padding(start = Grid.EdgeX, top = Grid.HeaderTop).size(26.dp),
    )
}

/**
 * Overlays that dim the whole screen (card menus, side sheets) register here while they're up,
 * so the app-wide header — drawn above the pages — dims with them instead of poking through.
 */
object HeaderChrome {
    var modal by mutableIntStateOf(0)
        internal set

    /** Home's own notices up at the top right ([HomeBanner]): the update card waits for the place. */
    var banner by mutableIntStateOf(0)
        internal set

    /** The status cluster's measured width (px): a pushed page's [HeaderTabs] sit just left of it. */
    var statusWidth by mutableIntStateOf(0)
        internal set
}

/** Call from a full-screen dimming overlay: the header dims while it's composed. */
@Composable
fun HeaderModal() {
    DisposableEffect(Unit) {
        HeaderChrome.modal++
        onDispose { HeaderChrome.modal = (HeaderChrome.modal - 1).coerceAtLeast(0) }
    }
}

internal fun clockFormatter(ctx: Context, f: ClockFormat): java.text.DateFormat = when (f) {
    // Settings → Display → Clock format (default: follow the system 12/24 h setting)
    ClockFormat.SYSTEM -> android.text.format.DateFormat.getTimeFormat(ctx)
    ClockFormat.H12 -> SimpleDateFormat("h:mm a", Locale.getDefault())
    ClockFormat.H24 -> SimpleDateFormat("HH:mm", Locale.getDefault())
}

/**
 * Status cluster top-right: signed-in avatar chips (with server marks) · separator · clock
 * (system 12/24 h, soft drop shadow) · Wi-Fi. Drawn ONCE for the whole app (LumenPlayRoot,
 * above the pages), so page changes never re-create it: the clock starts with the current
 * time and just ticks. Clock + network poll only while RESUMED.
 */
@Composable
fun BoxScope.HeaderStatus(users: List<HeaderUser> = emptyList()) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val display = LocalAppSettings.current.display
    val clockFormat = display.clock
    var clock by remember(clockFormat) { mutableStateOf(clockFormatter(ctx, clockFormat).format(Date())) }
    var net by remember { mutableStateOf(NetStatus.CONNECTED) }
    LaunchedEffect(owner, clockFormat) {
        owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val fmt = clockFormatter(ctx, clockFormat)
            launch { while (true) { clock = fmt.format(Date()); delay(1000) } }
            while (true) { net = withContext(Dispatchers.IO) { netStatus(ctx) }; delay(5000) }
        }
    }
    // dims with a full-screen overlay below it (card menu / sheet scrims are ~60–72 % black)
    val dim by animateFloatAsState(if (HeaderChrome.modal > 0) 0.3f else 1f, tween(Motion.T_DIM), label = "headerDim")
    Row(
        Modifier.align(Alignment.TopEnd).padding(end = Grid.HeaderSide, top = Grid.HeaderTop).height(26.dp)
            .onSizeChanged { HeaderChrome.statusWidth = it.width }
            .graphicsLayer { alpha = dim },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (users.isNotEmpty()) {
            val switch = LocalProfileSwitch.current
            if (switch != null) SwitchableChips(users, switch)
            else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                users.forEach { UserChip(it) }
            }
            Box(Modifier.padding(horizontal = 2.dp).width(1.dp).height(12.dp).background(Color(0x2EFFFFFF)))
        }
        if (display.showClock) Txt(clock, LumenType.Clock)
        WifiIcon(net, Modifier.size(15.dp))
    }
}

/** The avatar chips as one focusable switcher (TopNav-pill focus: 1.1× spring, crisp white rim). */
@Composable
private fun SwitchableChips(users: List<HeaderUser>, switch: ProfileSwitch) {
    val sound = LocalNavSound.current
    var focused by remember { mutableStateOf(false) }
    val keys = remember { SelectKeyState() }
    val scale by animateFloatAsState(if (focused) 1.1f else 1f, Motion.springFocus(), label = "chipScale")
    val rim by animateFloatAsState(if (focused) 1f else 0f, tween(110), label = "chipRim")
    Row(
        Modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .leadsToUpdate(down = true)
            .focusRequester(switch.focus)
            .onFocusChanged { val f = it.isFocused; if (f && !focused) sound.play(); focused = f }
            .onKeyEvent { keys.handle(it.nativeKeyEvent, switch.open) }
            .focusable()
            .border(1.5.dp, Color.White.copy(alpha = rim), RoundedCornerShape(99.dp))
            .padding(horizontal = 4.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) { users.forEach { UserChip(it) } }
}

@Composable
private fun UserChip(u: HeaderUser) {
    val ctx = LocalContext.current
    val resolver = LocalArtwork.current
    val initial = (u.user?.name?.firstOrNull() ?: u.server.name.firstOrNull() ?: '?').uppercaseChar().toString()
    val bg = if (u.server.kind == ServerKind.PLEX)
        Brush.linearGradient(listOf(Color(0xFF3B4F7A), Color(0xFF1C2540)))
    else Brush.linearGradient(listOf(Color(0xFF4A3F6E), Color(0xFF262040)))
    val px = 48
    val request = remember(u) {
        u.user?.avatarUrl?.let { resolver.public(ctx, it, px) }
            ?: u.user?.avatar?.let { resolver.coil(ctx, u.server, it, px, px) }
    }
    // an unreachable server: the chip dims and a slash crosses it (its titles left the listings)
    val offline = u.server.key in LocalOfflineServers.current
    // a signed-out server (it refuses our sign-in): dimmed, with an amber "!" badge top-right —
    // not the offline slash (web chrome.ts draws the same)
    val signedOut = !offline && LocalSignedOutServers.current.any { it.key == u.server.key }
    Box { Box(
        Modifier.size(20.dp)
            .semantics { if (offline) stateDescription = "offline" else if (signedOut) stateDescription = "signed out" }
            .drawWithContent {
                drawContent()
                if (offline) drawLine(
                    Color(0xFFE8EEF8), start = Offset(size.width * 0.1f, size.height * 0.9f), end = Offset(size.width * 0.9f, size.height * 0.1f),
                    strokeWidth = 1.5.dp.toPx(), cap = StrokeCap.Round,
                )
            }
            .graphicsLayer { alpha = if (offline) 0.45f else if (signedOut) 0.55f else 1f },
    ) {
        Box(
            Modifier.size(20.dp).border(1.5.dp, LumenColors.Bg, CircleShape).padding(0.5.dp).clip(CircleShape).background(bg),
            contentAlignment = Alignment.Center,
        ) {
            Txt(initial, LumenType.style(9.5.sp, FontWeight.ExtraBold, Color(0xFFE8EEF8)))
            if (request != null) AsyncImage(request, null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
        }
        Box(
            Modifier.align(Alignment.BottomEnd).offset(4.dp, 4.dp).size(11.dp)
                .border(1.dp, LumenColors.Bg, CircleShape).background(Color(0xFF0B0E16), CircleShape),
            contentAlignment = Alignment.Center,
        ) { ServerMark(u.server.kind, size = 7.5.dp) }
    }
        if (signedOut) Box(
            Modifier.align(Alignment.TopEnd).offset(3.dp, (-3).dp).size(9.dp)
                .border(1.dp, LumenColors.Bg, CircleShape).padding(0.5.dp).background(LumenColors.Wait, CircleShape),
            contentAlignment = Alignment.Center,
        ) { Txt("!", LumenType.style(6.5.sp, FontWeight.ExtraBold, LumenColors.OnLight, lineHeight = 7.sp)) }
    }
}

@Composable
fun WifiIcon(status: NetStatus, modifier: Modifier = Modifier) {
    val color = when (status) {
        NetStatus.CONNECTED -> Color(0xFFEAF1FF)
        NetStatus.ATTENTION -> LumenColors.Wait
        NetStatus.DISCONNECTED -> Color(0x998A94A6)
    }
    Canvas(modifier) {
        val w = size.width; val h = size.height
        val apex = Offset(w * 0.5f, h * 0.80f)
        val r = w * 0.52f
        drawArc(color, 231f, 78f, useCenter = true, topLeft = Offset(apex.x - r, apex.y - r), size = Size(2 * r, 2 * r))
        if (status == NetStatus.DISCONNECTED) {
            drawLine(Color(0xFFFF6B6B), Offset(w * 0.16f, h * 0.14f), Offset(w * 0.84f, h * 0.86f), strokeWidth = w * 0.11f, cap = StrokeCap.Round)
        }
    }
}

enum class NavTab(val label: String) {
    HOME("Home"), MOVIES("Movies"), SHOWS("Shows"), LIVE("Live TV"), MUSIC("Music"), FAVORITES("Favorites"), SEARCH("Search"), SETTINGS("Settings");

    /** The current one's name stands beside its icon; search and settings stay icons. */
    val named: Boolean get() = this != SEARCH && this != SETTINGS
}

/**
 * The nav items shown (TV top nav, phone tab bar): Favorites only while a server takes part
 * in favorites (Settings → Servers "Use favorites"), like the web nav.
 */
val LocalNavTabs = compositionLocalOf { navTabs(false) }

/** [LocalNavTabs] for whether favorites are [active], and a server offers Live TV ([live]) and [music]. */
fun navTabs(active: Boolean, live: Boolean = false, music: Boolean = false): List<NavTab> =
    NavTab.entries.filter { (it != NavTab.FAVORITES || active) && (it != NavTab.LIVE || live) && (it != NavTab.MUSIC || music) }

/** The tab whose name stood open last: a new page's nav takes over from there (it folds as the new one opens). */
private var lastNamed: NavTab? = null

/** The name of the icon the focus rests on, in a small label under it: after a moment, at once when coming from another. */
private class NavTip {
    var on by mutableStateOf<NavTab?>(null)
    private var goneAt = 0L
    suspend fun show(tab: NavTab?) {
        val warm = on != null || SystemClock.uptimeMillis() - goneAt < TIP_WARM_MS
        if (on != null) goneAt = SystemClock.uptimeMillis()
        on = null
        if (tab == null) return
        if (!warm) delay(TIP_WAIT_MS)
        on = tab
    }
}
private const val TIP_WAIT_MS = 280L
private const val TIP_WARM_MS = 400L

/**
 * Top nav: an icon per tab, the current one's name beside it (white, with a 4 dp accent dot under it;
 * the others 48 %), any other's in a label under it while it has the focus. Focus: the pill fills white,
 * 1.06× springPress (§8). It hangs on its right end, so a name that opens moves only the icons before it.
 * Down returns to the content via [onDown].
 */
@Composable
fun BoxScope.TopNav(
    active: NavTab,
    firstFocus: FocusRequester,
    onSelect: (NavTab) -> Unit,
    onDown: () -> Unit,
    onFocused: () -> Unit,
) {
    val sound = LocalNavSound.current
    val tabs = LocalNavTabs.current
    // the avatars, where they can be focused, are the header's last stop
    val toNotice = LocalProfileSwitch.current == null
    val tip = remember { NavTip() }
    var focused by remember { mutableStateOf<NavTab?>(null) }
    LaunchedEffect(focused) { tip.show(focused?.takeIf { it != active || !it.named }) }
    val light = LocalLightweight.current
    var named by remember { mutableStateOf(lastNamed.takeIf { !light } ?: active) }
    LaunchedEffect(active) { named = active; lastNamed = active }
    val half = (NavPillW * tabs.size + 4.dp * (tabs.size - 1) + NavNameW) / 2
    Row(
        Modifier.align(Alignment.TopCenter).zIndex(1f).width(half * 2).padding(top = Grid.HeaderTop).height(26.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
    ) {
        tabs.forEach { tab ->
            NavPill(
                tab = tab,
                active = tab == active,
                named = tab == named && tab.named,
                tip = tip.on == tab,
                modifier = (if (tab == active) Modifier.focusRequester(firstFocus) else Modifier)
                    .then(if (toNotice && tab == tabs.last()) Modifier.leadsToUpdate() else Modifier),
                onFocused = { sound.play(); onFocused() },
                onFocusChange = { f -> if (f) focused = tab else if (focused == tab) focused = null },
                onClick = { onSelect(tab) },
                onDown = onDown,
            )
        }
    }
}
private val NavPillW = 34.dp
/** What the names take, about: the nav is centred with one of them open. */
private val NavNameW = 50.dp

/**
 * Opens search / settings from a pushed page's [HeaderTabs] — on top of that page, so Back
 * returns to it (the top nav's tab switch would pop to Home instead). Provided by the roots;
 * null = no header icons (previews, tests).
 */
val LocalHeaderTabs = staticCompositionLocalOf<((NavTab) -> Unit)?> { null }

/** The icons a pushed page's header carries, in the top nav's order. */
val HeaderTabList = listOf(NavTab.SEARCH, NavTab.SETTINGS)

/**
 * Search · settings at the top of the pages pushed over the tabs (Details, Person, Collection):
 * the top nav's icon pills (same focus look, chime and keys), in the header row just left of
 * the status cluster (avatars · clock · Wi-Fi). Up from the page's top row reaches them (2-D
 * focus search: they're the only focusables above it), Left / Right move between them, Down
 * returns to [downTo] (else the next focusable below), OK opens the tab on top of the page.
 * The web draws the same (tv/web/src/ui/chrome.ts headerTabs).
 */
@Composable
fun BoxScope.HeaderTabs(downTo: FocusRequester? = null) {
    val open = LocalHeaderTabs.current ?: return
    val sound = LocalNavSound.current
    val focus = LocalFocusManager.current
    val statusW = with(LocalDensity.current) { HeaderChrome.statusWidth.toDp() }
    // dims with a full-screen overlay (card menu, sheet), like the status cluster beside it
    val dim by animateFloatAsState(if (HeaderChrome.modal > 0) 0.3f else 1f, tween(Motion.T_DIM), label = "headerTabsDim")
    val tip = remember { NavTip() }
    var focused by remember { mutableStateOf<NavTab?>(null) }
    LaunchedEffect(focused) { tip.show(focused) }
    Row(
        Modifier.align(Alignment.TopEnd).zIndex(1f).padding(end = Grid.HeaderSide + statusW + 8.dp, top = Grid.HeaderTop).height(26.dp)
            .graphicsLayer { alpha = dim },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        HeaderTabList.forEach { tab ->
            NavPill(
                tab = tab, active = false, named = false, tip = tip.on == tab, modifier = Modifier,
                onFocused = { sound.play() },
                onFocusChange = { f -> if (f) focused = tab else if (focused == tab) focused = null },
                onClick = { open(tab) },
                onDown = { if (downTo == null || runCatching { downTo.requestFocus() }.isFailure) focus.moveFocus(FocusDirection.Down) },
                rest = HeaderTabRest,
            )
        }
    }
}

/** The header icons' resting colour: a little brighter than the nav's 48 % (they sit over backdrops). */
private val HeaderTabRest = LumenColors.Text2.copy(alpha = 0.72f)

@Composable
private fun NavPill(
    tab: NavTab, active: Boolean, named: Boolean, tip: Boolean, modifier: Modifier,
    onFocused: () -> Unit, onFocusChange: (Boolean) -> Unit, onClick: () -> Unit, onDown: () -> Unit,
    rest: Color = LumenColors.Text2.copy(alpha = 0x7A / 255f),
) {
    var focused by remember { mutableStateOf(false) }
    val keys = remember { SelectKeyState() }
    val fill by animateFloatAsState(if (focused) 1f else 0f, tween(110), label = "navFill")
    val scale by animateFloatAsState(if (focused && !named) 1.06f else 1f, Motion.springPress(), label = "navScale")
    val fg by animateColorAsState(
        when { focused -> LumenColors.OnLight; active -> Color.White; else -> rest }, tween(110), label = "navFg",
    )
    val open = animateFloatAsState(if (named) 1f else 0f, tween(if (LocalLightweight.current) Motion.T_FAST else 260, easing = Motion.EaseOut), label = "navName")
    Box(
        modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .onFocusChanged { val f = it.isFocused; if (f != focused) { if (f) onFocused(); onFocusChange(f) }; focused = f }
            .onKeyEvent { e ->
                val ev = e.nativeKeyEvent
                if (ev.action == KeyEvent.ACTION_DOWN && ev.keyCode == KeyEvent.KEYCODE_DPAD_DOWN) { onDown(); true }
                else keys.handle(ev, onClick)
            }
            .focusable()
            .semantics { contentDescription = tab.label }
            .background(Color.White.copy(alpha = 0.94f * fill), RoundedCornerShape(99.dp))
            // fixed pill height; the label's line box is trimmed to the glyphs (no font padding),
            // so the word sits on the pill's optical centre instead of riding high
            .height(24.dp)
            .padding(horizontal = 11.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Canvas(Modifier.size(12.dp)) { navIcon(tab, fg) }
            // 7 dp between the drawn shapes: the note leaves more of its box free than the others
            if (tab.named) Txt(
                tab.label, NavLabel.copy(color = fg),
                Modifier.graphicsLayer { alpha = open.value; clip = open.value < 1f }.layout { m, c ->
                    val p = m.measure(c)
                    layout((p.width * open.value).roundToInt(), p.height) { p.place(0, 0) }
                }.padding(start = if (tab == NavTab.MUSIC) 5.dp else 6.dp),
            )
        }
        if (active) {
            // the dot sits 3 dp under the pill (outside it; the pill isn't clipped)
            Box(Modifier.align(Alignment.BottomCenter).offset(y = 8.dp).size(4.dp).graphicsLayer { alpha = 1f - fill }.background(LumenColors.Accent, CircleShape))
        }
        NavTipLabel(tab.label, tip, Modifier.align(Alignment.BottomCenter))
    }
}

/** [name] under its icon; it takes no room and no focus. */
@Composable
private fun NavTipLabel(name: String, on: Boolean, modifier: Modifier) {
    val light = LocalLightweight.current
    val a by animateFloatAsState(if (on) 1f else 0f, if (light || !on) snap() else tween(200, easing = Motion.EaseOut), label = "navTip")
    if (!on && a == 0f) return
    val shape = RoundedCornerShape(6.dp)
    Box(
        modifier.layout { m, _ ->
            val p = m.measure(Constraints())
            layout(0, 0) { p.place(-p.width / 2, (5 + 3 * (1f - a)).dp.roundToPx()) }
        }
            .graphicsLayer { alpha = a }
            .background(Color(0xFF171D2A), shape).border(1.dp, Color(0x21FFFFFF), shape)
            .height(20.dp).padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) { Txt(name, LumenType.style(10.sp, FontWeight.SemiBold, LumenColors.Text, letterSpacing = 0.1.sp)) }
}

/** Nav label: line box trimmed to the cap/descender area and centred (Manrope's padding is uneven). */
private val NavLabel = LumenType.Nav.copy(
    lineHeight = 12.5.sp,
    lineHeightStyle = LineHeightStyle(
        alignment = LineHeightStyle.Alignment.Center,
        trim = LineHeightStyle.Trim.Both,
    ),
    platformStyle = PlatformTextStyle(includeFontPadding = false),
)

/**
 * The settings cog in a 24-unit box scaled by [s]: an 8-toothed outline around a centre hole
 * (the earlier circle-with-rays read as a brightness / sun icon). Shared by the TV nav and the
 * phone tab bar; the web draws the same shape (tv/web/src/ui/chrome.ts gearIcon).
 */
fun DrawScope.drawGear(fg: Color, s: Float) {
    val c = 12f * s
    val path = Path()
    for (k in 0 until 8) {
        val mid = k * 45.0
        // per tooth: root, tip, tip, root (angles in degrees around the centre)
        listOf(8.2f to mid - 19.0, 11.6f to mid - 10.0, 11.6f to mid + 10.0, 8.2f to mid + 19.0).forEachIndexed { i, (r, deg) ->
            val a = Math.toRadians(deg)
            val x = c + Math.cos(a).toFloat() * r * s * 0.86f
            val y = c + Math.sin(a).toFloat() * r * s * 0.86f
            if (k == 0 && i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
    }
    path.close()
    val stroke = Stroke(width = 2.1f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)
    drawPath(path, fg, style = stroke)
    drawCircle(fg, radius = 3.1f * s, center = Offset(c, c), style = Stroke(2.1f * s))
}
