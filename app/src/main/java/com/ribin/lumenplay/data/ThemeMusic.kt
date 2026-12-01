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
import com.ribin.lumenplay.core.playback.ThemeSongs
import com.ribin.lumenplay.data.demo.DemoMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.media3.common.MediaItem as ExoItem
import okhttp3.OkHttpClient

/**
 * Theme music on Details (Settings → Display → Theme music): one small audio-only Media3
 * player, created when a theme starts and released when it stops. Details [want]s a title's
 * theme while it is RESUMED and [leave]s when it isn't (navigated away, player opened, app
 * backgrounded). The theme of a show keeps playing — no restart — when the next Details is
 * the same show (episode / season pages share the show's key, see [ThemeSongs.key]).
 * Never plays while the video player is up ([stopForPlayback] / [unblock]).
 */
@OptIn(UnstableApi::class)
class ThemeMusic(context: Context, private val graph: AppGraph) {
    private val app = context.applicationContext
    private val scope = MainScope()

    private var player: ExoPlayer? = null
    private var key: String? = null
    private var startJob: Job? = null
    private var fadeJob: Job? = null
    private var leaveJob: Job? = null
    private var blocked = false
    /** A Details that wanted its theme while the player was still up (retried on [unblock]). */
    private var pending: MediaItem? = null

    /** Details for [item] is showing and settled: play (or keep playing) its theme. */
    @MainThread
    fun want(item: MediaItem) {
        if (DemoMode.active) return
        if (blocked) { pending = item; return }
        pending = null
        val k = ThemeSongs.key(item)
        leaveJob?.cancel()
        if (k == key) {
            // same show: keep going (fade back up if a leave had started fading it)
            player?.let { fadeTo(TARGET_VOLUME, FADE_IN_MS / 2) }
            return
        }
        stopNow()
        key = k
        startJob = scope.launch {
            delay(SETTLE_MS) // let the page's entry animation and loads settle first
            val session = graph.serverStore.read().sessions.firstOrNull { it.server == item.server } ?: return@launch
            val client = StreamHttp.client(session, graph.identity())
            val url = withContext(Dispatchers.IO) { runCatching { ThemeSongs.resolve(client, session, item) }.getOrNull() }
            if (url == null || !isActive || key != k || blocked) {
                if (BuildConfig.DEV_LOGS) Log.i(TAG, "no theme for ${item.type} ${item.id}")
                return@launch
            }
            val p = build(client)
            p.setMediaItem(ExoItem.fromUri(url))
            p.volume = 0f
            p.prepare()
            p.play()
            player = p
            if (BuildConfig.DEV_LOGS) Log.i(TAG, "theme start ${item.server.kind} ${item.type} ${item.id}")
            fadeTo(TARGET_VOLUME, FADE_IN_MS)
        }
    }

    /** Details for [item] stopped being the resumed page: fade out after a short grace (the next page may be the same show). */
    @MainThread
    fun leave(item: MediaItem) {
        if (pending?.let(ThemeSongs::key) == ThemeSongs.key(item)) pending = null
        if (ThemeSongs.key(item) != key) return
        leaveJob?.cancel()
        leaveJob = scope.launch {
            delay(LEAVE_GRACE_MS)
            startJob?.cancel()
            fadeTo(0f, FADE_OUT_MS)?.join()
            stopNow()
        }
    }

    /**
     * Playback is starting: fade out quickly. With [block] (the player screen is up) stay
     * silent until [unblock].
     */
    @MainThread
    fun stopForPlayback(block: Boolean) {
        if (block) blocked = true
        pending = null
        leaveJob?.cancel()
        startJob?.cancel()
        if (player == null) { stopNow(); return }
        leaveJob = scope.launch {
            fadeTo(0f, FADE_PLAYBACK_MS)?.join()
            stopNow()
        }
    }

    @MainThread
    fun unblock() {
        blocked = false
        pending?.let { pending = null; want(it) }
    }

    @MainThread
    private fun stopNow() {
        startJob?.cancel(); startJob = null
        fadeJob?.cancel(); fadeJob = null
        player?.let { p ->
            if (BuildConfig.DEV_LOGS) Log.i(TAG, "theme stop")
            p.release()
        }
        player = null
        key = null
    }

    private fun fadeTo(target: Float, ms: Long): Job? {
        val p = player ?: return null
        fadeJob?.cancel()
        return scope.launch {
            val from = p.volume
            val steps = (ms / 40L).coerceAtLeast(1L)
            for (i in 1..steps) {
                val t = i.toFloat() / steps
                // ease-in-out so the start and end of the fade are soft
                val e = t * t * (3f - 2f * t)
                p.volume = from + (target - from) * e
                delay(40)
            }
            p.volume = target
        }.also { fadeJob = it }
    }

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
                        if (state == Player.STATE_ENDED && player === this@apply) { player = null; release() }
                    }
                    override fun onPlayerError(error: PlaybackException) {
                        if (BuildConfig.DEV_LOGS) Log.w(TAG, "theme error ${error.errorCodeName}")
                        if (player === this@apply) { player = null; release() }
                    }
                })
            }
    }

    private companion object {
        const val TAG = "LumenTheme"
        const val TARGET_VOLUME = 0.35f
        const val SETTLE_MS = 900L
        const val FADE_IN_MS = 1500L
        const val FADE_OUT_MS = 900L
        const val FADE_PLAYBACK_MS = 250L
        const val LEAVE_GRACE_MS = 450L
    }
}
