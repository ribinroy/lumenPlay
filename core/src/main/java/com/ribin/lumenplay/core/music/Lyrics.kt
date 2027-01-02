package com.ribin.lumenplay.core.music

import com.ribin.lumenplay.core.util.Js
import com.ribin.lumenplay.core.util.obj
import com.ribin.lumenplay.core.util.objects
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.math.roundToLong

/** [at]: when the line starts, ms; 0 in plain lyrics. */
data class LyricLine(val at: Long, val text: String)

/** A song's words; [timed] ones follow it. */
data class Lyrics(val timed: Boolean, val lines: List<LyricLine>) {
    /** The line being sung at [ms]; -1 before the first. */
    fun lineAt(ms: Long): Int {
        if (!timed) return -1
        var a = 0
        var b = lines.size
        while (a < b) { val m = (a + b) ushr 1; if (lines[m].at <= ms) a = m + 1 else b = m }
        return a - 1
    }

    /** How long from [ms] until the line changes; null = never again. */
    fun untilNext(ms: Long): Long? = if (!timed) null else lines.getOrNull(lineAt(ms) + 1)?.let { (it.at - ms).coerceAtLeast(0) }
}

/**
 * Lyrics as the servers hand them out: LRC or plain text files, Jellyfin's and Plex's own lists. Web
 * port: tv/web/src/music/lyrics.ts; shared cases: spec/cases/music-lyrics.json.
 */
object LyricsParser {
    private const val MAX_LINES = 1000
    private const val TICKS = 10_000.0
    private val TAG = Regex("^\\s*\\[([a-z#]+):([^\\]]*)]\\s*$", RegexOption.IGNORE_CASE)
    private val STAMP = Regex("^\\s*\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?]")
    private val WORD_STAMP = Regex("<\\d{1,3}:\\d{1,2}(?:[.:]\\d{1,3})?>")
    private val SPACE = Regex("\\s+")
    private val ROW = Regex("\r\n|\r|\n")

    /** What lyrics sites put between the lines: a web address, or one of their set phrases. */
    private val ADDRESS = Regex("https?://|\\bwww\\.|[a-z0-9-]{2,}\\.(?:com|net|org|info|biz|ru|de|io|tv)(?![a-z0-9])", RegexOption.IGNORE_CASE)
    private val ADVERT = Regex("rentanadviser|megalobiz|opensubtitles|musixmatch|advertise your (?:product|brand)|not for commercial use|^\\W*(?:synced|synchroni[sz]ed|subtitles?|subtitled|lyrics (?:provided|powered|licensed)) (?:& corrected )?by\\b", RegexOption.IGNORE_CASE)
    private fun isAd(text: String) = ADDRESS.containsMatchIn(text) || ADVERT.containsMatchIn(text)

    private class Raw(val at: Double, val text: String)

    /** Null when no line has a word in it. Blank lines: one in a row, none at the ends; an advert is one. */
    private fun made(timed: Boolean, raw: List<Raw>): Lyrics? {
        var lines = raw.map { LyricLine(it.at.roundToLong().coerceAtLeast(0), if (isAd(it.text)) "" else it.text.trim()) }
        if (timed) lines = lines.sortedBy { it.at }
        val out = lines.filterIndexed { i, l -> l.text.isNotEmpty() || (i > 0 && lines[i - 1].text.isNotEmpty()) }.take(MAX_LINES)
            .dropLastWhile { it.text.isEmpty() }
        return if (out.any { it.text.isNotEmpty() }) Lyrics(timed, out) else null
    }

    /** An .lrc file, or any other text: that is plain lyrics, line by line. */
    fun fromText(text: String): Lyrics? {
        val timed = ArrayList<Raw>()
        val plain = ArrayList<Raw>()
        var offset = 0.0
        for (row in text.removePrefix("\ufeff").split(ROW)) {
            val tag = TAG.find(row)
            if (tag != null) {
                if (tag.groupValues[1].equals("offset", ignoreCase = true)) offset = tag.groupValues[2].trim().toDoubleOrNull() ?: 0.0
                continue
            }
            val at = ArrayList<Double>(1)
            var rest = row
            while (true) {
                val m = STAMP.find(rest) ?: break
                val (min, sec, part) = m.destructured
                at += (min.toInt() * 60 + sec.toInt()) * 1000.0 + if (part.isEmpty()) 0.0 else "0.$part".toDouble() * 1000
                rest = rest.substring(m.value.length)
            }
            val words = rest.replace(WORD_STAMP, "").replace(SPACE, " ")
            at.forEach { timed += Raw(it, words) }
            plain += Raw(0.0, words)
        }
        // a positive offset brings the lines forward
        return if (timed.isNotEmpty()) made(true, timed.map { Raw(it.at - offset, it.text) }) else made(false, plain)
    }

