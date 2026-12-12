package com.ribin.lumenplay.ui.details

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.ribin.lumenplay.LumenPlayApp
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.playback.ThemeController
import com.ribin.lumenplay.core.playback.ThemeSongs
import com.ribin.lumenplay.ui.theme.LocalAppSettings

/**
 * Plays [item]'s theme while this page is RESUMED and Settings → Theme music is on: Details
 * (its title, at [ThemeController.TARGET_VOLUME]) and Home (the focused card, after [delayMs] =
 * [ThemeController.HOME_DWELL_MS] of focus resting there, quieter: [ThemeController.HOME_VOLUME]). Leaving the page, opening the player or backgrounding the app drops
 * the page below RESUMED, which fades the theme out (kept when the next page / card is the same
 * show).
 */
@Composable
fun ThemeMusicEffect(item: MediaItem?, delayMs: Long = ThemeController.SETTLE_MS, volume: Float = ThemeController.TARGET_VOLUME) {
    val enabled = LocalAppSettings.current.display.themeMusic
    val state by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val resumed = state.isAtLeast(Lifecycle.State.RESUMED)
    val theme = (LocalContext.current.applicationContext as LumenPlayApp).graph.themeMusic
    val latest by rememberUpdatedState(item)
    val key = item?.let(ThemeSongs::key)
    DisposableEffect(key, enabled, resumed) {
        val it = latest
        val on = it != null && enabled && resumed
        if (on) theme.want(it!!, delayMs, volume)
        onDispose { if (on) theme.leave(it!!) }
    }
}

/**
 * Home: the focused card's theme, once focus has rested on it for [ThemeController.HOME_DWELL_MS],
 * at Home's quieter [ThemeController.HOME_VOLUME].
 * [focused] is read here, in this small scope, so a focus move doesn't recompose all of Home.
 */
@Composable
fun HomeThemeMusicEffect(focused: () -> MediaItem?) {
    ThemeMusicEffect(focused(), ThemeController.HOME_DWELL_MS, ThemeController.HOME_VOLUME)
}
