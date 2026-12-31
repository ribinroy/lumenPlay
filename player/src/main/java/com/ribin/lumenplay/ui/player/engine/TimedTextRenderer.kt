package com.ribin.lumenplay.ui.player.engine

import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.decoder.DecoderInputBuffer
import androidx.media3.exoplayer.BaseRenderer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.RendererCapabilities
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.SampleStream
import androidx.media3.exoplayer.text.TextOutput
import androidx.media3.extractor.text.CueDecoder
import java.io.IOException

/**
 * Media3's TextRenderer with an offset (Subtitles → Timing). Media3 has no setting for one, its
 * renderer is final and forgets each cue once it is over, so shifting it from outside could only
 * move subtitles earlier. This one shows the cue due at `position − offset` in media time (right
 * at any playback speed), keeps the last [KEEP_US] of cues, and redraws at once when the offset
 * changes ([MSG_SET_OFFSET], a player message): no seek, nothing is loaded again.
 *
 * It takes the cues Media3 parsed while extracting (text and picture subtitles, sidecars and
 * embedded tracks alike). TV captions (CEA-608 / 708) stay with Media3's own renderer.
 */
@OptIn(UnstableApi::class)
class TimedTextRenderer(
    private val output: TextOutput,
    outputLooper: Looper,
    private val sidecars: SidecarCues,
) : BaseRenderer(C.TRACK_TYPE_TEXT) {
    private val handler = Handler(outputLooper)
    private val decoder = CueDecoder()
    private val buffer = DecoderInputBuffer(DecoderInputBuffer.BUFFER_REPLACEMENT_MODE_NORMAL)

    // (playback thread only)
    private var offsetUs = 0L
    private var format: Format? = null
    private var timeline = CueTimeline<List<Cue>>()
    /** [timeline] is the whole subtitle file ([SidecarCues]); the stream is only read to its end. */
    private var whole = false
    private var inputEnded = false
    private var positionUs = C.TIME_UNSET
    private var shown: List<CueTimeline.Entry<List<Cue>>> = emptyList()

    override fun getName() = "TimedTextRenderer"

    override fun supportsFormat(format: Format): Int = when {
        format.sampleMimeType != MimeTypes.APPLICATION_MEDIA3_CUES -> RendererCapabilities.create(C.FORMAT_UNSUPPORTED_TYPE)
        format.cryptoType != C.CRYPTO_TYPE_NONE -> RendererCapabilities.create(C.FORMAT_UNSUPPORTED_DRM)
        else -> RendererCapabilities.create(C.FORMAT_HANDLED)
    }

    override fun handleMessage(messageType: Int, message: Any?) {
        if (messageType != MSG_SET_OFFSET) return super.handleMessage(messageType, message)
        offsetUs = message as Long
        if (format != null && positionUs != C.TIME_UNSET) { read(); paint() }
    }

    override fun onStreamChanged(formats: Array<Format>, startPositionUs: Long, offsetUs: Long, mediaPeriodId: MediaSource.MediaPeriodId) {
        val f = formats[0]
        format = f
        timeline = CueTimeline(f.cueReplacementBehavior == Format.CUE_REPLACEMENT_BEHAVIOR_REPLACE)
        whole = false
        inputEnded = false
    }

    override fun onPositionReset(positionUs: Long, joining: Boolean, sampleStreamIsResetToKeyFrame: Boolean) {
        this.positionUs = positionUs
        inputEnded = false
        if (!whole) timeline.clear()
        clearOutput()
    }

    override fun render(positionUs: Long, elapsedRealtimeUs: Long) {
        this.positionUs = positionUs
        read()
        paint()
    }

    override fun onDisabled() {
        format = null
        timeline.clear()
        whole = false
        clearOutput()
        positionUs = C.TIME_UNSET
    }

    // (subtitles never hold the end of the video back: with an offset the last ones may lie past it)
    override fun isEnded() = inputEnded || whole || streamEndUs().let { it != C.TIME_UNSET && positionUs >= it }

    /** As Media3's: playback never waits for subtitles, but a subtitle that fails to load surfaces. */
    override fun isReady(): Boolean {
        if (format == null || whole || timeline.changesAfter(positionUs - offsetUs)) return true
        return try { maybeThrowStreamError(); true } catch (_: IOException) { false }
    }

    private fun streamEndUs(): Long = streamEndPositionUs.let { if (it == C.TIME_UNSET) it else it + streamOffsetUs }

    /** Take in every cue due within a second of now (further ahead when the subtitle is moved earlier). */
    private fun read() {
        val f = format ?: return
        if (!whole) sidecars.of(f)?.let { all ->
            timeline.clear()
            all.forEach { c -> timeline.add(CueTimeline.Entry(c.startTimeUs + streamOffsetUs, endOf(c.startTimeUs + streamOffsetUs, c.durationUs), c.cues)) }
            whole = true
        }
        val untilUs = positionUs + maxOf(0L, -offsetUs) + READ_AHEAD_US
        while (!inputEnded) {
            buffer.clear()
            var r = readSource(formatHolder, buffer, SampleStream.FLAG_PEEK or SampleStream.FLAG_OMIT_SAMPLE_DATA)
            if (buffer.isEndOfStream) {
                val end = streamEndUs()
                // (not ahead of time for a subtitle moved earlier: the end lets the player go on to the next title)
                if (end == C.TIME_UNSET || positionUs + READ_AHEAD_US < end) return
            } else {
                if (r == C.RESULT_NOTHING_READ) return
                if (r == C.RESULT_BUFFER_READ && buffer.timeUs > untilUs) return
            }
            buffer.clear()
            r = readSource(formatHolder, buffer, 0)
            if (r == C.RESULT_NOTHING_READ) return
            if (r != C.RESULT_BUFFER_READ) continue
            if (buffer.isEndOfStream) { inputEnded = true; return }
            if (whole) continue
            buffer.flip()
            val data = buffer.data ?: continue
            val c = decoder.decode(buffer.timeUs, data.array(), data.arrayOffset(), data.limit())
            timeline.add(CueTimeline.Entry(buffer.timeUs, endOf(buffer.timeUs, c.durationUs), c.cues))
        }
    }

    private fun endOf(startUs: Long, durationUs: Long): Long? = if (durationUs == C.TIME_UNSET) null else startUs + durationUs

    private fun paint() {
        val now = timeline.at(positionUs - offsetUs)
        if (!whole) timeline.dropBefore(positionUs - KEEP_US)
        // (the same cues, by identity: a picture's pixels are never compared)
        if (now.size == shown.size && now.indices.all { now[it] === shown[it] }) return
        shown = now
        post(CueGroup(now.flatMap { it.value }, positionUs - streamOffsetUs))
    }

    private fun clearOutput() {
        shown = emptyList()
        post(CueGroup(emptyList(), if (positionUs == C.TIME_UNSET) 0L else positionUs - streamOffsetUs))
    }

    private fun post(group: CueGroup) {
        handler.post {
            @Suppress("DEPRECATION") // (as Media3's own renderer: listeners may use either)
            output.onCues(group.cues)
            output.onCues(group)
        }
    }

    companion object {
        /** Payload: the offset in µs (Long), + = later. */
        const val MSG_SET_OFFSET = Renderer.MSG_CUSTOM_BASE + 1
        private const val READ_AHEAD_US = C.MICROS_PER_SECOND
        /** Cues kept after they were due: the largest offset, and some more. */
        private const val KEEP_US = 40 * C.MICROS_PER_SECOND
    }
}
