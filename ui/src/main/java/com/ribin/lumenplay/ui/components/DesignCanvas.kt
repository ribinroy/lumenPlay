package com.ribin.lumenplay.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import com.ribin.lumenplay.ui.theme.Grid
import com.ribin.lumenplay.ui.theme.LumenColors

/**
 * The fixed 960×540 dp design canvas, scaled uniformly to fit the screen (the stick is
 * density 320, so 1920 px wide == 960 dp → scale 1.0; other TVs keep identical proportions).
 * Every screen lays out in canvas dp.
 */
@Composable
fun DesignCanvas(
    modifier: Modifier = Modifier,
    /** Transparent while the player shows video underneath (see ui/player/VideoHost). */
    background: Color = LumenColors.Bg,
    content: @Composable BoxScope.() -> Unit,
) {
    BoxWithConstraints(modifier.fillMaxSize().background(background), contentAlignment = Alignment.Center) {
        val scale = minOf(maxWidth / Grid.W, maxHeight / Grid.H)
        Box(
            Modifier
                .requiredSize(Grid.W, Grid.H)
                .graphicsLayer { scaleX = scale; scaleY = scale }
                .clipToBounds(),
            content = content,
        )
    }
}
