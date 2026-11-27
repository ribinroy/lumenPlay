package com.ribin.lumenplay.core.plex

import com.ribin.lumenplay.core.model.Artwork
import com.ribin.lumenplay.core.model.ExternalIds
import com.ribin.lumenplay.core.model.Library
import com.ribin.lumenplay.core.model.LibraryKind
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Page
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.SignedInUser
import com.ribin.lumenplay.core.net.isPrivateHost
import com.ribin.lumenplay.core.util.Js
import com.ribin.lumenplay.core.util.arr
import com.ribin.lumenplay.core.util.bool
import com.ribin.lumenplay.core.util.int
import com.ribin.lumenplay.core.util.long
import com.ribin.lumenplay.core.util.obj
import com.ribin.lumenplay.core.util.objects
import com.ribin.lumenplay.core.util.str
import kotlinx.serialization.json.JsonObject

/** A Plex Media Server found via plex.tv resources, with connection URIs in try-order. */
data class PlexResource(
    val name: String,
    val machineId: String,
    val candidates: List<String>,
)

/** Pure JSON → domain mapping for Plex responses (no I/O; JVM-testable). */
object PlexParser {

    fun machineId(json: String): String? = Js.parseObject(json).obj("MediaContainer")?.str("machineIdentifier")

    fun sections(json: String, server: Server): List<Library> {
        val dirs = Js.parseObject(json).obj("MediaContainer")?.arr("Directory") ?: return emptyList()
        return dirs.objects().mapNotNull { d ->
            val id = d.str("key") ?: return@mapNotNull null
            Library(
                server = server,
                id = id,
                title = d.str("title") ?: id,
                kind = when (d.str("type")) {
                    "movie" -> LibraryKind.MOVIES
                    "show" -> LibraryKind.SHOWS
                    "artist" -> LibraryKind.MUSIC
                    "photo" -> LibraryKind.PHOTOS
                    else -> LibraryKind.OTHER
                },
            )
        }
    }

    /** A Metadata listing; [requestedStart] is used when the container has no `offset`. */
    fun items(json: String, server: Server, requestedStart: Int = 0): Page<MediaItem> {
        val mc = Js.parseObject(json).obj("MediaContainer") ?: return Page(emptyList(), requestedStart, 0)
        val items = mc.arr("Metadata")?.objects()?.mapNotNull { item(it, server) }.orEmpty()
        val start = mc.int("offset") ?: requestedStart
        val total = mc.int("totalSize") ?: (start + items.size)
        return Page(items, start, total)
    }

    /** First Metadata entry of a /library/metadata/{id} response. */
    fun metadata(json: String, server: Server): MediaItem? =
        Js.parseObject(json).obj("MediaContainer")?.arr("Metadata")?.objects()?.firstOrNull()?.let { item(it, server) }

    fun item(o: JsonObject, server: Server): MediaItem? {
        val id = o.str("ratingKey") ?: return null
        val type = when (o.str("type")) {
            "movie" -> MediaType.MOVIE
            "show" -> MediaType.SERIES
            "season" -> MediaType.SEASON
            "episode" -> MediaType.EPISODE
            else -> MediaType.OTHER
        }
        val isEpisode = type == MediaType.EPISODE
        val thumb = o.str("thumb")?.let(::Artwork)
        val duration = o.long("duration")?.takeIf { it > 0 }
        val viewOffset = o.long("viewOffset") ?: 0L
        val played = when (type) {
            MediaType.SERIES, MediaType.SEASON -> {
                val leaves = o.int("leafCount") ?: 0
                leaves > 0 && (o.int("viewedLeafCount") ?: 0) >= leaves
            }
            else -> (o.int("viewCount") ?: 0) > 0
        }
        return MediaItem(
            server = server,
            id = id,
            type = type,
            title = o.str("title") ?: "",
            year = o.int("year")?.takeIf { it > 0 },
            overview = o.str("summary"),
            ids = externalIds(o),
            durationMs = duration,
            resumePositionMs = viewOffset.coerceAtLeast(0L),
            played = played,
            poster = if (isEpisode) (o.str("grandparentThumb")?.let(::Artwork) ?: thumb)
                else if (type == MediaType.SEASON) (thumb ?: o.str("parentThumb")?.let(::Artwork))
                else thumb,
            backdrop = (o.str("art") ?: o.str("grandparentArt"))?.let(::Artwork),
            still = if (isEpisode) thumb else null,
            seriesTitle = when (type) {
                MediaType.EPISODE -> o.str("grandparentTitle")
                MediaType.SEASON -> o.str("parentTitle")
                else -> null
            },
            seriesId = when (type) {
                MediaType.EPISODE -> o.str("grandparentRatingKey")
                MediaType.SEASON -> o.str("parentRatingKey")
                else -> null
            },
            seasonNumber = when (type) {
                MediaType.EPISODE -> o.int("parentIndex")
                MediaType.SEASON -> o.int("index")
                else -> null
            },
            episodeNumber = if (isEpisode) o.int("index") else null,
        )
    }

