package com.ribin.lumenplay.core.playback

import com.ribin.lumenplay.core.prefs.VideoQuality
import kotlin.math.roundToLong

/**
 * Quality in the player (OSD → Quality), pure: what can be picked for the file that plays, and how
 * the picture now is said. A pick is a limit on top of Settings' ([PlaybackDecider.maxBitrateKbps]):
 * the server converts the same file down to it; it never raises what Settings allow, and never
 * changes the file. The web app mirrors this in `playerQuality.ts` (`spec/cases/player-quality.json`).
 */
object PlayerQuality {
    /** One row of the sheet; [pick] null = the file itself, as far as Settings allow. */
    data class Row(val pick: VideoQuality?, val label: String, val tag: String?)

    /** What the player shows of it (null = no control): the chip, the line that says what plays, the sheet. */
    data class Ui(val rows: List<Row>, val selected: Int, val chip: String, val state: String, val converted: Boolean)

    const val TITLE = "Quality"
    const val NOTE = "Only for this title and its next episodes"

    /** The picture's lines as people name them: 2160 / 1080 / 720 / 480 (wide films by their width). Null = not known. */
    fun lines(height: Int?, width: Int? = null): Int? = when (MediaLabels.resolution(height, width)) {
        "4K" -> 2160
        "1080p" -> 1080
        "720p" -> 720
        "SD" -> 480
        else -> null
    }

    /**
     * The sheet's rows for a file of [fileLines] at [fileKbps] under Settings' limits: the file first,
     * then the steps of Settings → Quality below it. Empty = nothing lower to offer (no control).
     * [maxLines]: no step above what the device takes converted.
     */
    fun rows(fileLines: Int?, fileKbps: Int?, limitKbps: Int?, limitLines: Int?, maxLines: Int? = null): List<Row> {
        val topLines = listOfNotNull(fileLines, limitLines).minOrNull()
        val topKbps = listOfNotNull(fileKbps, limitKbps).minOrNull()
        val steps = VideoQuality.entries.filter { q ->
            val h = q.maxHeight ?: return@filter false
            val k = q.maxBitrateKbps ?: return@filter false
            val above = (topLines != null && h > topLines) || (topKbps != null && k > topKbps) || (maxLines != null && h > maxLines)
            val below = (topLines != null && h < topLines) || (topKbps != null && k < topKbps)
            !above && below
        }
        if (steps.isEmpty()) return emptyList()
        val limited = (limitKbps != null && fileKbps != null && fileKbps > limitKbps) || (limitLines != null && fileLines != null && fileLines > limitLines)
        val first = if (limited) Row(null, "Settings limit", join(limitLines?.let { name(minOf(it, fileLines ?: it)) }, limitKbps, " · "))
        else Row(null, "Original", join(fileLines?.let { name(it, file = true) }, fileKbps, " · "))
        return listOf(first) + steps.map { Row(it, it.label, null) }
    }

    /** The chip: "4K", "1080p" ("Quality" when nothing is known). */
    fun chip(converted: Boolean, fileLines: Int?, limitLines: Int?): String =
        shown(converted, fileLines, limitLines)?.let { name(it, file = !converted) } ?: TITLE

    /** What plays: "Original · 4K", "Converted · 1080p 8 Mbps" (the limits are the pick's and Settings' together). */
    fun state(converted: Boolean, fileLines: Int?, fileKbps: Int?, limitKbps: Int?, limitLines: Int?): String {
        val lines = shown(converted, fileLines, limitLines)
        if (!converted) return listOfNotNull("Original", lines?.let { name(it, file = true) }).joinToString(" · ")
        // (a limit above the file's own rate changes nothing: not named)
        val kbps = limitKbps?.takeIf { fileKbps == null || it < fileKbps }
        return listOfNotNull("Converted", join(lines?.let { name(it) }, kbps, " ")).joinToString(" · ")
    }

    /** [Ui] for [input]'s file with its pick; [converted]: the server re-encodes the picture. Null = nothing to offer. */
    fun ui(input: DecisionInput, converted: Boolean): Ui? {
        if (!input.playback.allowTranscode) return null
        val file = lines(input.source.video?.height, input.source.video?.width)
        val kbps = input.source.bitrateKbps
        val device = lines(PlaybackDecider.convertedMaxHeight(input))
        val settings = input.copy(pick = null)
        val rows = rows(file, kbps, PlaybackDecider.maxBitrateKbps(settings), PlaybackDecider.maxHeight(settings), device)
        if (rows.isEmpty()) return null
        val limitLines = listOfNotNull(PlaybackDecider.maxHeight(input), device.takeIf { converted }).minOrNull()
        return Ui(
            rows, rows.indexOfFirst { it.pick == input.pick }.coerceAtLeast(0), chip(converted, file, limitLines),
            state(converted, file, kbps, PlaybackDecider.maxBitrateKbps(input), limitLines), converted,
        )
    }

    /** The server couldn't: what was asked for, and what plays again. */
    fun refused(pick: VideoQuality?, back: String): String =
        if (pick == null) "The original can't play here. Back to: $back" else "The server can't convert this to ${pick.label}. Back to: $back"

    private fun shown(converted: Boolean, fileLines: Int?, limitLines: Int?): Int? =
        if (converted) listOfNotNull(fileLines, limitLines).minOrNull() else fileLines

    private fun name(lines: Int, file: Boolean = false) = if (lines >= 2160) "4K" else if (file && lines <= 480) "SD" else "${lines}p"

    private fun join(name: String?, kbps: Int?, sep: String): String? =
        listOfNotNull(name, kbps?.let(::mbps)).joinToString(sep).ifEmpty { null }

    /** "58 Mbps", "8 Mbps", "1.5 Mbps". */
    private fun mbps(kbps: Int): String {
        if (kbps >= 10_000) return "${(kbps / 1000.0).roundToLong()} Mbps"
        val tenths = (kbps / 100.0).roundToLong()
        return "${tenths / 10}${if (tenths % 10 == 0L) "" else ".${tenths % 10}"} Mbps"
    }
}
