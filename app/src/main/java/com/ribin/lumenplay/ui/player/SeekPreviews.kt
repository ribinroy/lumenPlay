package com.ribin.lumenplay.ui.player

import com.ribin.lumenplay.core.player.PlayerLog
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ribin.lumenplay.core.model.ServerSession
import com.ribin.lumenplay.core.playback.PlaybackItem
import com.ribin.lumenplay.core.playback.PlaybackRepository
import com.ribin.lumenplay.core.playback.PlaybackSource
import com.ribin.lumenplay.core.playback.TrickplayInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

/**
 * The scrubber's trick-play previews for the title playing: the server's own (trickplay /
 * BIF, else chapter images), or — when it has none — ones borrowed from the same title on
 * the other server ([OtherCopies.previews]).
 */
class SeekPreviews(private val scope: CoroutineScope, private val otherCopies: OtherCopies) {
    /** The previews (Compose state; null until loaded / if there are none). */
    var current by mutableStateOf<Thumbnails?>(null)
        private set

    private var job: Job? = null

    /**
     * Load the previews for [loaded]'s version [src]. [stillCurrent] says whether the player
     * is still on that title; [positionMs] is where to prefetch borrowed frames.
     */
    fun load(
        s: ServerSession,
        r: PlaybackRepository,
        client: OkHttpClient?,
        loaded: PlaybackItem,
        src: PlaybackSource,
        duration: Long,
        stillCurrent: () -> Boolean,
        positionMs: () -> Long,
    ) {
        current?.close()
        current = client?.let { c -> Thumbnails.create(c, s.baseUrl, src.trickplay, loaded.chapters) }
        PlayerLog.i {
            "seek previews: ${when (val tp = src.trickplay) {
                null -> "no trickplay; chapter images=${loaded.chapters.count { it.thumbPath != null }}/${loaded.chapters.size}"
                is TrickplayInfo.Bif -> "bif"
                is TrickplayInfo.JellyfinTiles -> "jellyfin tiles ${tp.width}x${tp.height} x${tp.count}"
            }} → ${if (current == null) "none" else "on"}"
        }
        job?.cancel()
        if (current == null) job = scope.launch {
            val t = otherCopies.previews(s, r, loaded, duration, stillCurrent) ?: return@launch
            current?.close()
            current = t
            t.prefetch(positionMs())
        }
    }

    /** Start loading the frames around [positionMs] (the first scrub shows a picture at once). */
    fun prefetch(positionMs: Long) {
        current?.prefetch(positionMs)
    }

    fun close() {
        job?.cancel()
        current?.close()
    }
}