    /**
     * Provider ids from the `Guid` array (`includeGuids=1`: "imdb://tt…", "tmdb://…",
     * "tvdb://…") with a fallback to the legacy agent `guid` attribute
     * ("com.plexapp.agents.imdb://tt…?lang=en"). New-agent "plex://…" guids carry none.
     */
    fun externalIds(o: JsonObject): ExternalIds {
        val guids = o.arr("Guid")?.objects()?.mapNotNull { it.str("id") }.orEmpty() +
            listOfNotNull(o.str("guid"))
        return parseGuids(guids)
    }

    fun parseGuids(guids: List<String>): ExternalIds {
        var imdb: String? = null
        var tmdb: String? = null
        var tvdb: String? = null
        for (g in guids) {
            val scheme = g.substringBefore("://", "").lowercase()
            if (scheme.isEmpty()) continue
            // Only item-level ids: legacy episode guids look like "thetvdb://<series>/<s>/<e>".
            val value = g.substringAfter("://").substringBefore('?')
            if (value.isEmpty() || value.contains('/')) continue
            when (scheme.substringAfterLast('.')) {
                "imdb" -> if (imdb == null) imdb = value
                "tmdb", "themoviedb" -> if (tmdb == null) tmdb = value
                "tvdb", "thetvdb" -> if (tvdb == null) tvdb = value
            }
        }
        return ExternalIds.of(imdb, tmdb, tvdb)
    }

    /**
     * Owned servers from plex.tv `/api/v2/resources`, each with its connection URIs ordered:
     * private-LAN local first, then any non-relay, then relay (stable within a rank).
     */
    fun resources(json: String): List<PlexResource> =
        Js.parseArray(json).objects().mapNotNull { dev ->
            val provides = dev.str("provides").orEmpty().split(",").map { it.trim() }
            if (dev.bool("owned") != true || "server" !in provides) return@mapNotNull null
            val machineId = dev.str("clientIdentifier") ?: return@mapNotNull null
            val conns = dev.arr("connections")?.objects().orEmpty()
            val ordered = conns.sortedBy { c ->
                val local = c.bool("local") == true
                val relay = c.bool("relay") == true
                when {
                    local && isPrivateHost(c.str("address").orEmpty()) -> 0
                    !relay -> 1
                    else -> 2
                }
            }
            PlexResource(
                name = dev.str("name") ?: "Plex",
                machineId = machineId,
                candidates = ordered.mapNotNull { it.str("uri")?.trimEnd('/') },
            )
        }

    /** PMS `/myplex/account` (MyPlex object) or plex.tv `/api/v2/user` → signed-in user. */
    fun account(json: String): SignedInUser? {
        val root = Js.parseObject(json)
        val o = root.obj("MyPlex") ?: root
        val name = o.str("title") ?: o.str("friendlyName") ?: o.str("username") ?: o.str("authUserName")
            ?: return null
        val avatar = o.str("thumb")?.takeIf { it.startsWith("https://") }
        return SignedInUser(name = name, avatarUrl = avatar)
    }
}
