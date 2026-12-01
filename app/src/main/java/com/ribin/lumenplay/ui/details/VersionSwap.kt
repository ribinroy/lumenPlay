package com.ribin.lumenplay.ui.details

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.ribin.lumenplay.ui.theme.LocalLightweight
import com.ribin.lumenplay.ui.theme.Motion

/**
 * Version switch on Details (Plex ↔ Jellyfin copy): only what changes moves. Each changed
 * field slides out and its new value slides in horizontally in the direction of the move
 * (picking the right-hand version → content moves left), lines staggered ~30 ms; unchanged
 * fields stay perfectly still (same value → no transition at all); chips that appear /
 * disappear scale + fade. Changes that are not a user switch (data arriving) swap
 * instantly. Lightweight mode: a plain short cross-fade.
 */
@Immutable
data class SwitchSpec(val seq: Int, val dir: Int)

val LocalSwitch = staticCompositionLocalOf { SwitchSpec(0, 0) }

@Composable
fun ProvideSwitch(seq: Int, dir: Int, content: @Composable () -> Unit) {
    val spec = remember(seq, dir) { SwitchSpec(seq, dir) }
    CompositionLocalProvider(LocalSwitch provides spec, content = content)
}

/** A field that animates when [value] changes because of a version switch. [line] = stagger order. */
@Composable
fun <T> Swap(value: T, line: Int, modifier: Modifier = Modifier, content: @Composable (T) -> Unit) {
    val sw = LocalSwitch.current
    val light = LocalLightweight.current
    val shift = with(LocalDensity.current) { 22.dp.roundToPx() }
    AnimatedContent(
        targetState = Tagged(sw.seq, sw.dir, value),
        modifier = modifier,
        contentAlignment = Alignment.CenterStart,
        transitionSpec = { switchTransform(initialState.seq != targetState.seq, targetState.dir, line, shift, light) },
        contentKey = { it.value },
        label = "swap",
    ) { t -> content(t.value) }
}

private class Tagged<T>(val seq: Int, val dir: Int, val value: T) {
    override fun equals(other: Any?) = other is Tagged<*> && other.seq == seq && other.value == value
    override fun hashCode() = 31 * seq + (value?.hashCode() ?: 0)
}

private fun switchTransform(animated: Boolean, dir: Int, line: Int, shift: Int, light: Boolean): ContentTransform {
    if (!animated) return EnterTransition.None togetherWith ExitTransition.None
    if (light) return ContentTransform(fadeIn(tween(140)), fadeOut(tween(100)), sizeTransform = null)
    val d = line * 30
    val towards = if (dir >= 0) -1 else 1 // right-hand pick → content moves left
    val enter = slideInHorizontally(tween(280, d, Motion.EaseOut)) { -towards * shift } + fadeIn(tween(220, d + 40, Motion.EaseOut))
    val exit = slideOutHorizontally(tween(Motion.T_DIM, d, Motion.EaseIn)) { towards * shift } + fadeOut(tween(140, d, Motion.EaseIn))
    // no size animation: the line keeps the larger of both sizes for ~300 ms (no relayout per frame)
    return ContentTransform(enter, exit, sizeTransform = null)
}

/** Chips that appear scale + fade in and disappear scale + fade out; chips in both versions stay still. */
@Composable
fun SwapChips(chips: List<String>, chip: @Composable (String) -> Unit) {
    val light = LocalLightweight.current
    // every chip seen, in order (so a leaving chip can animate out where it was)
    val shown = remember { LinkedHashMap<String, MutableTransitionState<Boolean>>() }
    val first = remember { booleanArrayOf(true) }
    chips.forEach { c -> shown.getOrPut(c) { MutableTransitionState(first[0]) } } // chips of the first frame: already in place
    first[0] = false
    val gone = shown.filter { (k, s) -> k !in chips && s.isIdle && !s.currentState }.keys
    gone.forEach(shown::remove)
    shown.forEach { (label, state) ->
        state.targetState = label in chips
        key(label) {
            AnimatedVisibility(
                visibleState = state,
                enter = if (light) fadeIn(tween(140)) else scaleIn(tween(240, 60, Motion.EaseOut), initialScale = 0.7f) + fadeIn(tween(Motion.T_UI, 60)),
                exit = if (light) fadeOut(tween(100)) else scaleOut(tween(160, easing = Motion.EaseIn), targetScale = 0.7f) + fadeOut(tween(140)),
            ) { chip(label) }
        }
    }
}
