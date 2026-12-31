package com.ribin.lumenplay.core.player

import com.ribin.lumenplay.core.playback.AudioTrack
import com.ribin.lumenplay.core.playback.PlaybackItem
import com.ribin.lumenplay.core.playback.PlaybackSource
import com.ribin.lumenplay.core.playback.SubtitleOffset
import com.ribin.lumenplay.core.playback.SubtitleTrack

/** A loaded title with its version and tracks picked. */
class Resolved(
    val loaded: PlaybackItem, val src: PlaybackSource, val audio: AudioTrack?, val subtitle: SubtitleTrack?,
    /** This version's subtitles the user shifted (Timing). */
    val subtitleOffsets: List<SubtitleOffset> = emptyList(),
)
