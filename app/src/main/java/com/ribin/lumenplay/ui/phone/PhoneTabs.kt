package com.ribin.lumenplay.ui.phone

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.draw.drawBehind
import com.ribin.lumenplay.ui.components.LocalNavTabs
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
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.draw.drawWithContent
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
import com.ribin.lumenplay.ui.components.drawGear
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

/** Height of the bottom tab bar (above the system navigation inset): the web phone mode's 58 px. */
val TAB_BAR_H: Dp = 58.dp

/** Bottom space a tab screen leaves for the tab bar (0 on screens without it). */
val LocalTabBarSpace = staticCompositionLocalOf { 0.dp }

/** How many [PhoneSheet]s are open: the tab bar slides away under an open sheet (null = no tab bar). */
val LocalOpenSheets = staticCompositionLocalOf<MutableIntState?> { null }

/** The fixed top band (status bar + 56 dp) a tab screen starts under. */
val TOP_BAR_H: Dp = 56.dp

/**
 * The bottom tab bar (web phone mode `html.m-phone .topnav`) in the TV look: Home · Movies ·
 * Shows · search · settings with the TV nav's type, icons and accent dot, on frosted glass with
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
            // with Favorites (six tabs) the icon tabs narrow so every label fits; five tabs: equal slots
            val weights = tabWeights(tabs)
            val unit = maxWidth / weights.sum()
            val starts = weights.runningFold(0f) { a, w -> a + w }
            // the frosted capsule behind the active tab (TV focus pill, on glass): it slides
            // (drawn from the animated position in the draw phase: no recomposition per frame)
            val fillTop = Color(0x2EFFFFFF)
            val fillBottom = LumenColors.Fill
            val edgeTop = Color(0x47FFFFFF)
            val edgeBottom = LumenColors.Card
            Spacer(
                Modifier.fillMaxSize().drawBehind {
                    if (pillA <= 0f) return@drawBehind
                    val p = pos.value.coerceIn(0f, (weights.size - 1).toFloat())
                    val i = p.toInt().coerceAtMost(weights.size - 1)
                    val f = p - i
                    val j = (i + 1).coerceAtMost(weights.size - 1)
                    val u = unit.toPx()
                    val x = (starts[i] + (starts[j] - starts[i]) * f) * u + 4.dp.toPx()
                    val w = (weights[i] + (weights[j] - weights[i]) * f) * u - 8.dp.toPx()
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
                tabs.forEachIndexed { k, tab ->
                    TabItem(tab, tab == active, light, Modifier.weight(weights[k])) {
                        if (tab != active) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onTab(tab)
                    }
                }
            }
        }
        Box(Modifier.windowInsetsPadding(WindowInsets.navigationBars))
    }
}

/** Slot widths: equal, except that with six tabs (Favorites shown) the icon tabs give room to the labels. */
internal fun tabWeights(tabs: List<NavTab>): List<Float> =
    tabs.map { if (tabs.size > 5 && it.phoneLabel == null) (if (tabs.size > 6) 0.55f else 0.62f) else 1f }

/** A phone's bar has no room for "Live TV" beside the other names: there it is an icon. */
private val NavTab.phoneLabel: String? get() = label.takeIf { this != NavTab.LIVE }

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
            val crowded = LocalNavTabs.current.size > 6
            tab.phoneLabel?.let { Txt(it, LumenType.style(TvScale.sp(if (crowded) 10.6f else 11.5f), FontWeight.Bold, fg)) }
                ?: Canvas(Modifier.size(22.dp).semantics { contentDescription = tab.label ?: tab.name.lowercase() }) { navIcon(tab, fg) }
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

/** The TV nav's search / settings glyphs (ui/components/Header TopNav). */
fun DrawScope.navIcon(tab: NavTab, fg: Color) {
    val s = size.width / 24f
    val stroke = Stroke(width = 2.3f * s, cap = StrokeCap.Round)
    if (tab == NavTab.SEARCH) {
        drawCircle(fg, radius = 6.5f * s, center = Offset(10.5f * s, 10.5f * s), style = stroke)
        drawLine(fg, Offset(15.4f * s, 15.4f * s), Offset(20f * s, 20f * s), strokeWidth = 2.4f * s, cap = StrokeCap.Round)
    } else if (tab == NavTab.LIVE) {
        // a TV set with its aerial
        drawRoundRect(fg, Offset(3.5f * s, 8f * s), Size(17f * s, 11.5f * s), CornerRadius(2.6f * s), style = stroke)
        drawLine(fg, Offset(12f * s, 8f * s), Offset(8f * s, 3.8f * s), strokeWidth = 2.1f * s, cap = StrokeCap.Round)
        drawLine(fg, Offset(12f * s, 8f * s), Offset(16f * s, 3.8f * s), strokeWidth = 2.1f * s, cap = StrokeCap.Round)
    } else {
        drawGear(fg, s)
    }
}

/**
 * The top band of a tab screen: the logo left, the signed-in accounts right (the TV header's
 * account chips), over a fade so content scrolls under it.
 */
@Composable
fun TopBar(users: List<HeaderUser>, modifier: Modifier = Modifier) {
    val backdrop = LocalScreenBackdrop.current
    Box(modifier.fillMaxWidth()) {
        // the band: frosted copy of the page + the sign-in's dark fade, fading out at its bottom
        // edge (a mask on its own layer, so the logo and avatars stay crisp)
        Box(
            Modifier.matchParentSize()
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    drawRect(Brush.verticalGradient(0.72f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
                }
                .backdropBlur(RectangleShape, 24.dp, backdrop)
                .background(Brush.verticalGradient(0f to Color(0xF205070D), 0.7f to Color(0xD905070D), 1f to Color(0x9905070D))),
        )
        TopBarContent(users)
    }
}

@Composable
private fun TopBarContent(users: List<HeaderUser>) {
    Box(
        Modifier.fillMaxWidth()
            .windowInsetsPadding(WindowInsets.statusBars)
            // the logo / avatars centred in the usual 56 dp; the band runs 20 dp further so its
            // fade sits below them, over the content scrolling up
            .padding(bottom = 20.dp)
            .height(TOP_BAR_H)
            .padding(horizontal = 16.dp),
    ) {
        Image(painterResource(R.drawable.logo_mark), "LumenPlay", Modifier.align(Alignment.CenterStart).size(TvScale.dp(26f)))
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
            CircleBtn(Modifier.semantics { contentDescription = if (tab == NavTab.SEARCH) "Search" else "Settings" }, size = 36.dp, onClick = { open(tab) }) {
                Canvas(Modifier.size(20.dp)) { navIcon(tab, Color.White) }
            }
        }
    }
}
