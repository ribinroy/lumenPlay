package com.ribin.lumenplay.ui.components

import android.media.AudioAttributes
import android.media.SoundPool
import android.os.SystemClock
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import com.ribin.lumenplay.ui.R
import com.ribin.lumenplay.core.music.MusicPlayer
import com.ribin.lumenplay.core.music.NavSoundRule

/** The nav chime: call [play] when focus moved; it only sounds for real user D-pad moves. */
fun interface NavSound {
    fun play()
    /** End what still sounds. */
    fun hush() = Unit
}

val LocalNavSound = staticCompositionLocalOf { NavSound { } }

/** No chime: provided over the player (moving between the controls stays quiet over the film). */
val SilentNavSound = NavSound { }

/**
 * LumenTV's 1.0 s "beam" chime on a 4-stream SoundPool (quick moves overlap their tails
 * instead of cutting off). Plays only if the user pressed a direction within 400 ms (never
 * on launch, data load, resume or programmatic focus) and at most every 90 ms while a key
 * repeats. Callers fire it BEFORE starting the scroll animation. [enabled] / [volume] are
 * read live (Settings can change them), as is [music]: while it says so nothing sounds.
 */
@Composable
fun rememberNavSound(enabled: Boolean = true, volume: Float = 0.55f, music: () -> Boolean = { false }): NavSound {
    val ctx = LocalContext.current
    val enabledNow by rememberUpdatedState(enabled)
    val volumeNow by rememberUpdatedState(volume)
    val pool = remember {
        SoundPool.Builder().setMaxStreams(STREAMS).setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build(),
        ).build()
    }
    val soundId = remember { pool.load(ctx, R.raw.nav_move, 1) }
    DisposableEffect(Unit) { onDispose { pool.release() } }
    return remember {
        object : NavSound {
            private var lastPlayAt = 0L
            private val streams = ArrayDeque<Int>()
            override fun play() {
                val now = SystemClock.uptimeMillis()
                if (enabledNow && !music() && NavInput.isUserMove() && now - lastPlayAt >= 90L) {
                    lastPlayAt = now
                    runCatching { streams += pool.play(soundId, volumeNow, volumeNow, 1, 0, 1f) }
                    if (streams.size > STREAMS) streams.removeFirst()
                }
            }
            override fun hush() { streams.forEach { runCatching { pool.stop(it) } }; streams.clear() }
        }
    }
}

private const val STREAMS = 4

/**
 * While music sounds ([NavSoundRule]) the chime's last tails end, and the system's own click and focus
 * sounds, which Compose plays through the view, stay off too.
 */
@Composable
fun NoNavSoundOverMusic(player: MusicPlayer) {
    val view = LocalView.current
    val sound = LocalNavSound.current
    LaunchedEffect(player, view, sound) {
        NavSoundRule.silence(player).collect { silent ->
            // (a click is played by the view around Compose's own)
            generateSequence<View>(view) { it.parent as? View }.forEach { it.isSoundEffectsEnabled = !silent }
            if (silent) sound.hush()
        }
    }
}
