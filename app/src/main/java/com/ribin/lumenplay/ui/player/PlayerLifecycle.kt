package com.ribin.lumenplay.ui.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.ribin.lumenplay.LumenPlayApp
import com.ribin.lumenplay.core.player.PlayerPhase

/**
 * The player screen's lifecycle, shared by the TV (PlayerScreen) and phone (PhonePlayer)
 * layouts:
 *  - music stops and gives its decoder up, and Details theme music never plays over the video;
 *  - the video layer is active (and shows [vm]'s player with the subtitle style) while the
 *    screen is up; leaving resets it (no player, zoom off);
 *  - the app going to the background pauses, stopping releases, starting restores ([vm]);
 *  - the end of playback ([phase] ENDED) leaves via [onEnded].
 */
@Composable
fun PlayerLifecycle(vm: PlayerViewModel, phase: PlayerPhase, onEnded: () -> Unit) {
    val ctx = LocalContext.current
    val host = LocalVideoHost.current
    val player = vm.player
    DisposableEffect(Unit) {
        val music = (ctx.applicationContext as LumenPlayApp).graph.music
        music.videoUp()
        onDispose { music.videoDown() }
    }
    DisposableEffect(host) {
        host?.active = true
        onDispose { host?.player = null; host?.active = false; host?.zoom = false }
    }
    LaunchedEffect(host, player) { host?.player = player }
    LaunchedEffect(host, vm.settings.subtitles) { host?.subtitles = vm.settings.subtitles }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_PAUSE -> vm.onPause()
                Lifecycle.Event.ON_STOP -> vm.onStop()
                Lifecycle.Event.ON_START -> vm.onStart()
                else -> Unit
            }
        }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }
    LaunchedEffect(phase) { if (phase == PlayerPhase.ENDED) onEnded() }
}

/** Keeps the screen on while [playing] (both layouts). */
@Composable
fun KeepScreenOn(playing: Boolean) {
    val view = LocalView.current
    DisposableEffect(playing) {
        view.keepScreenOn = playing
        onDispose { view.keepScreenOn = false }
    }
}
