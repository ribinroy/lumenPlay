package com.ribin.lumenplay.mobile.ui.player

import android.app.Activity
import android.content.pm.ActivityInfo
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.ribin.lumenplay.mobile.ui.components.Texts
import com.ribin.lumenplay.mobile.ui.theme.Lumen

/**
 * Full-screen player: landscape (sensor, either way round), system bars hidden (a swipe from
 * the edge brings them back for a moment), screen kept on. The controls are Media3's own
 * touch controller (play / pause, ±10 s, a draggable seek bar) — the first slice; LumenPlay's
 * own OSD with gesture seek / volume / brightness is a later slice (docs/mobile-app.md).
 * Our top bar (back + title) shows and hides with the controller.
 */
@OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(onExit: () -> Unit, vm: PlayerViewModel = viewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    var controlsVisible by remember { mutableStateOf(true) }
    ImmersiveLandscape()
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { vm.onBackground() }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        val player = vm.player
        if (player != null) {
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                        useController = true
                        controllerShowTimeoutMs = 3_500
                        setShowNextButton(false)
                        setShowPreviousButton(false)
                        setShowSubtitleButton(true)
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                        keepScreenOn = true
                        setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { v -> controlsVisible = v == android.view.View.VISIBLE })
                    }
                },
                update = { it.player = player },
                onRelease = { it.player = null },
                modifier = Modifier.fillMaxSize(),
            )
        }

        AnimatedVisibility(controlsVisible || ui.phase != Phase.PLAYING, enter = fadeIn(), exit = fadeOut()) {
            Row(
                Modifier.fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.7f), Color.Transparent)))
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onExit) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Lumen.Text) }
                Column(Modifier.weight(1f)) {
                    Text(ui.title, style = MaterialTheme.typography.titleMedium, color = Lumen.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val sub = listOfNotNull(ui.subtitle, ui.tech).joinToString("  ·  ")
                    if (sub.isNotBlank()) Text(sub, style = MaterialTheme.typography.labelSmall, color = Lumen.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }

        when (ui.phase) {
            Phase.LOADING -> CircularProgressIndicator(Modifier.align(Alignment.Center), color = Lumen.Accent)
            Phase.ERROR -> Column(Modifier.align(Alignment.Center).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(ui.error ?: "Playback failed.", style = MaterialTheme.typography.bodyLarge, color = Lumen.Text)
                Spacer(Modifier.height(12.dp))
                OutlinedButton(onClick = onExit) { Text("Back") }
            }
            Phase.ENDED -> Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Finished", style = MaterialTheme.typography.titleLarge, color = Lumen.Text)
                Spacer(Modifier.height(12.dp))
                Button(onClick = onExit) { Text("Back") }
            }
            else -> Unit
        }

        ui.notice?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = Lumen.Text2,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 96.dp).background(Color(0x99000000)).padding(horizontal = 12.dp, vertical = 6.dp))
        }
    }

    val ask = ui.resumeAskMs
    if (ui.phase == Phase.ASK_RESUME && ask != null) {
        AlertDialog(
            onDismissRequest = onExit,
            title = { Text(ui.title) },
            text = { Text("Resume from ${Texts.clock(ask)}?") },
            confirmButton = { TextButton(onClick = { vm.answerResume(true) }) { Text("Resume") } },
            dismissButton = { TextButton(onClick = { vm.answerResume(false) }) { Text("Start over") } },
        )
    }
}

/** Landscape + hidden system bars while the player is open; everything restored on exit. */
@Composable
private fun ImmersiveLandscape() {
    val activity = LocalContext.current as? Activity ?: return
    val view = LocalView.current
    DisposableEffect(activity) {
        val before = activity.requestedOrientation
        activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        val ctl = WindowCompat.getInsetsController(activity.window, view)
        ctl.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        ctl.hide(WindowInsetsCompat.Type.systemBars())
        onDispose {
            ctl.show(WindowInsetsCompat.Type.systemBars())
            activity.requestedOrientation = before
        }
    }
}
