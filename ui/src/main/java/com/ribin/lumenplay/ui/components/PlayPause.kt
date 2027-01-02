package com.ribin.lumenplay.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import com.ribin.lumenplay.ui.theme.LocalLightweight
import com.ribin.lumenplay.ui.theme.Motion

/**
 * Play turning into pause and back: the two cross-fade over a quarter turn. The one change of this kind
 * in the app: the players' big button, and everything in music that plays and pauses. Web port:
 * tv/web/src/ui/playPause.ts.
 */
@Composable
fun PlayPause(playing: Boolean, size: Dp, modifier: Modifier = Modifier, play: DrawScope.() -> Unit, pause: DrawScope.() -> Unit) {
    val m by animateFloatAsState(if (playing) 1f else 0f, if (LocalLightweight.current) snap() else tween(Motion.T_FADE), label = "playPause")
    Box(modifier.size(size)) {
        Canvas(Modifier.size(size).graphicsLayer { rotationZ = 90f * (1f - m); alpha = m }) { pause() }
        Canvas(Modifier.size(size).graphicsLayer { rotationZ = -90f * m; alpha = 1f - m }) { play() }
    }
}
