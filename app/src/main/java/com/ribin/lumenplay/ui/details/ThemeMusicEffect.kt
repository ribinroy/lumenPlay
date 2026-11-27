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
import com.ribin.lumenplay.core.playback.ThemeSongs
import com.ribin.lumenplay.ui.theme.LocalAppSettings

/**
 * Plays [item]'s theme while this Details page is RESUMED and Settings → Theme music is on.
 * Leaving the page, opening the player or backgrounding the app drops the page below
 * RESUMED, which fades the theme out (kept when the next page is the same show).
 */
@Composable
fun ThemeMusicEffect(item: MediaItem?) {
    val enabled = LocalAppSettings.current.display.themeMusic
    val state by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val resumed = state.isAtLeast(Lifecycle.State.RESUMED)
    val theme = (LocalContext.current.applicationContext as LumenPlayApp).graph.themeMusic
    val latest by rememberUpdatedState(item)
    val key = item?.let(ThemeSongs::key)
    DisposableEffect(key, enabled, resumed) {
        val it = latest
        val on = it != null && enabled && resumed
        if (on) theme.want(it!!)
        onDispose { if (on) theme.leave(it!!) }
    }
}
