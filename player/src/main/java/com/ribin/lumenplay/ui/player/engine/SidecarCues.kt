package com.ribin.lumenplay.ui.player.engine

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.util.Consumer
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.text.CuesWithTiming
import androidx.media3.extractor.text.DefaultSubtitleParserFactory
import androidx.media3.extractor.text.SubtitleParser

/**
 * Every cue of the subtitle files loaded next to the video, as they are parsed (loader thread).
 * Media3's sample queue only hands out cues from the seek position on; with the subtitle moved
 * later, the ones just before it are due too — [TimedTextRenderer] takes them from here.
 * A subtitle parser factory for the player's media source factory; parsing itself is Media3's.
 */
@OptIn(UnstableApi::class)
class SidecarCues(private val real: SubtitleParser.Factory = DefaultSubtitleParserFactory()) : SubtitleParser.Factory {
    private val files = object : LinkedHashMap<String, List<CuesWithTiming>>() {
        override fun removeEldestEntry(eldest: Map.Entry<String, List<CuesWithTiming>>?) = size > KEEP
    }

    /** The whole file behind [format] (null: not a sidecar, or not parsed yet). */
    fun of(format: Format): List<CuesWithTiming>? = keyOf(format)?.let { k -> synchronized(files) { files[k] } }

    override fun supportsFormat(format: Format) = real.supportsFormat(format)

    override fun getCueReplacementBehavior(format: Format) = real.getCueReplacementBehavior(format)

    override fun create(format: Format): SubtitleParser {
        val parser = real.create(format)
        val key = keyOf(format) ?: return parser
        return Recorder(parser, key)
    }

    private inner class Recorder(private val parser: SubtitleParser, private val key: String) : SubtitleParser by parser {
        override fun parse(data: ByteArray, offset: Int, length: Int, outputOptions: SubtitleParser.OutputOptions, output: Consumer<CuesWithTiming>) {
            val all = ArrayList<CuesWithTiming>()
            parser.parse(data, offset, length, outputOptions) { c ->
                if (c.startTimeUs != C.TIME_UNSET) all.add(c)
                output.accept(c)
            }
            // (only a complete list may stand in for the stream)
            if (outputOptions.startTimeUs == C.TIME_UNSET || outputOptions.outputAllCues) synchronized(files) { files[key] = all }
        }
    }

    companion object {
        /** Files kept: the playing title's, and the queued next episode's. */
        private const val KEEP = 4

        /** The sidecar's own id inside a merged source's format id ("1:ext:3@7" → "ext:3@7"). */
        fun keyOf(format: Format): String? {
            val id = format.id ?: return null
            val at = id.indexOf(PlayerEngine.SIDECAR)
            return if (at < 0) null else id.substring(at)
        }
    }
}
