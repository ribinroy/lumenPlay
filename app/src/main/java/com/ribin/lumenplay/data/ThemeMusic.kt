package com.ribin.lumenplay.data

import android.content.Context
import android.util.Log
import androidx.annotation.MainThread
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.exoplayer.audio.MediaCodecAudioRenderer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.ribin.lumenplay.BuildConfig
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.playback.StreamHttp
import com.ribin.lumenplay.core.playback.ThemeController
import com.ribin.lumenplay.core.playback.ThemeOutput
import com.ribin.lumenplay.core.playback.ThemeSongs
import com.ribin.lumenplay.data.demo.DemoMode
import kotlinx.coroutines.MainScope
import androidx.media3.common.MediaItem as ExoItem
import okhttp3.OkHttpClient

/**
 * Theme music (Settings → Display → Theme music) on Details and on Home's focused card: one
 * small audio-only Media3 player, created when a theme starts and released when it stops. When
 * it starts, fades, keeps playing across one show's pages and stops is [ThemeController]'s
 * (core, unit-tested; the web app ports it); this class is its Android output. A page [want]s
 * a title's theme while it is RESUMED and [leave]s when it isn't (navigated away, player
 * opened, app backgrounded). Never plays while the video player is up ([stopForPlayback] /
 * [unblock]).
 */
@OptIn(UnstableApi::class)
class ThemeMusic(context: Context, private val graph: AppGraph) {
    private val app = context.applicationContext
    private val scope = MainScope()
    private var player: ExoPlayer? = null

    private val output = object : ThemeOutput {
        override suspend fun start(item: MediaItem, url: String): Boolean {
            val session = graph.serverStore.read().sessions.firstOrNull { it.server == item.server } ?: return false
            val p = build(StreamHttp.client(session, graph.identity()))
            p.setMediaItem(ExoItem.fromUri(url))
            p.volume = 0f
            p.prepare()
            p.play()
            player = p
            if (BuildConfig.DEV_LOGS) Log.i(TAG, "theme start ${item.server.kind} ${item.type} ${item.id}")
            return true
        }

        override var volume: Float
            get() = player?.volume ?: 0f
            set(v) { player?.volume = v }

        override val remainingMs: Long?
            get() = player?.takeIf { it.duration != C.TIME_UNSET && it.duration > 0 }?.let { (it.duration - it.currentPosition).coerceAtLeast(0) }

        override fun release() {
            player?.let { p ->
                if (BuildConfig.DEV_LOGS) Log.i(TAG, "theme stop")
                p.release()
            }
            player = null
        }
    }

    private val controller = ThemeController(scope, { item ->
        val session = graph.serverStore.read().sessions.firstOrNull { it.server == item.server }
        val url = session?.let { ThemeSongs.resolve(StreamHttp.client(it, graph.identity()), it, item) }
        if (url == null && BuildConfig.DEV_LOGS) Log.i(TAG, "no theme for ${item.type} ${item.id}")
        url
    }, output)

    /**
     * A page shows [item] — Details (after [ThemeController.SETTLE_MS]) or Home's focused card
     * (after [ThemeController.HOME_DWELL_MS]): play (or keep playing) its theme at [volume].
     */
    @MainThread
    fun want(item: MediaItem, delayMs: Long = ThemeController.SETTLE_MS, volume: Float = ThemeController.TARGET_VOLUME) {
        if (DemoMode.active || graph.kids.gateNow()?.allows(item) == false) return
        controller.want(item, delayMs, volume)
    }

    /** The page showing [item] stopped being the resumed one: fade out after a short grace (the next page may be the same show). */
    @MainThread
    fun leave(item: MediaItem) = controller.leave(item)

    /** Playback is starting: fade out quickly. With [block] (the player screen is up) stay silent until [unblock]. */
    @MainThread
    fun stopForPlayback(block: Boolean) = controller.stopForPlayback(block)

    @MainThread
    fun unblock() = controller.unblock()

    private fun build(client: OkHttpClient): ExoPlayer {
        // audio-only: no video decoder / text / metadata renderers on the 2 GB stick
        val renderers = RenderersFactory { handler, _, audioListener, _, _ ->
            arrayOf(MediaCodecAudioRenderer(app, MediaCodecSelector.DEFAULT, handler, audioListener))
        }
        return ExoPlayer.Builder(app, renderers)
            .setMediaSourceFactory(DefaultMediaSourceFactory(OkHttpDataSource.Factory(client)))
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
                /* handleAudioFocus = */ true,
            )
            .build()
            .apply {
                repeatMode = Player.REPEAT_MODE_OFF
                addListener(object : Player.Listener {
                    override fun onPlaybackStateChanged(state: Int) {
                        if (state == Player.STATE_ENDED && player === this@apply) controller.ended()
                    }
                    override fun onPlayerError(error: PlaybackException) {
                        if (BuildConfig.DEV_LOGS) Log.w(TAG, "theme error ${error.errorCodeName}")
                        if (player === this@apply) controller.ended()
                    }
                })
            }
    }

    private companion object {
        const val TAG = "LumenTheme"
    }
}
