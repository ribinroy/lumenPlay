package com.ribin.lumenplay.music

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.MediaCodecAudioRenderer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import com.ribin.lumenplay.core.music.MusicOutput
import okhttp3.Call

/**
 * Music's sound: one audio-only Media3 player with two items at most, the song and the one after it,
 * which it joins without a gap. It is made when something plays and gone when that is given up
 * ([release]): a paused song keeps it, a video never finds it there. Audio focus, a pulled-out headset
 * and staying awake with the screen off are its business too.
 */
@OptIn(UnstableApi::class)
class ExoMusicOutput(context: Context, /** Adds each server's sign-in to its own requests. */ private val client: () -> Call.Factory) : MusicOutput {
    private val app = context.applicationContext
    private var player: ExoPlayer? = null
    private var listener: MusicOutput.Listener? = null

    override fun listen(listener: MusicOutput.Listener) { this.listener = listener }

    override val positionMs: Long get() = player?.currentPosition?.coerceAtLeast(0) ?: 0
    override val durationMs: Long? get() = player?.duration?.takeIf { it != C.TIME_UNSET && it > 0 }

    override fun open(now: MusicOutput.Item, next: MusicOutput.Item?, atMs: Long, play: Boolean) {
        val p = player ?: build().also { player = it }
        p.setMediaItems(listOfNotNull(now, next).map(::item), 0, atMs)
        p.playWhenReady = play
        p.prepare()
    }

    override fun setNext(next: MusicOutput.Item?) {
        val p = player ?: return
        val cur = p.currentMediaItemIndex
        if (p.mediaItemCount > cur + 1) p.removeMediaItems(cur + 1, p.mediaItemCount)
        if (next != null) p.addMediaItem(item(next))
    }

    override fun play() {
        val p = player ?: return
        if (p.playbackState == Player.STATE_IDLE) p.prepare()
        p.play()
    }
    override fun pause() { player?.pause() }
    override fun seek(ms: Long) { player?.seekTo(ms) }

    private var silent = false
    override fun mute(on: Boolean) { silent = on; player?.volume = if (on) 0f else 1f }

    override fun release() {
        val p = player ?: return
        player = null
        p.release()
    }

    private fun item(i: MusicOutput.Item): MediaItem = MediaItem.Builder().setMediaId(i.id.toString()).setUri(i.stream.url).build()
    private val MediaItem?.id: Long? get() = this?.mediaId?.toLongOrNull()

    private fun build(): ExoPlayer {
        // no video, text or metadata renderers on the 2 GB stick; decoded sound only (a song joins the next one only so)
        val renderers = RenderersFactory { handler, _, audio, _, _ ->
            arrayOf(MediaCodecAudioRenderer(app, MediaCodecSelector.DEFAULT, handler, audio, DefaultAudioSink.Builder(app).build()))
        }
        val load = DefaultLoadControl.Builder()
            .setBufferDurationsMs(15_000, 60_000, 1_000, 3_000)
            .setTargetBufferBytes(BUFFER_BYTES)
            .setPrioritizeTimeOverSizeThresholds(false)
            .build()
        val data = DefaultDataSource.Factory(app, OkHttpDataSource.Factory(client()))
        val extractors = DefaultExtractorsFactory().setConstantBitrateSeekingEnabled(true)
        return ExoPlayer.Builder(app, renderers)
            .setLoadControl(load)
            .setMediaSourceFactory(DefaultMediaSourceFactory(data, extractors))
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
            .also { it.addListener(Events(it)); if (silent) it.volume = 0f }
    }

    private inner class Events(private val p: ExoPlayer) : Player.Listener {
        private val to get() = listener?.takeIf { player === p }

        override fun onIsPlayingChanged(isPlaying: Boolean) { if (isPlaying) to?.playing() }

        override fun onPlaybackStateChanged(state: Int) {
            when (state) {
                Player.STATE_BUFFERING -> if (p.playWhenReady) to?.waiting()
                Player.STATE_ENDED -> to?.ended()
                else -> Unit
            }
        }

        // a call or a spoken direction: the player is silent and goes on by itself afterwards (onIsPlayingChanged)
        override fun onPlaybackSuppressionReasonChanged(reason: Int) { if (reason != Player.PLAYBACK_SUPPRESSION_REASON_NONE) to?.paused() }

        // a sound this device has no decoder for raises no error: Media3 would "play" it in silence
        override fun onTracksChanged(tracks: Tracks) { if (soundless(tracks.groups.map { it.type == C.TRACK_TYPE_AUDIO && it.isSelected })) p.currentMediaItem.id?.let { to?.failed(it) } }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (!playWhenReady && (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS || reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY)) to?.paused()
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) return
            val id = mediaItem.id ?: return
            to?.movedOn(id)
            if (player === p && p.currentMediaItemIndex > 0) p.removeMediaItems(0, p.currentMediaItemIndex)
        }

        override fun onPlayerError(error: PlaybackException) { failing(error)?.let { if (isConnection(error.errorCode, statusOf(error))) to?.lost(it) else to?.failed(it) } }

        private fun statusOf(e: Throwable): Int? =
            generateSequence(e) { it.cause }.filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()?.responseCode

        /** The song the error is about: the next one is already being fetched while this one plays. */
        private fun failing(e: PlaybackException): Long? {
            val period = (e as? ExoPlaybackException)?.mediaPeriodId
            val line = p.currentTimeline
            val at = period?.let { line.getIndexOfPeriod(it.periodUid) }?.takeIf { it != C.INDEX_UNSET }
                ?.let { line.getPeriod(it, Timeline.Period()).windowIndex } ?: p.currentMediaItemIndex
            return if (at in 0 until p.mediaItemCount) p.getMediaItemAt(at).id else null
        }
    }

    private companion object {
        /** About a minute of FLAC, several of anything else. */
        const val BUFFER_BYTES = 8 * 1024 * 1024
    }
}

/** What is there ([heard]: by track, sound that was selected) can't be heard. None known yet says nothing. */
internal fun soundless(heard: List<Boolean>): Boolean = heard.isNotEmpty() && heard.none { it }

/** The server didn't answer ([code]: Media3's), or a proxy before it says so ([http] status); not the song's fault. */
internal fun isConnection(code: Int, http: Int?): Boolean = when (code) {
    PlaybackException.ERROR_CODE_IO_UNSPECIFIED, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> true
    PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> http in 502..504
    else -> false
}
