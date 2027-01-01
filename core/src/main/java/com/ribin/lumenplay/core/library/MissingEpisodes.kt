package com.ribin.lumenplay.core.library

import com.ribin.lumenplay.core.model.Artwork
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.time.TimeZones
import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneOffset

/**
 * An episode the server knows about but has no file for (Jellyfin / Emby "virtual" episodes).
 * Deliberately NOT a [MediaItem]: nothing that plays, counts, marks or casts episodes can take
 * one by mistake. Only Details reads these ([MissingEpisodesLoader]).
 */
data class MissingEpisode(
    val server: Server,
    val id: String,
    val title: String,
    val seriesTitle: String?,
    val seasonNumber: Int,
    val episodeNumber: Int,
    /** The last episode of an entry that spans several (`IndexNumberEnd`). */
    val episodeNumberEnd: Int? = null,
    val overview: String? = null,
    /** The server's premiere date as sent (`PremiereDate`); read it with [MissingEpisodes.air]. */
    val premiere: String? = null,
    val still: Artwork? = null,
    val backdrop: Artwork? = null,
) {
    val key: String get() = "missing:${server.kind}:${server.id}:$id"
}

/** One card of Details' episode row: an episode that can be played, or one that isn't there. */
sealed interface EpisodeCell {
    val key: String

    data class Real(val item: MediaItem) : EpisodeCell { override val key get() = item.key }
    data class Missing(val episode: MissingEpisode) : EpisodeCell { override val key get() = episode.key }
}

/**
 * Details' missing / upcoming episodes: which count as missing, where they go in the row, and
 * what their air date means. Pure. The web app ports this (tv/web/src/missingEpisodes.ts);
 * spec/cases/missing-episodes.json binds both.
 */
object MissingEpisodes {
    const val NOT_ON_SERVER = "Not on your server"

    /** [upcoming] = still to air; [date] (the viewer's calendar) null = the server doesn't say. */
    data class Air(val upcoming: Boolean, val date: LocalDate?, val today: Boolean = false)

    /**
     * [candidates] of [season] that no server has: an episode in [present] (every server's
     * episodes) with the same season + number — or a multi-episode file spanning it — means it
     * isn't missing. An entry spanning several is dropped only when all of them are there. One
     * per number (the first server's), in episode order.
     */
    fun select(candidates: List<MissingEpisode>, present: List<MediaItem>, season: Int): List<MissingEpisode> {
        val have = HashSet<Int>()
        for (e in present) {
            if (e.type != MediaType.EPISODE || e.seasonNumber != season) continue
            val n = e.episodeNumber ?: continue
            for (i in span(n, e.episodeNumberEnd)) have += i
        }
        val seen = HashSet<Int>()
        return candidates.filter { it.seasonNumber == season && span(it.episodeNumber, it.episodeNumberEnd).any { n -> n !in have } }
            .sortedBy { it.episodeNumber }
            .filter { seen.add(it.episodeNumber) }
    }

    /** [real] (kept in its order) with each of [missing] before the first later episode of its season. */
    fun row(real: List<MediaItem>, missing: List<MissingEpisode>): List<EpisodeCell> {
        val out = real.mapTo(ArrayList<EpisodeCell>(real.size + missing.size)) { EpisodeCell.Real(it) }
        for (m in missing.sortedBy { it.episodeNumber }) {
            val at = out.indexOfFirst { c ->
                c is EpisodeCell.Real && c.item.seasonNumber == m.seasonNumber && (c.item.episodeNumber ?: Int.MAX_VALUE) > m.episodeNumber
            }
            if (at < 0) out += EpisodeCell.Missing(m) else out.add(at, EpisodeCell.Missing(m))
        }
        return out
    }

    /**
     * What a server's premiere date means at [nowMs] on the viewer's clock ([offsetMs] ahead of
     * UTC). Midnight (UTC, or the viewer's own) is a bare date: that calendar day, not a time —
     * today still counts as upcoming. Any other time of day is a real moment: upcoming until it
     * has passed.
     */
    fun air(premiere: String?, nowMs: Long, offsetMs: (Long) -> Long = { TimeZones.offsetMs(it) }): Air {
        val p = parse(premiere) ?: return Air(upcoming = false, date = null)
        val today = Instant.ofEpochMilli(nowMs + offsetMs(nowMs)).atOffset(ZoneOffset.UTC).toLocalDate()
        val utc = p.atOffset(ZoneOffset.UTC).toLocalDateTime()
        val local = p.plusMillis(offsetMs(p.toEpochMilli())).atOffset(ZoneOffset.UTC).toLocalDateTime()
        val (date, upcoming) = when {
            utc.toLocalTime() == LocalTime.MIDNIGHT -> utc.toLocalDate().let { it to !it.isBefore(today) }
            local.toLocalTime() == LocalTime.MIDNIGHT -> local.toLocalDate().let { it to !it.isBefore(today) }
            else -> local.toLocalDate() to (p.toEpochMilli() > nowMs)
        }
        return Air(upcoming, date, today = date == today)
    }

    private fun span(from: Int, to: Int?): IntRange = from..(to ?: from).coerceIn(from, from + MAX_SPAN)

    private fun parse(s: String?): Instant? {
        val m = ISO.find(s?.trim() ?: return null) ?: return null
        val (y, mo, d, h, mi, sec, zone) = m.destructured
        if (y.toInt() < MIN_YEAR) return null // "0001-01-01": the server's empty date
        return try {
            val t = LocalDateTime.of(y.toInt(), mo.toInt(), d.toInt(), h.ifEmpty { "0" }.toInt(), mi.ifEmpty { "0" }.toInt(), sec.ifEmpty { "0" }.toInt())
            val offset = if (zone.isEmpty() || zone == "Z") 0 else {
                val digits = zone.drop(1).replace(":", "")
                (if (zone[0] == '-') -1 else 1) * (digits.take(2).toInt() * 60 + digits.drop(2).toInt())
            }
            t.toInstant(ZoneOffset.UTC).minusSeconds(offset * 60L)
        } catch (_: DateTimeException) {
            null
        }
    }

    private const val MIN_YEAR = 1900
    /** A file never spans more than this (a wild `IndexNumberEnd`). */
    private const val MAX_SPAN = 100
    private val ISO = Regex("""^(\d{4})-(\d{2})-(\d{2})(?:T(\d{2}):(\d{2}):(\d{2})(?:\.\d+)?(Z|[+-]\d{2}:?\d{2})?)?$""")
}
