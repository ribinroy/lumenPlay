package com.ribin.lumenplay.ui.phone

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ribin.lumenplay.R
import com.ribin.lumenplay.ui.components.HeaderUser
import com.ribin.lumenplay.ui.components.NavTab
import com.ribin.lumenplay.ui.components.ServerMark
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.settings.Avatar
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType

/** Height of the bottom tab bar (above the system navigation inset): the web phone mode's 58 px. */
val TAB_BAR_H: Dp = 58.dp

/** Bottom space a tab screen leaves for the tab bar (0 on screens without it). */
val LocalTabBarSpace = staticCompositionLocalOf { 0.dp }

/** The fixed top band (status bar + 56 dp) a tab screen starts under. */
val TOP_BAR_H: Dp = 56.dp

/**
 * The bottom tab bar (web phone mode `html.m-phone .topnav`) in the TV look: Home · Movies ·
 * Shows · search · settings with the TV nav's type, icons and accent dot, on frosted glass with
 * a lit top rim. [backdrop] is what it blurs (the whole screen above it).
 */
@Composable
fun TabBar(active: NavTab?, backdrop: Backdrop?, onTab: (NavTab) -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth()
            .backdropBlur(RectangleShape, 28.dp, backdrop)
            .background(Brush.verticalGradient(listOf(Color(0xD90A0D14), Color(0xF205070D))))
            .border(1.dp, Brush.verticalGradient(0f to Color(0x24FFFFFF), 0.3f to Color.Transparent), RectangleShape),
    ) {
        Row(Modifier.fillMaxWidth().height(TAB_BAR_H), verticalAlignment = Alignment.CenterVertically) {
            NavTab.entries.forEach { tab -> TabItem(tab, tab == active, Modifier.weight(1f)) { onTab(tab) } }
        }
        Box(Modifier.windowInsetsPadding(WindowInsets.navigationBars))
    }
}

@Composable
private fun TabItem(tab: NavTab, active: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val a by animateFloatAsState(if (active) 1f else 0f, tween(160), label = "tab")
    val fg = androidx.compose.ui.graphics.lerp(Color(0x8CEEF1F6), Color.White, a)
    Box(modifier.fillMaxHeight().press(0.92f, onClick = onClick), contentAlignment = Alignment.Center) {
        // the TV nav's accent dot, above the label on a bottom bar (web `.nav-dot`)
        Box(Modifier.align(Alignment.TopCenter).offset(y = 7.dp).size(5.dp).graphicsLayer { alpha = a }.background(LumenColors.Accent, CircleShape))
        if (tab.label != null) Txt(tab.label, LumenType.style(TvScale.sp(11.5f), FontWeight.Bold, fg))
        else Canvas(Modifier.size(22.dp)) { navIcon(tab, fg) }
    }
}

/** The TV nav's search / settings glyphs (ui/components/Header TopNav). */
fun DrawScope.navIcon(tab: NavTab, fg: Color) {
    val s = size.width / 24f
    val stroke = Stroke(width = 2.3f * s, cap = StrokeCap.Round)
    if (tab == NavTab.SEARCH) {
        drawCircle(fg, radius = 6.5f * s, center = Offset(10.5f * s, 10.5f * s), style = stroke)
        drawLine(fg, Offset(15.4f * s, 15.4f * s), Offset(20f * s, 20f * s), strokeWidth = 2.4f * s, cap = StrokeCap.Round)
    } else {
        drawCircle(fg, radius = 3.2f * s, center = Offset(12f * s, 12f * s), style = Stroke(2.2f * s))
        val c = 12f * s
        for (k in 0 until 8) {
            val a = Math.toRadians(k * 45.0)
            val cos = Math.cos(a).toFloat(); val sin = Math.sin(a).toFloat()
            drawLine(fg, Offset(c + cos * 6.2f * s, c + sin * 6.2f * s), Offset(c + cos * 9.2f * s, c + sin * 9.2f * s), strokeWidth = 2.2f * s, cap = StrokeCap.Round)
        }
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
                .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    drawRect(Brush.verticalGradient(0.72f to Color.Black, 1f to Color.Transparent), blendMode = androidx.compose.ui.graphics.BlendMode.DstIn)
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
        Row(Modifier.align(Alignment.CenterEnd), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            users.take(3).forEach { u ->
                Box {
                    Avatar(u.server, u.server.kind, u.user, 30.dp)
                    Box(Modifier.align(Alignment.BottomEnd).offset(x = 3.dp, y = 3.dp).size(14.dp).background(Color(0xFF0A0C12), RoundedCornerShape(4.dp)), contentAlignment = Alignment.Center) {
                        ServerMark(u.server.kind, size = 9.dp)
                    }
                }
            }
        }
    }
}
