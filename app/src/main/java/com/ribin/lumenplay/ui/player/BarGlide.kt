package com.ribin.lumenplay.ui.player

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.MotionDurationScale
import com.ribin.lumenplay.core.playback.SeekGlide
import com.ribin.lumenplay.ui.theme.LocalLightweight
import kotlinx.coroutines.flow.collectLatest

/** What a player's bar should show ([SeekGlide.place]); [exact]: a finger holds it. */
internal data class BarTarget(
    val posMs: Long,
    val scale: Long,
    /** Uptime of the last seek (only jumps close to it glide). */
    val seekedAt: Long,
    val follow: Boolean = false,
    val exact: Boolean = false,
)

/**
 * Where to draw the bar, in ms: [target], gliding there after a seek. It starts at [from] (where the
 * video is when the controls come up, so the press that raised them glides too).
 *
 * The target is read in a snapshotFlow (not in composition) and the value is meant for a draw or
 * layout block, so a seek redraws the bar every frame without recomposing anything.
 */
@Composable
internal fun rememberBarGlide(from: (() -> BarTarget)? = null, target: () -> BarTarget): State<Double> {
    val light = LocalLightweight.current
    val latest by rememberUpdatedState(target)
    val glide = remember { SeekGlide() }
    val shown = remember {
        val start = (from ?: target)()
        glide.place(start.posMs, start.scale, SystemClock.uptimeMillis())
        mutableDoubleStateOf(start.posMs.toDouble())
    }
    LaunchedEffect(light) {
        val system = coroutineContext[MotionDurationScale]
        snapshotFlow { latest() }.collectLatest { t ->
            val now = SystemClock.uptimeMillis()
            val off = system?.scaleFactor == 0f // the system's "remove animations"
            if (t.seekedAt > 0L) glide.seeked(t.seekedAt)
            glide.place(t.posMs, t.scale, now, follow = t.follow, still = light || off || t.exact)
            shown.doubleValue = glide.at(now)
            // (frame times are on the uptime clock)
            while (glide.moving(SystemClock.uptimeMillis())) withFrameMillis { shown.doubleValue = glide.at(it) }
            shown.doubleValue = glide.at(SystemClock.uptimeMillis())
        }
    }
    return shown
}
