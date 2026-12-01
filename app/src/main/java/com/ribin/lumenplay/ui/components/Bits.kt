package com.ribin.lumenplay.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType
import com.ribin.lumenplay.ui.theme.Motion

/** `.chip-t`: tiny outlined tech chip ("4K", "HDR10", "ATMOS"). */
@Composable
fun TechChip(text: String, modifier: Modifier = Modifier) {
    Box(
        modifier.height(16.dp).border(1.dp, Color(0x38FFFFFF), RoundedCornerShape(4.dp)).padding(horizontal = 5.dp),
        contentAlignment = Alignment.Center,
    ) { Txt(text, LumenType.Chip) }
}

/**
 * `.prog`: 4 dp track with the accent gradient fill. The fill animates 0 → value with
 * easeOut 300 ms on first appearance only (motion §4).
 */
@Composable
fun ProgressBar(progress: Float, width: Dp, modifier: Modifier = Modifier, animate: Boolean = true) {
    val p = remember { Animatable(if (animate) 0f else progress) }
    LaunchedEffect(progress) { p.animateTo(progress.coerceIn(0f, 1f), tween(300, easing = Motion.EaseOut)) }
    Box(modifier.width(width).height(4.dp).clip(RoundedCornerShape(2.dp)).background(Color(0x29FFFFFF))) {
        Box(
            Modifier.fillMaxHeight().width(width * p.value).clip(RoundedCornerShape(2.dp)).background(LumenColors.ProgressBrush),
        )
    }
}

/** "·" separator used in meta lines. */
@Composable
fun Dot(style: TextStyle = LumenType.Meta) {
    Txt("·", style.copy(color = style.color.copy(alpha = style.color.alpha * 0.6f)), Modifier.padding(horizontal = 6.dp))
}
