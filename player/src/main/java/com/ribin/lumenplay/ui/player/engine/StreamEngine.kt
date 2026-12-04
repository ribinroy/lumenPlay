package com.ribin.lumenplay.ui.player.engine

import androidx.media3.common.Tracks
import com.ribin.lumenplay.core.playback.AudioTrack
import com.ribin.lumenplay.core.playback.StreamSpec
import com.ribin.lumenplay.core.playback.SubtitleTrack

/**
 * The part of [PlayerEngine] the app's stream opener drives: open a stream, map the chosen
 * tracks onto it, and read back the tracks / play state. An interface so the opener's logic
 * (attempt fallback, seeks while opening, track switching) is JVM-testable with a fake.
 */
interface StreamEngine {
    /** Open [spec] at [positionMs] (position within the stream, i.e. minus its start offset). */
    fun open(spec: StreamSpec, positionMs: Long, playWhenReady: Boolean, subtitle: SubtitleTrack?, audio: AudioTrack?)

    /** Pin the audio / subtitle choice onto [tracks]; false if a wanted track isn't in this stream. */
    fun applyTracks(tracks: Tracks, audio: AudioTrack?, subtitle: SubtitleTrack?): Boolean

    /** The open stream's tracks. */
    val currentTracks: Tracks

    /** Plays as soon as it can (not paused by the user). */
    val playWhenReady: Boolean
}
