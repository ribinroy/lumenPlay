package com.ribin.lumenplay.ui.components

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.delay

/**
 * [AmbientGlow] in the colour [wanted] by the focused card, retargeted at most every 250 ms (no
 * strobing while gliding). [wanted] is read in here only: a new colour recomposes the glow,
 * not the screen.
 */
@Composable
internal fun ThrottledGlow(wanted: () -> Color, modifier: Modifier = Modifier) {
    var ambient by remember { mutableStateOf(wanted()) }
    var ambientAt by remember { mutableLongStateOf(0L) }
    LaunchedEffect(wanted()) {
        val wait = 250L - (SystemClock.uptimeMillis() - ambientAt)
        if (wait > 0) delay(wait)
        ambient = wanted()
        ambientAt = SystemClock.uptimeMillis()
    }
    AmbientGlow(ambient, modifier)
}
