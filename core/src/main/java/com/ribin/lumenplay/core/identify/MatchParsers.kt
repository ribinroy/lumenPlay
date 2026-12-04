package com.ribin.lumenplay.core.identify

import com.ribin.lumenplay.core.jellyfin.JellyfinParser
import com.ribin.lumenplay.core.library.label
import com.ribin.lumenplay.core.model.ExternalIds
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.plex.PlexParser
import com.ribin.lumenplay.core.util.Js
import com.ribin.lumenplay.core.util.arr
import com.ribin.lumenplay.core.util.int
import com.ribin.lumenplay.core.util.obj
import com.ribin.lumenplay.core.util.objects
import com.ribin.lumenplay.core.util.str

/**
 * What the user typed into the Identify search field → a [MatchQuery]. Pure; the web port
 * mirrors it (spec/cases/identify.json "query").
 *
 * - an IMDb id or link ("tt0111161", "https://www.imdb.com/title/tt0111161/") → by id;
 * - a TMDb link ("themoviedb.org/movie/603-the-matrix") or "tmdb:603" / "tmdb-603" → by id;
 * - "tvdb:81189" / "tvdb-81189" → by id;
 * - anything else is a title; a trailing "(2012)" is its year. Only a year in brackets counts,
 *   so "Blade Runner 2049" stays a title. The field is pre-filled as "Title (Year)".
 */
object MatchQueryParser {
    private val IMDB = Regex("""\btt\d{5,}\b""", RegexOption.IGNORE_CASE)
    private val TMDB_LINK = Regex("""themoviedb\.org/(?:movie|tv)/(\d+)""", RegexOption.IGNORE_CASE)
    private val TMDB = Regex("""^tmdb[\s:\-]*(\d+)$""", RegexOption.IGNORE_CASE)
    private val TVDB = Regex("""^tvdb[\s:\-]*(\d+)$""", RegexOption.IGNORE_CASE)
    private val YEAR = Regex("""^(.*?)\s*\((\d{4})\)$""")

    fun parse(text: String): MatchQuery {
        val t = text.trim()
        IMDB.find(t)?.let { return MatchQuery(ids = ExternalIds.of(it.value, null, null)) }
        (TMDB_LINK.find(t) ?: TMDB.find(t))?.let { return MatchQuery(ids = ExternalIds.of(null, it.groupValues[1], null)) }
        TVDB.find(t)?.let { return MatchQuery(ids = ExternalIds.of(null, null, it.groupValues[1])) }
        val y = YEAR.find(t)
        val year = y?.groupValues?.get(2)?.toInt()?.takeIf { it in 1870..2200 }
        val title = (if (year != null) y.groupValues[1] else t).trim()
        return MatchQuery(title = title.ifEmpty { null }, year = year)
    }

    /** The field's starting text for a title: "Thuppakki (2012)", or just the title. */
    fun prefill(title: String, year: Int?): String = if (year != null) "$title ($year)" else title
}

/**
 * Plex `GET /library/metadata/{id}/matches` → candidates. Each `SearchResult` carries a `guid`
 * (what `/match` takes back), name, year and — on current servers — a summary and an absolute
 * poster URL. Plex's own agent answers with `plex://` guids (no provider ids); legacy agents'
 * guids (`com.plexapp.agents.imdb://tt…`) do carry one.
 */
object PlexMatchParser {
    fun candidates(json: String, server: Server): List<MatchCandidate> {
        val mc = Js.parseObject(json).obj("MediaContainer") ?: return emptyList()
        return mc.arr("SearchResult")?.objects().orEmpty().mapNotNull { r ->
            val guid = r.str("guid") ?: return@mapNotNull null
            val name = r.str("name") ?: return@mapNotNull null
            MatchCandidate(
                server = server,
                name = name,
                year = r.int("year"),
                overview = r.str("summary"),
                posterUrl = absoluteUrl(r.str("thumb")),
                ids = PlexParser.parseGuids(listOf(guid)),
                source = "Plex",
                ref = guid,
            )
        }
    }
}

/**
 * Jellyfin / Emby `POST /Items/RemoteSearch/{Movie|Series}` → candidates. The whole result
 * object is kept as [MatchCandidate.ref]: `/Items/RemoteSearch/Apply/{id}` takes it back as is.
 */
object JellyfinMatchParser {
    fun candidates(json: String, server: Server): List<MatchCandidate> =
        Js.parseArray(json).objects().mapNotNull { r ->
            val name = r.str("Name") ?: return@mapNotNull null
            MatchCandidate(
                server = server,
                name = name,
                year = r.int("ProductionYear") ?: r.str("PremiereDate")?.take(4)?.toIntOrNull(),
                overview = r.str("Overview"),
                posterUrl = absoluteUrl(r.str("ImageUrl")),
                ids = JellyfinParser.externalIds(r),
                source = r.str("SearchProviderName") ?: server.kind.label(),
                ref = r.toString(),
            )
        }
}

/** Only absolute http(s) URLs: a relative one would need the server's token to load. */
private fun absoluteUrl(u: String?): String? =
    u?.takeIf { it.startsWith("https://", ignoreCase = true) || it.startsWith("http://", ignoreCase = true) }
