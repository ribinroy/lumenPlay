package com.ribin.lumenplay.core.requests

import com.ribin.lumenplay.core.model.Artwork
import com.ribin.lumenplay.core.model.ExternalIds
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Person
import com.ribin.lumenplay.core.model.RequestState
import com.ribin.lumenplay.core.util.Js
import com.ribin.lumenplay.core.util.arr
import com.ribin.lumenplay.core.util.bool
import com.ribin.lumenplay.core.util.double
import com.ribin.lumenplay.core.util.int
import com.ribin.lumenplay.core.util.long
import com.ribin.lumenplay.core.util.obj
import com.ribin.lumenplay.core.util.objects
import com.ribin.lumenplay.core.util.str
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

/**
 * The request server's JSON (seerr-api.yml, `/api/v1`) → models. Pictures are TMDb paths; they
 * become image.tmdb.org URLs (public, no credentials), and only a plain file name is accepted.
 */
object RequestParser {
    private const val IMAGES = "https://image.tmdb.org/t/p/"
    private val IMAGE_PATH = Regex("^/[A-Za-z0-9._-]+$")
    private const val MAX_CAST = 20

    fun image(path: String?, size: String): String? =
        path?.takeIf { IMAGE_PATH.matches(it) }?.let { "$IMAGES$size$it" }

    private fun art(path: String?, size: String) = image(path, size)?.let { Artwork(it) }

    private fun year(date: String?): Int? = date?.take(4)?.toIntOrNull()?.takeIf { it > 1800 }

    /** GET /status + GET /settings/public. */
    fun info(url: String, status: String, public: String): RequestServerInfo {
        val s = Js.parseObject(public)
        val version = Js.parseObject(status).str("version") ?: error("not a request server")
        val type = s.int("mediaServerType")
        return RequestServerInfo(
            url = url,
            name = s.str("applicationTitle")?.take(60) ?: "Requests",
            version = version,
            mediaServer = when (type) {
                null, 1 -> RequestMediaServer.PLEX // Overseerr sends no type: it only knows Plex
                2 -> RequestMediaServer.JELLYFIN
                3 -> RequestMediaServer.EMBY
                else -> RequestMediaServer.NONE
            },
            mediaServerName = s.str("jellyfinServerName")?.take(60),
            mediaLogin = s.bool("mediaServerLogin") ?: true,
            localLogin = s.bool("localLogin") ?: true,
            movies4k = s.bool("movie4kEnabled") ?: false,
            series4k = s.bool("series4kEnabled") ?: false,
            partialRequests = s.bool("partialRequestsEnabled") ?: true,
            specials = s.bool("enableSpecialEpisodes") ?: false,
            seerr = type != null,
        )
    }

    /** False while the server still waits for its first-run setup. */
    fun initialized(public: String): Boolean = Js.parseObject(public).bool("initialized") ?: true

    fun user(json: String): RequestUser = user(Js.parseObject(json)) ?: error("no user")

    private fun user(o: JsonObject): RequestUser? {
        val id = o.int("id")?.takeIf { it > 0 } ?: return null
        val name = listOf("displayName", "username", "jellyfinUsername", "plexUsername", "email").firstNotNullOfOrNull { o.str(it) }
        return RequestUser(id, name?.take(80) ?: "User $id", o.long("permissions") ?: 0L)
    }

    /** GET /user (API key only): who a request can be made as. */
    fun users(json: String): List<RequestUser> = Js.parseObject(json).arr("results")?.objects().orEmpty().mapNotNull(::user)

    /** GET /search, /discover/trending: movies and shows; people and collections are left out. */
    fun titles(json: String, seerr: Boolean): List<MediaItem> =
        Js.parseObject(json).arr("results")?.objects().orEmpty().mapNotNull { title(it, seerr) }.distinctBy { it.id }

    private fun type(o: JsonObject): MediaType? = when (o.str("mediaType")) {
        "movie" -> MediaType.MOVIE
        "tv" -> MediaType.SERIES
        else -> null
    }

    private fun title(o: JsonObject, seerr: Boolean): MediaItem? {
        val type = type(o) ?: return null
        return item(o, type, RequestRules.titleState(o.obj("mediaInfo")?.int("status"), entries(o), is4k = false, seerr = seerr))
    }

    private fun item(o: JsonObject, type: MediaType, state: RequestState): MediaItem? {
        val id = o.int("id")?.takeIf { it > 0 } ?: return null
        val name = o.str("title") ?: o.str("name") ?: return null
        val date = o.str("releaseDate") ?: o.str("firstAirDate")
        val media = o.obj("mediaInfo")
        val ext = o.obj("externalIds")
        return MediaItem(
            server = Requests.SERVER,
            id = Requests.itemId(type, id),
            type = type,
            title = name,
            year = year(date),
            overview = o.str("overview"),
            ids = ExternalIds.of(
                o.str("imdbId") ?: ext?.str("imdbId") ?: media?.str("imdbId"),
                id.toString(),
                ext?.str("tvdbId") ?: media?.str("tvdbId"),
            ),
            poster = art(o.str("posterPath"), "w500"),
            backdrop = art(o.str("backdropPath"), "w1280"),
            releaseDate = date?.take(10),
            rating = o.double("voteAverage")?.takeIf { it > 0 },
            request = state,
        )
    }

