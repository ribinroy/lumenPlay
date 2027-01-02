package com.ribin.lumenplay.ui.phone

import com.ribin.lumenplay.edition
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.draw.drawBehind
import com.ribin.lumenplay.ui.components.LocalNavTabs
import com.ribin.lumenplay.ui.components.navIcon
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ribin.lumenplay.R
import com.ribin.lumenplay.ui.components.HeaderUser
import com.ribin.lumenplay.ui.components.HeaderTabList
import com.ribin.lumenplay.ui.components.LocalHeaderTabs
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.ribin.lumenplay.ui.components.LocalProfileSwitch
import com.ribin.lumenplay.ui.components.NavTab
import com.ribin.lumenplay.ui.components.ServerMark
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.components.LocalSignedOutServers
import com.ribin.lumenplay.ui.settings.Avatar
import com.ribin.lumenplay.ui.theme.LocalAppSettings
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType
import com.ribin.lumenplay.ui.theme.Motion
import androidx.compose.runtime.MutableIntState
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.runningFold

/** Height of the bottom tab bar (above the system navigation inset): the web phone mode's 58 px. */
val TAB_BAR_H: Dp = 58.dp

/** Room the now-playing bar takes at the bottom (0 without one). Already part of [LocalTabBarSpace]. */
val LocalMusicBarSpace = compositionLocalOf { 0.dp }

/** The foot of a pushed page's scroll: clear of the system's navigation and of the now-playing bar. */
@Composable
fun Modifier.pageFoot(): Modifier = windowInsetsPadding(WindowInsets.navigationBars).padding(bottom = LocalMusicBarSpace.current)

/** Bottom space a tab screen leaves for the tab bar (0 on screens without it). */
val LocalTabBarSpace = staticCompositionLocalOf { 0.dp }

/** How many [PhoneSheet]s are open: the tab bar slides away under an open sheet (null = no tab bar). */
val LocalOpenSheets = staticCompositionLocalOf<MutableIntState?> { null }

/** The fixed top band (status bar + 56 dp) a tab screen starts under. */
val TOP_BAR_H: Dp = 56.dp

/**
 * The bottom tab bar (web phone mode `html.m-phone .topnav`) in the TV look: Home · Movies ·
 * Shows · … · search · settings as the TV nav's icons with its accent dot, on frosted glass with
 * a lit top rim. [backdrop] is what it blurs (the whole screen above it).
 */
@Composable
fun TabBar(active: NavTab?, backdrop: Backdrop?, onTab: (NavTab) -> Unit, modifier: Modifier = Modifier) {
    val light = LocalAppSettings.current.display.lightweightMode
    val haptic = LocalHapticFeedback.current
    // the selection glides between tabs (read in the layer phase only: no recomposition per frame)
    val tabs = LocalNavTabs.current
    val index = tabs.indexOf(active).coerceAtLeast(0)
    val pos = remember { Animatable(index.toFloat()) }
    LaunchedEffect(index) {
        if (light) pos.snapTo(index.toFloat())
        else pos.animateTo(index.toFloat(), spring(dampingRatio = 0.72f, stiffness = 520f))
    }
    val pillA by animateFloatAsState(if (active != null) 1f else 0f, tween(Motion.T_FADE), label = "pill")
    Column(
        modifier.fillMaxWidth()
            .backdropBlur(RectangleShape, 28.dp, backdrop)
            .background(Brush.verticalGradient(listOf(Color(0xD90A0D14), Color(0xF205070D))))
            .border(1.dp, Brush.verticalGradient(0f to LumenColors.Edge, 0.3f to Color.Transparent), RectangleShape),
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth().height(TAB_BAR_H).padding(horizontal = 6.dp)) {
            val unit = maxWidth / tabs.size
            // the frosted capsule behind the active tab (TV focus pill, on glass): it slides
            // (drawn from the animated position in the draw phase: no recomposition per frame)
            val fillTop = Color(0x2EFFFFFF)
            val fillBottom = LumenColors.Fill
            val edgeTop = Color(0x47FFFFFF)
            val edgeBottom = LumenColors.Card
            Spacer(
                Modifier.fillMaxSize().drawBehind {
                    if (pillA <= 0f) return@drawBehind
                    val u = unit.toPx()
                    val w = minOf(u - 6.dp.toPx(), 64.dp.toPx())
                    val x = (pos.value.coerceIn(0f, (tabs.size - 1).toFloat()) + 0.5f) * u - w / 2f
                    val top = 8.dp.toPx()
                    val h = size.height - 16.dp.toPx()
                    val r = CornerRadius(h / 2f)
                    drawRoundRect(Brush.verticalGradient(listOf(fillTop, fillBottom), top, top + h), Offset(x, top), Size(w, h), r, alpha = pillA)
                    val e = 1.dp.toPx()
                    drawRoundRect(
                        Brush.verticalGradient(listOf(edgeTop, edgeBottom), top, top + h),
                        Offset(x + e / 2, top + e / 2), Size(w - e, h - e), CornerRadius(h / 2f - e / 2), style = Stroke(e), alpha = pillA,
                    )
                },
            )
            Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                tabs.forEach { tab ->
                    TabItem(tab, tab == active, light, Modifier.weight(1f)) {
                        if (tab != active) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onTab(tab)
                    }
                }
            }
        }
        Box(Modifier.windowInsetsPadding(WindowInsets.navigationBars))
    }
}

