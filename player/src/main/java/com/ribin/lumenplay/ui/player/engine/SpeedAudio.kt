package com.ribin.lumenplay.ui.player.engine

import android.content.Context
import android.os.Handler
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.FormatHolder
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import androidx.media3.exoplayer.audio.MediaCodecAudioRenderer
import androidx.media3.exoplayer.mediacodec.MediaCodecAdapter
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil

/*
 * Playback speed with audio passthrough. A bitstream (AC3, E-AC3, DTS, TrueHD…) goes to the TV /
 * receiver as it is, so nothing can stretch it: Media3 1.11.1's DefaultAudioSink accepts the
 * speed, then silently falls back to 1× at the next buffer (shouldApplyAudioProcessorPlaybackParameters
 * is false for encoded output). So while the speed isn't 1×, formats this device can decode are
 * decoded to PCM (Sonic changes the speed and keeps the pitch); back at 1× they pass through
 * again. The switch happens inside the audio renderer: no reload, no seek, the video plays on.
 */

/** Whether this device has a decoder for [format] (false = it can only pass through). */
@OptIn(UnstableApi::class)
internal fun canDecode(context: Context, format: Format): Boolean = runCatching {
    MediaCodecUtil.getDecoderInfosSoftMatch(MediaCodecSelector.DEFAULT, format, false, false).any { it.isFormatSupported(context, format) }
}.getOrDefault(false)

/** The playing audio only passes through (no decoder on this device): its speed can't change. */
@OptIn(UnstableApi::class)
internal fun passthroughOnly(tracks: Tracks, canDecode: (Format) -> Boolean): Boolean =
    tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }.any { g ->
        (0 until g.length).any { i -> g.isTrackSelected(i) && g.getTrackFormat(i).let { it.sampleMimeType != MimeTypes.AUDIO_RAW && !canDecode(it) } }
    }

/**
 * Says "no passthrough" for decodable formats while the speed isn't 1×, and keeps the wanted
 * speed until the decoded audio arrives (the bitstream still in the pipe plays out at 1×).
 * Playback thread only.
 */
@OptIn(UnstableApi::class)
internal class SpeedAudioSink(sink: AudioSink, private val canDecode: (Format) -> Boolean) : ForwardingAudioSink(sink) {
    private var wanted = PlaybackParameters.DEFAULT
    /** The bitstream the sink is set up for (null = PCM, or nothing yet). */
    private var bitstream: Format? = null
    private var holding = false

    private fun mustDecode(format: Format): Boolean =
        wanted.speed != 1f && format.sampleMimeType != MimeTypes.AUDIO_RAW && canDecode(format)

    override fun supportsFormat(format: Format): Boolean = !mustDecode(format) && super.supportsFormat(format)

    override fun getFormatSupport(format: Format): Int =
        if (mustDecode(format)) AudioSink.SINK_FORMAT_UNSUPPORTED else super.getFormatSupport(format)

    override fun setPlaybackParameters(playbackParameters: PlaybackParameters) {
        wanted = playbackParameters
        holding = bitstream?.let(::mustDecode) ?: false
        if (!holding) super.setPlaybackParameters(playbackParameters)
    }

    override fun getPlaybackParameters(): PlaybackParameters = if (holding) wanted else super.getPlaybackParameters()

    override fun configure(audioSinkConfig: AudioSink.AudioSinkConfig) {
        super.configure(audioSinkConfig)
        bitstream = audioSinkConfig.format.takeIf { it.sampleMimeType != MimeTypes.AUDIO_RAW }
        if (holding && bitstream?.let(::mustDecode) != true) {
            holding = false
            super.setPlaybackParameters(wanted)
        }
    }

    override fun reset() {
        super.reset()
        bitstream = null
        if (holding) {
            holding = false
            super.setPlaybackParameters(wanted)
        }
    }
}

/**
 * Media3's audio renderer, choosing again between passthrough and decoding when the speed
 * changes: Media3 only chooses when a new input format arrives, so the current one is announced
 * once more (what is queued plays out, then the renderer re-initialises).
 */
@OptIn(UnstableApi::class)
internal class SpeedAudioRenderer(
    context: Context,
    adapters: MediaCodecAdapter.Factory,
    selector: MediaCodecSelector,
    decoderFallback: Boolean,
    handler: Handler,
    events: AudioRendererEventListener,
    sink: AudioSink,
) : MediaCodecAudioRenderer(context, adapters, selector, decoderFallback, handler, events, sink) {
    private val input = FormatHolder()
    private var recheck = false
    /** The codec already asked to finish and make way (asking twice would end it twice). */
    private var leaving: MediaCodecAdapter? = null

    override fun setPlaybackParameters(playbackParameters: PlaybackParameters) {
        super.setPlaybackParameters(playbackParameters)
        recheck = true
    }

    override fun onInputFormatChanged(formatHolder: FormatHolder): DecoderReuseEvaluation? {
        input.format = formatHolder.format
        input.drmSession = formatHolder.drmSession
        return super.onInputFormatChanged(formatHolder)
    }

    override fun onPositionReset(positionUs: Long, joining: Boolean, sampleStreamIsResetToKeyFrame: Boolean) {
        super.onPositionReset(positionUs, joining, sampleStreamIsResetToKeyFrame)
        leaving = null
        recheck = true // (a seek drops a switch that was under way)
    }

    override fun render(positionUs: Long, elapsedRealtimeUs: Long) {
        if (recheck) choosePath()
        super.render(positionUs, elapsedRealtimeUs)
    }

    private fun choosePath() {
        val format = input.format
        val codec = codec
        // nothing set up yet: Media3 chooses for the current speed by itself
        if (format == null || (codec == null && !isBypassEnabled) || isBypassEnabled == isBypassPossible(format)) {
            recheck = false
            return
        }
        if (hasReadStreamToEnd()) return // the last moments: the next stream's format decides
        recheck = false
        if (codec != null) {
            if (codec === leaving) return
            leaving = codec
        }
        super.onInputFormatChanged(input)
    }

    override fun onDisabled() {
        input.clear()
        leaving = null
        super.onDisabled()
    }
}