    private fun entries(o: JsonObject): List<RequestEntry> =
        o.obj("mediaInfo")?.arr("requests")?.objects().orEmpty().mapNotNull(::entry)

    private fun entry(o: JsonObject): RequestEntry? {
        return RequestEntry(
            id = o.int("id") ?: return null,
            status = o.int("status") ?: return null,
            is4k = o.bool("is4k") ?: false,
            userId = o.obj("requestedBy")?.int("id"),
            seasons = o.arr("seasons")?.objects().orEmpty().mapNotNull { it.int("seasonNumber") },
        )
    }

    /** GET /movie/{id} or /tv/{id}. */
    fun details(json: String, ref: RequestRef, info: RequestServerInfo): RequestTitle {
        val o = Js.parseObject(json)
        val media = o.obj("mediaInfo")
        val requests = entries(o)
        val state = RequestRules.titleState(media?.int("status"), requests, is4k = false, seerr = info.seerr)
        val base = item(o, ref.type, state) ?: error("no title")
        val minutes = o.long("runtime") ?: (o.arr("episodeRunTime")?.firstOrNull() as? JsonPrimitive)?.longOrNull
        val item = base.copy(
            durationMs = minutes?.takeIf { it > 0 }?.times(60_000L),
            genres = o.arr("genres")?.objects().orEmpty().mapNotNull { it.str("name") },
            contentRating = rating(o),
            people = o.obj("credits")?.arr("cast")?.objects().orEmpty().take(MAX_CAST).mapNotNull { p ->
                p.str("name")?.let { Person(it, p.str("character"), photoUrl = image(p.str("profilePath"), "w185")) }
            },
        )
        val status = media?.arr("seasons")?.objects().orEmpty().associateBy { it.int("seasonNumber") }
        val seasons = o.arr("seasons")?.objects().orEmpty().mapNotNull { s ->
            val n = s.int("seasonNumber") ?: return@mapNotNull null
            val episodes = s.int("episodeCount") ?: 0
            if (n < 0 || n == 0 && !info.specials || episodes == 0) return@mapNotNull null
            RequestSeason(
                number = n,
                name = s.str("name") ?: if (n == 0) "Specials" else "Season $n",
                episodes = episodes,
                year = year(s.str("airDate")),
                state = RequestRules.seasonState(n, status[n]?.int("status"), requests, is4k = false),
                state4k = RequestRules.seasonState(n, status[n]?.int("status4k"), requests, is4k = true),
            )
        }.sortedBy { if (it.number == 0) Int.MAX_VALUE else it.number }
        return RequestTitle(
            item = item,
            ref = ref,
            state = state,
            state4k = RequestRules.titleState(media?.int("status4k"), requests, is4k = true, seerr = info.seerr),
            seasons = seasons,
            requests = requests,
        )
    }

    /** The age rating: the US one ("PG-13", "TV-MA") as the media servers show it, else any. */
    private fun rating(o: JsonObject): String? {
        fun pick(rows: List<JsonObject>, of: (JsonObject) -> String?): String? =
            (rows.sortedByDescending { it.str("iso_3166_1") == "US" }).firstNotNullOfOrNull(of)
        o.obj("contentRatings")?.arr("results")?.objects()?.let { rows -> return pick(rows) { it.str("rating") } }
        return pick(o.obj("releases")?.arr("results")?.objects().orEmpty()) { r ->
            r.arr("release_dates")?.objects().orEmpty().firstNotNullOfOrNull { it.str("certification") }
        }
    }

    /** One of GET /request's entries before its title is looked up. */
    data class Listed(val entry: RequestEntry, val ref: RequestRef, val mediaStatus: Int?)

    /** GET /request: newest first; entries of titles without a TMDb id are left out. */
    fun requests(json: String): List<Listed> = Js.parseObject(json).arr("results")?.objects().orEmpty().mapNotNull { o ->
        val media = o.obj("media") ?: return@mapNotNull null
        val e = entry(o) ?: return@mapNotNull null
        val id = media.int("tmdbId")?.takeIf { it > 0 } ?: return@mapNotNull null
        val tv = (o.str("type") ?: media.str("mediaType")) == "tv"
        Listed(e, RequestRef(if (tv) MediaType.SERIES else MediaType.MOVIE, id), media.int(if (e.is4k) "status4k" else "status"))
    }

    /** GET /user/{id}/quota. */
    fun quotas(json: String): RequestQuotas {
        val o = Js.parseObject(json)
        fun quota(q: JsonObject?) = RequestQuota(q?.int("limit"), q?.int("days"), q?.int("remaining"), q?.bool("restricted") ?: false)
        return RequestQuotas(quota(o.obj("movie")), quota(o.obj("tv")))
    }

    /** An error answer's own text: `message`, else `error` (when it is a sentence, not a code). */
    fun message(body: String): String? = runCatching {
        val o = Js.parseObject(body)
        o.str("message") ?: (o["error"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
    }.getOrNull()
}