@Composable
private fun TabItem(tab: NavTab, active: Boolean, light: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val a by animateFloatAsState(if (active) 1f else 0f, tween(if (light) 0 else 200), label = "tab")
    // a small bounce when a tab becomes the active one
    val bounce = remember { Animatable(1f) }
    LaunchedEffect(active) {
        if (active && !light) {
            bounce.snapTo(0.86f)
            bounce.animateTo(1f, spring(dampingRatio = 0.42f, stiffness = 700f))
        }
    }
    val fg = lerp(Color(0x8CEEF1F6), Color.White, a)
    Box(modifier.fillMaxHeight().press(0.86f, onClick = onClick), contentAlignment = Alignment.Center) {
        Box(Modifier.graphicsLayer { scaleX = bounce.value; scaleY = bounce.value }, contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(24.dp).semantics { contentDescription = tab.label }) { navIcon(tab, fg) }
        }
        // the TV nav's accent dot, under the active tab's capsule
        Box(Modifier.align(Alignment.BottomCenter).offset(y = (-6).dp).size(4.dp).graphicsLayer { alpha = a; scaleX = a; scaleY = a }.background(LumenColors.Accent, CircleShape))
    }
}

/**
 * Hides the tab bar while the content scrolls down and brings it back on any scroll up
 * (a nested-scroll observer on the screens: it consumes nothing). [offset] 0 = shown, 1 = hidden.
 */
class TabBarScroll {
    var hidden by mutableStateOf(false)
    val connection = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            if (available.y < -6f) hidden = true else if (available.y > 6f) hidden = false
            return Offset.Zero
        }
    }
}

/** Re-tapping the active tab: the tab's screen scrolls to the top. */
val LocalTabReselect = staticCompositionLocalOf<SharedFlow<NavTab>> { MutableSharedFlow() }

/** Scrolls [scroll] to the top when [tab] is re-tapped in the tab bar. */
@Composable
fun ScrollToTopOnReselect(tab: NavTab, scroll: suspend () -> Unit) {
    val flow = LocalTabReselect.current
    LaunchedEffect(flow, tab) { flow.collect { if (it == tab) scroll() } }
}

/** How far the top band's soft edge runs past the header (or past what [TopBar]'s `below` adds). */
private val BAND_EDGE: Dp = 20.dp

/** The band comes after this much scrolling and goes before that much (dp): a page resting in between can't make it flicker. */
private const val BAND_ON = 8f
private const val BAND_OFF = 4f

/** Is the top band there, [scrolled] dp down the page? [was]: it was until now. */
internal fun bandShown(was: Boolean, scrolled: Float): Boolean = scrolled > if (was) BAND_OFF else BAND_ON

/** How far a page is scrolled, for [TopBar] (px; past its first item: far). */
fun LazyListState.scrolled(): Int = if (firstVisibleItemIndex > 0) Int.MAX_VALUE else firstVisibleItemScrollOffset
fun LazyGridState.scrolled(): Int = if (firstVisibleItemIndex > 0) Int.MAX_VALUE else firstVisibleItemScrollOffset

/**
 * The top of a tab screen: the logo left, the signed-in accounts right (the TV header's account
 * chips). While the page's content passes under them, a dark frosted band keeps them (and the
 * phone's clock) readable; at the top of the page there is none. [scrolled]: how far down the page
 * is, in px (a page whose content stays below the header leaves it out). [below]: more the band
 * covers under the header, for what stays there (Search's field).
 */
