package com.ribin.lumenplay.music

import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.ribin.lumenplay.core.music.MusicText
import com.ribin.lumenplay.core.music.MusicPlayer
import com.ribin.lumenplay.core.music.PlayState
import com.ribin.lumenplay.core.music.Repeat

/**
 * What the system sees of the music (notification, lock screen, headset and media keys): the song that
 * plays, and the few things it may ask for. The queue stays LumenPlay's. [cover]: its picture (the note without one) as a JPEG.
 */
@OptIn(UnstableApi::class)
class MusicSessionPlayer(private val music: Music) : SimpleBasePlayer(Looper.getMainLooper()) {
    private val p: MusicPlayer get() = music.player
    var cover: ByteArray? = null
        set(v) { field = v; invalidateState() }

    fun changed() = invalidateState()

    override fun getState(): State {
        val now = p.now.value
        val state = p.state.value
        val b = State.Builder().setAvailableCommands(COMMANDS)
        if (now == null || state == PlayState.IDLE) return b.setPlaybackState(Player.STATE_IDLE).build()
        val t = now.track
        val meta = MediaMetadata.Builder().setTitle(t.title).setArtist(MusicText.by(t).ifEmpty { null }).setAlbumTitle(t.album).setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
            .apply { cover?.let { setArtworkData(it, MediaMetadata.PICTURE_TYPE_FRONT_COVER) } }.build()
        val item = MediaItemData.Builder(now.entry.id)
            .setMediaItem(MediaItem.Builder().setMediaId(now.entry.id.toString()).setMediaMetadata(meta).build())
            .setMediaMetadata(meta)
            .setDurationUs(p.durationMs.takeIf { it > 0 }?.times(1000) ?: C.TIME_UNSET)
            .setIsSeekable(true)
            .build()
        return b.setPlaylist(listOf(item)).setCurrentMediaItemIndex(0)
            .setPlayWhenReady(p.on, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .setPlaybackState(if (state == PlayState.LOADING) Player.STATE_BUFFERING else Player.STATE_READY)
            .setContentPositionMs(if (state == PlayState.PLAYING) PositionSupplier.getExtrapolating(p.positionMs, 1f) else PositionSupplier.getConstant(p.positionMs))
            .setShuffleModeEnabled(p.queue.value.shuffle)
            .setRepeatMode(when (p.queue.value.repeat) { Repeat.OFF -> Player.REPEAT_MODE_OFF; Repeat.ALL -> Player.REPEAT_MODE_ALL; Repeat.ONE -> Player.REPEAT_MODE_ONE })
            .build()
    }

    private fun done(block: () -> Unit): ListenableFuture<*> { block(); return Futures.immediateVoidFuture() }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean) = done { if (playWhenReady) p.resume() else p.pause() }
    override fun handleStop() = done { p.giveWay() }
    override fun handlePrepare() = done { }
    override fun handleRelease() = done { }
    override fun handleSetShuffleModeEnabled(shuffleModeEnabled: Boolean) = done { p.setShuffle(shuffleModeEnabled) }

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int) = done {
        when (seekCommand) {
            Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> p.next()
            Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> p.prev()
            else -> if (positionMs != C.TIME_UNSET) p.seek(positionMs)
        }
    }

    private companion object {
        val COMMANDS: Player.Commands = Player.Commands.Builder().addAll(
            Player.COMMAND_PLAY_PAUSE, Player.COMMAND_STOP, Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM, Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_PREVIOUS,
            Player.COMMAND_SEEK_BACK, Player.COMMAND_SEEK_FORWARD, Player.COMMAND_SET_SHUFFLE_MODE,
            Player.COMMAND_GET_CURRENT_MEDIA_ITEM, Player.COMMAND_GET_METADATA, Player.COMMAND_GET_TIMELINE, Player.COMMAND_RELEASE,
        ).build()
    }
}
