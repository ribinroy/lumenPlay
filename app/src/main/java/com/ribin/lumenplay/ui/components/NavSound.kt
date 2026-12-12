package com.ribin.lumenplay.ui.components

import android.media.AudioAttributes
import android.media.SoundPool
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import com.ribin.lumenplay.R

/** The nav chime: call [play] when focus moved; it only sounds for real user D-pad moves. */
fun interface NavSound {
    fun play()
}

val LocalNavSound = staticCompositionLocalOf { NavSound { } }

/** No chime: provided over the player (moving between the controls stays quiet over the film). */
val SilentNavSound = NavSound { }

/**
 * LumenTV's 1.0 s "beam" chime on a 4-stream SoundPool (quick moves overlap their tails
 * instead of cutting off). Plays only if the user pressed a direction within 400 ms (never
 * on launch, data load, resume or programmatic focus) and at most every 90 ms while a key
 * repeats. Callers fire it BEFORE starting the scroll animation. [enabled] / [volume] are
 * read live (Settings can change them).
 */
@Composable
fun rememberNavSound(enabled: Boolean = true, volume: Float = 0.55f): NavSound {
    val ctx = LocalContext.current
    val enabledNow by rememberUpdatedState(enabled)
    val volumeNow by rememberUpdatedState(volume)
    val pool = remember {
        SoundPool.Builder().setMaxStreams(4).setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build(),
        ).build()
    }
    val soundId = remember { pool.load(ctx, R.raw.nav_move, 1) }
    DisposableEffect(Unit) { onDispose { pool.release() } }
    return remember {
        var lastPlayAt = 0L
        NavSound {
            val now = SystemClock.uptimeMillis()
            if (enabledNow && NavInput.isUserMove() && now - lastPlayAt >= 90L) {
                lastPlayAt = now
                runCatching { pool.play(soundId, volumeNow, volumeNow, 1, 0, 1f) }
            }
        }
    }
}
