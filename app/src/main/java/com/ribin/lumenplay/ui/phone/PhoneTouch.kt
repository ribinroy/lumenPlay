package com.ribin.lumenplay.ui.phone

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import com.ribin.lumenplay.ui.settings.Spinner
import com.ribin.lumenplay.ui.theme.LumenColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/*
 * Phone touch behaviour shared by the screens: pull-to-refresh on a list's top edge and
 * drag-to-dismiss for bottom sheets. The maths is pure (JVM-tested); the connections plug into
 * the lists' nested scrolling, so the lists keep their own fling and edge overscroll.
 */

/** Pull-to-refresh maths. */
object PullMath {
    /** Pulling past this (dp) and letting go refreshes. */
    const val TRIGGER_DP = 72f
    /** Where the indicator rests while refreshing (dp). */
    const val REST_DP = 56f
    /** The pull follows the finger at half speed (a rubber band). */
    const val RESISTANCE = 0.5f

    /** The pull after a finger move of [dy] px at the list's top (down = positive). */
    fun pull(current: Float, dy: Float, max: Float): Float = (current + dy * RESISTANCE).coerceIn(0f, max)

    /** Whether letting go at [pull] px refreshes ([trigger] px). */
    fun triggers(pull: Float, trigger: Float): Boolean = pull >= trigger
}

/** Bottom-sheet drag maths. */
object SheetDragMath {
    /** Released past this share of the sheet's height, it closes. */
    const val DISMISS_FRACTION = 0.25f
    /** … or flung down faster than this (dp/s). */
    const val DISMISS_VELOCITY_DP = 1200f

    /** The sheet's offset after a drag of [dy] px (it never rises above its rest place). */
    fun offset(current: Float, dy: Float): Float = (current + dy).coerceAtLeast(0f)

    fun dismisses(offset: Float, height: Float, velocity: Float, velocityThreshold: Float): Boolean =
        offset > 0f && (offset >= height * DISMISS_FRACTION || velocity >= velocityThreshold)
}

/** A list's pull-to-refresh: put [connection] on the list's parent, draw [PullIndicator]. */
@Stable
class PullRefreshState internal constructor(
    private val scope: CoroutineScope,
    private val trigger: Float,
    private val rest: Float,
    private val haptic: HapticFeedback,
) {
    internal var onRefresh: () -> Unit = {}
    internal var refreshing: Boolean = false
    private val anim = Animatable(0f)
    /** The current pull, px. */
    val pull: Float get() = anim.value
    val progress: Float get() = (anim.value / trigger).coerceIn(0f, 1f)
    var armedTick by mutableFloatStateOf(0f)
        private set

    internal fun settle(refreshing: Boolean) {
        scope.launch { anim.animateTo(if (refreshing) rest else 0f, spring(dampingRatio = 0.8f, stiffness = 500f)) }
    }

    val connection = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            // pushing the list back up while pulled: shrink the pull first
            if (source == NestedScrollSource.UserInput && available.y < 0f && anim.value > 0f && !refreshing) {
                val before = anim.value
                val after = PullMath.pull(before, available.y / PullMath.RESISTANCE, trigger * 2f)
                scope.launch { anim.snapTo(after) }
                return Offset(0f, (after - before) / PullMath.RESISTANCE)
            }
            return Offset.Zero
        }

        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            // the list is at its top and the finger keeps pulling down
            if (source == NestedScrollSource.UserInput && available.y > 0f && !refreshing) {
                val before = anim.value
                val after = PullMath.pull(before, available.y, trigger * 2f)
                if (before < trigger && after >= trigger) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                scope.launch { anim.snapTo(after) }
                return Offset(0f, available.y)
            }
            return Offset.Zero
        }

        override suspend fun onPreFling(available: Velocity): Velocity {
            if (anim.value <= 0f || refreshing) return Velocity.Zero
            if (PullMath.triggers(anim.value, trigger)) { refreshing = true; onRefresh(); settle(true) } else settle(false)
            return available
        }
    }
}

@Composable
fun rememberPullRefresh(refreshing: Boolean, onRefresh: () -> Unit): PullRefreshState {
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val d = LocalDensity.current
    val state = remember { with(d) { PullRefreshState(scope, PullMath.TRIGGER_DP.dp.toPx(), PullMath.REST_DP.dp.toPx(), haptic) } }
    val cb by rememberUpdatedState(onRefresh)
    val loading by rememberUpdatedState(refreshing)
    state.onRefresh = {
        cb()
        // a reload that finished at once (or never started) still lets the indicator go
        scope.launch {
            kotlinx.coroutines.delay(800)
            if (!loading && state.refreshing) { state.refreshing = false; state.settle(false) }
        }
    }
    // the load finished: the indicator goes back up
    LaunchedEffect(refreshing) {
        if (!refreshing && state.refreshing) { state.refreshing = false; state.settle(false) }
        else if (refreshing && state.refreshing) state.settle(true)
    }
    return state
}

/** The LumenPlay spinner in a small dark-glass disc, sliding down with the pull. */
@Composable
fun BoxScope.PullIndicator(state: PullRefreshState, modifier: Modifier = Modifier) {
    val d = LocalDensity.current
    if (state.pull <= 0.5f) return
    Box(
        modifier.align(Alignment.TopCenter).graphicsLayer {
            translationY = state.pull - with(d) { 44.dp.toPx() }
            alpha = (state.progress * 1.4f).coerceIn(0f, 1f)
            rotationZ = state.progress * 270f
        }.size(40.dp).background(Color(0xE60B0E15), CircleShape).border(1.dp, LumenColors.Border, CircleShape),
        contentAlignment = Alignment.Center,
    ) { Spinner(size = 18.dp) }
}

/** A light haptic tick for a toggle switching (not for plain taps). */
@Composable
fun rememberToggleTick(): () -> Unit {
    val h = LocalHapticFeedback.current
    return remember(h) { { h.performHapticFeedback(HapticFeedbackType.TextHandleMove) } }
}