    /** Jellyfin's LyricDto: Start in ticks, none in plain lyrics. */
    fun fromJellyfin(json: String): Lyrics? {
        val d = runCatching { Js.parseObject(json) }.getOrNull() ?: return null
        val rows = list(d["Lyrics"])
        val offset = (d.obj("Metadata")?.let { num(it["Offset"]) } ?: 0.0) / TICKS
        val timed = rows.mapNotNull { x -> num(x["Start"])?.let { Raw(it, text(x["Text"])) } }
        // all at 0 is no timing
        if (timed.any { it.at > 0 }) return made(true, timed.map { Raw(it.at / TICKS - offset, it.text) })
        return made(false, rows.map { Raw(0.0, text(it["Text"])) })
    }

    /** What a Plex lyric stream answers: the file itself, or Plex's list of lines made of spans. Tolerant: only tried on fakes. */
    fun fromPlex(body: String): Lyrics? = when (body.trimStart().firstOrNull()) {
        '{' -> runCatching {
            val o = Js.parseObject(body)
            fromLines(list((o.obj("MediaContainer") ?: o)["Lyrics"]).flatMap { list(it["Line"]) }.map { r ->
                PlexLine(num(r["startOffset"]), list(r["Span"]).map { num(it["startOffset"]) to text(it["text"]) }, text(r["text"]))
            })
        }.getOrNull()
        '<' -> fromLines(LINE.findAll(body).map { m ->
            PlexLine(
                attr(m.groupValues[1], "startOffset")?.toDoubleOrNull(),
                SPAN.findAll(m.groupValues[2]).map { s -> attr(s.groupValues[1], "startOffset")?.toDoubleOrNull() to attr(s.groupValues[1], "text").orEmpty() }.toList(),
                attr(m.groupValues[1], "text").orEmpty(),
            )
        }.toList())
        else -> fromText(body)
    }

    private val LINE = Regex("<Line\\b([^>]*?)(?:/>|>(.*?)</Line>)", RegexOption.DOT_MATCHES_ALL)
    private val SPAN = Regex("<Span\\b([^>]*)>")
    private val ENTITY = Regex("&(#x?[0-9a-fA-F]+|[a-z]+);")

    private fun attr(tag: String, name: String): String? =
        Regex("\\b$name\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)')").find(tag)?.let { m -> unescape(m.groupValues[1].ifEmpty { m.groupValues[2] }) }

    private fun unescape(s: String) = s.replace(ENTITY) { m ->
        val e = m.groupValues[1]
        when {
            e == "amp" -> "&"; e == "lt" -> "<"; e == "gt" -> ">"; e == "quot" -> "\""; e == "apos" -> "'"
            e.startsWith("#x") -> e.drop(2).toIntOrNull(16)?.let(::char) ?: m.value
            e.startsWith("#") -> e.drop(1).toIntOrNull()?.let(::char) ?: m.value
            else -> m.value
        }
    }

    private fun char(code: Int): String? = if (Character.isValidCodePoint(code)) String(Character.toChars(code)) else null

    private class PlexLine(val at: Double?, val spans: List<Pair<Double?, String>>, val text: String)

    private fun fromLines(rows: List<PlexLine>): Lyrics? {
        val lines = rows.map { r -> (r.at ?: r.spans.firstOrNull()?.first) to if (r.spans.isNotEmpty()) r.spans.joinToString("") { it.second } else r.text }
        val timed = lines.any { (at, _) -> at != null && at > 0 }
        return made(timed, lines.filter { !timed || it.first != null }.map { (at, t) -> Raw(if (timed) at ?: 0.0 else 0.0, t) })
    }

    private fun list(v: Any?): List<JsonObject> = when (v) { is JsonArray -> v.objects(); is JsonObject -> listOf(v); else -> emptyList() }
    private fun text(v: Any?): String = (v as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
    private fun num(v: Any?): Double? = (v as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull?.trim()?.toDoubleOrNull()?.takeIf { it.isFinite() }
}