@Composable
fun TopBar(users: List<HeaderUser>, scrolled: () -> Int = { 0 }, below: Dp = 0.dp) {
    val backdrop = LocalScreenBackdrop.current
    val light = LocalAppSettings.current.display.lightweightMode
    val density = LocalDensity.current.density
    val now by rememberUpdatedState(scrolled)
    // the scroll is read in the flow, the fade in the draw phase: no recomposition for either
    val band = remember { Animatable(if (Snapshot.withoutReadObservation { bandShown(false, scrolled() / density) }) 1f else 0f) }
    LaunchedEffect(density, light) {
        snapshotFlow { now() / density }
            .runningFold(band.targetValue > 0f) { was, y -> bandShown(was, y) }
            .distinctUntilChanged()
            .collectLatest { on -> if (light) band.snapTo(if (on) 1f else 0f) else band.animateTo(if (on) 1f else 0f, tween(Motion.T_FAST)) }
    }
    Box(Modifier.fillMaxWidth()) {
        // the band: frosted copy of the page + the sign-in's dark fade, fading out at its bottom
        // edge (a mask on its own layer, so the logo and avatars stay crisp)
        Box(
            Modifier.matchParentSize()
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen; alpha = band.value }
                .drawWithCache {
                    val fade = Brush.verticalGradient(listOf(Color.Black, Color.Transparent), startY = size.height - BAND_EDGE.toPx())
                    onDrawWithContent {
                        if (band.value == 0f) return@onDrawWithContent // (nor is anything blurred)
                        drawContent()
                        drawRect(fade, blendMode = BlendMode.DstIn)
                    }
                }
                .backdropBlur(RectangleShape, 24.dp, backdrop)
                .background(Brush.verticalGradient(0f to Color(0xF205070D), 0.7f to Color(0xD905070D), 1f to Color(0x9905070D))),
        )
        TopBarContent(users, below)
    }
}

@Composable
private fun TopBarContent(users: List<HeaderUser>, below: Dp) {
    Box(
        Modifier.fillMaxWidth()
            .windowInsetsPadding(WindowInsets.statusBars)
            // the logo / avatars centred in the usual 56 dp; the band runs on so its fade sits
            // below them, over the content scrolling up
            .padding(bottom = below + BAND_EDGE)
            .height(TOP_BAR_H)
            .padding(horizontal = 16.dp),
    ) {
        Image(painterResource(R.drawable.logo_mark), edition.name, Modifier.align(Alignment.CenterStart).size(TvScale.dp(26f)))
        // with several profiles the accounts are the TV header's switcher: a tap opens "Who's watching?"
        val switch = LocalProfileSwitch.current
        Row(
            Modifier.align(Alignment.CenterEnd).then(if (switch != null && users.isNotEmpty()) Modifier.press(0.92f, onClick = switch.open) else Modifier),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val signedOut = LocalSignedOutServers.current
            users.take(3).forEach { u ->
                // a signed-out server: dimmed, amber "!" top-right (the TV header's mark)
                val out = signedOut.any { it.key == u.server.key }
                Box(if (out) Modifier.semantics { contentDescription = "${u.server.name}: signed out" } else Modifier) {
                    Avatar(u.server, u.server.kind, u.user, 30.dp, Modifier.graphicsLayer { alpha = if (out) 0.55f else 1f })
                    if (out) Box(
                        Modifier.align(Alignment.TopEnd).offset(x = 3.dp, y = (-3).dp).size(12.dp)
                            .border(1.dp, LumenColors.Bg, CircleShape).padding(1.dp).background(LumenColors.Wait, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) { Txt("!", LumenType.style(8.sp, FontWeight.ExtraBold, LumenColors.OnLight, lineHeight = 9.sp)) }
                    Box(Modifier.align(Alignment.BottomEnd).offset(x = 3.dp, y = 3.dp).size(14.dp).background(Color(0xFF0A0C12), RoundedCornerShape(4.dp)), contentAlignment = Alignment.Center) {
                        ServerMark(u.server.kind, size = 9.dp)
                    }
                }
            }
        }
    }
}

/**
 * Search · settings on a pushed page (Details, Person, Collection), top right in the usual
 * 56 dp band: the Back button's round glass buttons with the tab bar's glyphs (the web's
 * mobile header icons). A tap opens the tab on top of the page; Back returns.
 */
@Composable
fun BoxScope.PhoneHeaderTabs() {
    val open = LocalHeaderTabs.current ?: return
    Row(
        Modifier.align(Alignment.TopEnd)
            .windowInsetsPadding(WindowInsets.statusBars)
            .padding(end = 16.dp, top = (TOP_BAR_H - 36.dp) / 2),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        HeaderTabList.forEach { tab ->
            CircleBtn(Modifier.semantics { contentDescription = tab.label }, size = 36.dp, onClick = { open(tab) }) {
                Canvas(Modifier.size(20.dp)) { navIcon(tab, Color.White) }
            }
        }
    }
}
