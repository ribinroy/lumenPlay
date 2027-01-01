package com.ribin.lumenplay.core.plex

import com.ribin.lumenplay.core.library.Extra
import com.ribin.lumenplay.core.library.Extras
import com.ribin.lumenplay.core.library.TitleLogo
import com.ribin.lumenplay.core.model.Artwork
import com.ribin.lumenplay.core.model.ExternalIds
import com.ribin.lumenplay.core.model.Library
import com.ribin.lumenplay.core.model.LibraryKind
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.MediaVersion
import com.ribin.lumenplay.core.model.Person
import com.ribin.lumenplay.core.model.PersonKind
import com.ribin.lumenplay.core.model.Page
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.SignedInUser
import com.ribin.lumenplay.core.net.isPrivateHost
import com.ribin.lumenplay.core.util.Js
import com.ribin.lumenplay.core.util.arr
import com.ribin.lumenplay.core.library.PersonRef
import com.ribin.lumenplay.core.library.SearchHits
import com.ribin.lumenplay.core.util.bool
import com.ribin.lumenplay.core.util.double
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

    /** /library/sections/{id}/genre → genre title → filter key (insertion order kept). */
    /** A section's filter values by name ("PG-13", "gb/12A"). */
    fun filterTitles(json: String): List<String> =
        Js.parseObject(json).obj("MediaContainer")?.arr("Directory")?.objects().orEmpty().mapNotNull { it.str("title")?.trim()?.takeIf(String::isNotEmpty) }

    fun genres(json: String): Map<String, String> {
        val dirs = Js.parseObject(json).obj("MediaContainer")?.arr("Directory") ?: return emptyMap()
        val out = LinkedHashMap<String, String>()
        dirs.objects().forEach { d ->
            val title = d.str("title")?.trim()?.takeIf { it.isNotEmpty() } ?: return@forEach
            // only a bare tag id is a usable filter value ("key", else fastKey's genre=)
            val key = d.str("key")?.takeIf { k -> k.isNotEmpty() && k.all { it.isDigit() } }
                ?: d.str("fastKey")?.substringAfter("genre=", "")?.substringBefore('&')
                    ?.takeIf { k -> k.isNotEmpty() && k.all { it.isDigit() } }
                ?: return@forEach
            out.putIfAbsent(title, key)
        }
        return out
    }

    /** A Metadata listing; [requestedStart] is used when the container has no `offset`. */
    fun items(json: String, server: Server, requestedStart: Int = 0): Page<MediaItem> {
        val mc = Js.parseObject(json).obj("MediaContainer") ?: return Page(emptyList(), requestedStart, 0)
        val rows = mc.arr("Metadata")?.objects().orEmpty()
        val items = rows.mapNotNull { item(it, server) }
        val start = mc.int("offset") ?: requestedStart
        val total = mc.int("totalSize") ?: (start + rows.size)
        // scanned = rows the server sent, even ones the parser dropped: pagers advance by it
        return Page(items, start, total, scanned = rows.size)
    }

    /** First Metadata entry of a /library/metadata/{id} response. */
    fun metadata(json: String, server: Server): MediaItem? =
        Js.parseObject(json).obj("MediaContainer")?.arr("Metadata")?.objects()?.firstOrNull()?.let { item(it, server) }

    /**
     * `/library/metadata/{id}/extras` → the first trailer's ratingKey (`extraType` 1, subtype
     * "trailer": a local `-trailer` file or a downloaded one), null = none.
     */
    fun trailerExtraId(json: String): String? =
        Js.parseObject(json).obj("MediaContainer")?.arr("Metadata")?.objects().orEmpty()
            .firstOrNull { it.int("extraType") == EXTRA_TRAILER || it.str("subtype") == "trailer" }
            ?.str("ratingKey")

    /** `/library/metadata/{id}/extras` of the title [of]; entries without a file are dropped. */
    fun extras(json: String, of: MediaItem): List<Extra> =
        Js.parseObject(json).obj("MediaContainer")?.arr("Metadata")?.objects().orEmpty().mapNotNull { o ->
            val e = item(o, of.server)?.takeIf { it.versions.isNotEmpty() } ?: return@mapNotNull null
            Extras.of(e, Extras.plexKind(o.str("subtype"), o.int("extraType")), of)
        }

    /** Plex's extraType of a trailer. */
    const val EXTRA_TRAILER = 1

    fun item(o: JsonObject, server: Server): MediaItem? {
        val id = o.str("ratingKey") ?: return null
        val type = when (o.str("type")) {
            "movie" -> MediaType.MOVIE
            "show" -> MediaType.SERIES
            "season" -> MediaType.SEASON
            "episode" -> MediaType.EPISODE
            "collection" -> MediaType.COLLECTION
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
            logo = TitleLogo.plex(o),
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
            seasonId = if (isEpisode) o.str("parentRatingKey") else null,
            genres = tags(o, "Genre"),
            contentRating = o.str("contentRating"),
            releaseDate = o.str("originallyAvailableAt")?.take(10),
            addedAtMs = o.long("addedAt")?.takeIf { it > 0 }?.times(1000),
            lastPlayedAtMs = o.long("lastViewedAt")?.takeIf { it > 0 }?.times(1000),
            libraryId = o.str("librarySectionID"),
            versions = o.arr("Media")?.objects()?.map(::version).orEmpty(),
            people = people(o, server),
            trailerId = o.str("primaryExtraKey")?.substringAfterLast('/')?.takeIf { it.isNotBlank() },
            unwatchedCount = when (type) {
                MediaType.SERIES, MediaType.SEASON -> o.int("leafCount")?.let { it - (o.int("viewedLeafCount") ?: 0) }?.coerceAtLeast(0)
                else -> null
            },
            started = type == MediaType.SERIES && (o.int("viewedLeafCount") ?: 0) > 0,
            sortTitle = o.str("titleSort"),
            rating = (o.double("audienceRating") ?: o.double("rating"))?.takeIf { it > 0.0 },
            childCount = if (type == MediaType.COLLECTION) o.int("childCount") else null,
            plexGuid = o.str("guid")?.takeIf { it.startsWith("plex://") },
        )
    }

    /**
     * `/hubs/search` → items (movie / show / episode hubs) + people (actor / director hubs,
     * section-scoped `Directory` tags). Other hubs (music, photos, collections…) are ignored.
     */
    fun searchHubs(json: String, server: Server): SearchHits {
        val hubs = Js.parseObject(json).obj("MediaContainer")?.arr("Hub")?.objects().orEmpty()
        val items = ArrayList<MediaItem>()
        val people = ArrayList<PersonRef>()
        for (hub in hubs) {
            when (val type = hub.str("type")) {
                "movie", "show", "episode" -> hub.arr("Metadata")?.objects().orEmpty().forEach { m ->
                    item(m, server)?.takeIf { it.type != MediaType.OTHER }?.let(items::add)
                }
                "actor", "director" -> hub.arr("Directory")?.objects().orEmpty().forEach { d ->
                    val id = d.str("id") ?: return@forEach
                    val name = d.str("tag") ?: return@forEach
                    if (!id.all { it.isDigit() }) return@forEach
                    people += PersonRef(
                        server = server,
                        id = id,
                        name = name,
                        photoUrl = d.str("thumb")?.takeIf { it.startsWith("https://") },
                        sectionId = d.str("librarySectionID")?.takeIf { s -> s.all { it.isDigit() } },
                        role = type,
                    )
                }
            }
        }
        return SearchHits(items, people)
    }

    private fun tags(o: JsonObject, key: String): List<String> =
        o.arr(key)?.objects()?.mapNotNull { it.str("tag") }.orEmpty()

    /** A Plex `Media` entry → version info. HDR/Atmos come from the streams (details responses). */
    fun version(m: JsonObject): MediaVersion {
        val part = m.arr("Part")?.objects()?.firstOrNull()
        val streams = part?.arr("Stream")?.objects().orEmpty()
        val video = streams.firstOrNull { it.int("streamType") == 1 }
        val audio = streams.firstOrNull { it.int("streamType") == 2 && it.bool("selected") == true }
            ?: streams.firstOrNull { it.int("streamType") == 2 && it.bool("default") == true }
            ?: streams.firstOrNull { it.int("streamType") == 2 }
        val hdr = when {
            video == null -> null
            video.bool("DOVIPresent") == true -> "DV"
            video.str("colorTrc")?.lowercase() == "smpte2084" -> "HDR10"
            video.str("colorTrc")?.lowercase() == "arib-std-b67" -> "HLG"
            else -> null
        }
        val atmos = audio?.let { a ->
            listOfNotNull(a.str("displayTitle"), a.str("extendedDisplayTitle"), a.str("title"))
                .any { it.contains("atmos", ignoreCase = true) }
        } ?: false
        val channels = audio?.int("channels") ?: m.int("audioChannels")
        return MediaVersion(
            id = m.str("id"),
            resolution = resolutionLabel(m.str("videoResolution"), m.int("height")),
            hdr = hdr,
            audio = if (atmos) "Atmos" else channelsLabel(channels),
            videoCodec = m.str("videoCodec"),
            container = m.str("container"),
            // (several Parts of one Media are one file cut in pieces: one version, all its bytes)
            sizeBytes = m.arr("Part")?.objects()?.mapNotNull { it.long("size") }?.sum()?.takeIf { it > 0 },
            name = m.str("title") ?: part?.str("file"),
            height = m.int("height")?.takeIf { it > 0 },
            bitrateKbps = m.int("bitrate")?.takeIf { it > 0 },
            durationMs = m.long("duration")?.takeIf { it > 0 },
        )
    }

    fun resolutionLabel(videoResolution: String?, height: Int?): String? = when (videoResolution?.lowercase()) {
        "4k", "2160" -> "4K"
        "1080" -> "1080p"
        "720" -> "720p"
        "576", "480", "sd" -> "SD"
        null, "" -> height?.let {
            when {
                it >= 1600 -> "4K"
                it >= 800 -> "1080p"
                it >= 600 -> "720p"
                it > 0 -> "SD"
                else -> null
            }
        }
        else -> videoResolution
    }

    fun channelsLabel(channels: Int?): String? = when (channels) {
        null, 0 -> null
        1 -> "Mono"
        2 -> "Stereo"
        6 -> "5.1"
        8 -> "7.1"
        else -> "${channels}ch"
    }

    private fun people(o: JsonObject, server: Server): List<Person> {
        fun list(key: String, kind: PersonKind) = o.arr(key)?.objects()?.mapNotNull { r ->
            val name = r.str("tag") ?: return@mapNotNull null
            Person(
                name = name,
                role = r.str("role"),
                kind = kind,
                // agent-hosted people images are public https URLs (no token needed)
                photoUrl = r.str("thumb")?.takeIf { it.startsWith("https://") },
                // the library tag id (`actor=<id>` filter); some PMS versions send none
                id = r.str("id")?.takeIf { id -> id.isNotEmpty() && id.all { it.isDigit() } },
                server = server,
            )
        }.orEmpty()
        return list("Role", PersonKind.ACTOR) + list("Director", PersonKind.DIRECTOR) + list("Writer", PersonKind.WRITER)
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
