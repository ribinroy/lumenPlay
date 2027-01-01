package com.ribin.lumenplay.core.jellyfin

import com.ribin.lumenplay.core.library.Extra
import com.ribin.lumenplay.core.library.Extras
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
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.model.SignedInUser
import com.ribin.lumenplay.core.util.Js
import com.ribin.lumenplay.core.util.arr
import com.ribin.lumenplay.core.library.MissingEpisode
import com.ribin.lumenplay.core.library.PersonDetails
import com.ribin.lumenplay.core.library.PersonRef
import com.ribin.lumenplay.core.library.RemoteTrailer
import com.ribin.lumenplay.core.library.TitleLogo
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
import com.ribin.lumenplay.core.plex.PlexParser
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset

/** Pure JSON → domain mapping for Jellyfin responses (no I/O; JVM-testable). */
object JellyfinParser {
    /** Jellyfin ticks are 100 ns. */
    const val TICKS_PER_MS = 10_000L

    /** /System/Info/Public → server identity. */
    fun publicInfo(json: String): Server? {
        val o = Js.parseObject(json)
        val id = o.str("Id") ?: return null
        return Server(ServerKind.JELLYFIN, id, o.str("ServerName") ?: "Jellyfin")
    }

    /** /Genres → names. */
    /** /Items/Filters → the age ratings used in a library. */
    fun officialRatings(json: String): List<String> =
        (Js.parseObject(json).arr("OfficialRatings") ?: emptyList()).mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.content?.takeIf(String::isNotBlank) }

    /** Episodes → the ids of their shows. */
    fun seriesIds(json: String): Page<String> = Js.parseObject(json).let { o ->
        val rows = o.arr("Items")?.objects().orEmpty()
        Page(rows.mapNotNull { it.str("SeriesId") }.distinct(), 0, o.int("TotalRecordCount") ?: rows.size, scanned = rows.size)
    }

    fun genres(json: String): List<String> =
        Js.parseObject(json).arr("Items")?.objects().orEmpty().mapNotNull { it.str("Name")?.trim()?.takeIf { n -> n.isNotEmpty() } }.distinct()

    /** /Users/{uid}/Views → libraries. */
    fun views(json: String, server: Server): List<Library> =
        Js.parseObject(json).arr("Items")?.objects().orEmpty().mapNotNull { v ->
            val id = v.str("Id") ?: return@mapNotNull null
            Library(
                server = server,
                id = id,
                title = v.str("Name") ?: id,
                kind = when (v.str("CollectionType")?.lowercase()) {
                    "movies" -> LibraryKind.MOVIES
                    "tvshows" -> LibraryKind.SHOWS
                    "music" -> LibraryKind.MUSIC
                    "photos", "homevideos" -> LibraryKind.PHOTOS
                    null, "mixed", "folders", "boxsets" -> LibraryKind.MIXED
                    else -> LibraryKind.OTHER
                },
            )
        }

    /** A BaseItemDtoQueryResult (Items + TotalRecordCount + StartIndex). */
    fun items(json: String, server: Server, requestedStart: Int = 0): Page<MediaItem> {
        val o = Js.parseObject(json)
        val rows = o.arr("Items")?.objects().orEmpty()
        val items = rows.mapNotNull { listed(it, server) }
        val start = o.int("StartIndex") ?: requestedStart
        val total = o.int("TotalRecordCount") ?: (start + rows.size)
        // scanned = rows the server sent, even ones the parser dropped: pagers advance by it
        return Page(items, start, total, scanned = rows.size)
    }

    /**
     * A listing's row. Episodes without a file never pass: servers mix them into ordinary listings
     * (a season's `/Items` always, others when the user displays missing episodes), and nothing
     * that plays, counts or marks episodes may see one.
     */
    private fun listed(o: JsonObject, server: Server): MediaItem? = if (isMissingEpisode(o)) null else item(o, server)

    private fun isVirtual(o: JsonObject) = o.str("LocationType").equals("Virtual", ignoreCase = true)
    private fun isMissingEpisode(o: JsonObject) = o.str("Type") == "Episode" && isVirtual(o)

    /** A listing's episodes without a file (numbered ones: others can't be told from the real ones). */
    fun missingEpisodes(json: String, server: Server, requestedStart: Int = 0): Page<MissingEpisode> {
        val o = Js.parseObject(json)
        val rows = o.arr("Items")?.objects().orEmpty()
        val found = rows.filter(::isMissingEpisode).mapNotNull { r ->
            val e = item(r, server) ?: return@mapNotNull null
            MissingEpisode(
                server = server, id = e.id, title = e.title, seriesTitle = e.seriesTitle,
                seasonNumber = e.seasonNumber ?: return@mapNotNull null, episodeNumber = e.episodeNumber ?: return@mapNotNull null,
                episodeNumberEnd = e.episodeNumberEnd, overview = e.overview, premiere = r.str("PremiereDate"),
                still = e.still, backdrop = e.backdrop,
            )
        }
        val start = o.int("StartIndex") ?: requestedStart
        return Page(found, start, o.int("TotalRecordCount") ?: (start + rows.size), scanned = rows.size)
    }

    /** `/Shows/{id}/Seasons` → the seasons without a folder (missing, or just not in one). */
    fun virtualSeasons(json: String, server: Server): List<MediaItem> =
        Js.parseObject(json).arr("Items")?.objects().orEmpty().filter(::isVirtual).mapNotNull { item(it, server) }.filter { it.type == MediaType.SEASON }

    /** A single BaseItemDto (item details). */
    fun itemDetails(json: String, server: Server): MediaItem? = item(Js.parseObject(json), server)

    fun item(o: JsonObject, server: Server): MediaItem? {
        val id = o.str("Id") ?: return null
        val type = when (o.str("Type")) {
            "Movie" -> MediaType.MOVIE
            "Series" -> MediaType.SERIES
            "Season" -> MediaType.SEASON
            "Episode" -> MediaType.EPISODE
            "BoxSet" -> MediaType.COLLECTION
            "TvChannel", "LiveTvChannel", "Program", "LiveTvProgram" -> MediaType.CHANNEL
            else -> MediaType.OTHER
        }
        val isEpisode = type == MediaType.EPISODE
        val user = o.obj("UserData")
        val ownPrimary = o.obj("ImageTags")?.str("Primary")?.let { Artwork(imagePath(id, "Primary"), it) }
        val seriesPrimary = o.str("SeriesId")?.let { sid ->
            o.str("SeriesPrimaryImageTag")?.let { Artwork(imagePath(sid, "Primary"), it) }
        }
        val backdrop = o.arr("BackdropImageTags")?.firstTag()?.let { Artwork(imagePath(id, "Backdrop"), it) }
            ?: o.str("ParentBackdropItemId")?.let { pid ->
                o.arr("ParentBackdropImageTags")?.firstTag()?.let { Artwork(imagePath(pid, "Backdrop"), it) }
            }
        return MediaItem(
            server = server,
            id = id,
            type = type,
            title = o.str("Name") ?: "",
            year = o.int("ProductionYear")?.takeIf { it > 0 },
            overview = o.str("Overview"),
            ids = externalIds(o),
            durationMs = o.long("RunTimeTicks")?.takeIf { it > 0 }?.div(TICKS_PER_MS),
            resumePositionMs = (user?.long("PlaybackPositionTicks") ?: 0L).coerceAtLeast(0L) / TICKS_PER_MS,
            // a box set's "played" isn't a title's: never badge / hide a collection as watched
            played = type != MediaType.COLLECTION && user?.bool("Played") == true,
            poster = if (isEpisode) (seriesPrimary ?: ownPrimary) else ownPrimary,
            backdrop = backdrop,
            still = if (isEpisode) ownPrimary else null,
            logo = TitleLogo.jellyfin(o),
            seriesTitle = if (isEpisode || type == MediaType.SEASON) o.str("SeriesName") else null,
            seriesId = if (isEpisode || type == MediaType.SEASON) o.str("SeriesId") else null,
            seasonNumber = when (type) {
                MediaType.EPISODE -> o.int("ParentIndexNumber")
                MediaType.SEASON -> o.int("IndexNumber")
                else -> null
            },
            episodeNumber = if (isEpisode) o.int("IndexNumber") else null,
            episodeNumberEnd = if (isEpisode) o.int("IndexNumberEnd") else null,
            seasonId = if (isEpisode) o.str("SeasonId") else null,
            genres = o.arr("Genres")?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.takeIf { g -> g.isNotBlank() } }.orEmpty(),
            contentRating = o.str("OfficialRating"),
            releaseDate = o.str("PremiereDate")?.take(10)?.takeIf { it.length == 10 },
            addedAtMs = isoMillis(o.str("DateCreated")),
            lastPlayedAtMs = isoMillis(user?.str("LastPlayedDate")),
            libraryId = null,
            versions = o.arr("MediaSources")?.objects()?.map(::version)
                ?: listOfNotNull(listVersion(o)),
            fileCount = o.int("MediaSourceCount") ?: 0,
            people = o.arr("People")?.objects()?.mapNotNull { person(it, server) }.orEmpty(),
            hasLocalTrailer = (o.int("LocalTrailerCount") ?: 0) > 0,
            remoteTrailerYoutubeIds = o.arr("RemoteTrailers")?.objects()?.let { list ->
                RemoteTrailer.ranked(list.map { RemoteTrailer.Entry(it.str("Name"), it.str("Url")) })
            }.orEmpty(),
            unwatchedCount = if (type == MediaType.SERIES || type == MediaType.SEASON) user?.int("UnplayedItemCount") else null,
            started = type == MediaType.SERIES && (o.int("RecursiveItemCount") ?: 0) > (user?.int("UnplayedItemCount") ?: Int.MAX_VALUE),
            sortTitle = o.str("SortName"),
            rating = o.double("CommunityRating")?.takeIf { it > 0.0 },
            childCount = if (type == MediaType.COLLECTION) o.int("ChildCount") else null,
            favorite = user?.bool("IsFavorite") == true,
        )
    }

    /** `/Persons?searchTerm=…` → people, avatar as a server-relative image. */
    fun persons(json: String, server: Server): List<PersonRef> =
        Js.parseObject(json).arr("Items")?.objects().orEmpty().mapNotNull { p ->
            val id = p.str("Id") ?: return@mapNotNull null
            val name = p.str("Name") ?: return@mapNotNull null
            val tag = p.obj("ImageTags")?.str("Primary") ?: p.str("PrimaryImageTag")
            PersonRef(server = server, id = id, name = name, photo = tag?.let { Artwork(imagePath(id, "Primary"), it) })
        }

    /**
     * `/Users/{uid}/Items/{personId}` (a `Person` BaseItemDto) → details: `PremiereDate` =
     * born, `EndDate` = died, `ProductionLocations[0]` = birthplace, `Overview` = biography.
     */
    fun personDetails(json: String, server: Server): PersonDetails? {
        val o = Js.parseObject(json)
        val id = o.str("Id") ?: return null
        val name = o.str("Name") ?: return null
        val tag = o.obj("ImageTags")?.str("Primary")
        return PersonDetails(
            server = server,
            id = id,
            name = name,
            overview = o.str("Overview"),
            birthDate = isoDate(o.str("PremiereDate")),
            deathDate = isoDate(o.str("EndDate")),
            birthPlace = o.arr("ProductionLocations")?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank) }?.firstOrNull(),
            photo = tag?.let { Artwork(imagePath(id, "Primary"), it) },
            ids = personIds(o),
        )
    }

    /** A person's `ProviderIds`: IMDb `nm…` (not a title's `tt…`), TMDb numeric. */
    private fun personIds(o: JsonObject): ExternalIds {
        val p = o.obj("ProviderIds") ?: return ExternalIds()
        fun get(name: String) = p.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }
            ?.value?.let { (it as? JsonPrimitive)?.contentOrNull?.trim() }
        return ExternalIds(
            imdb = get("Imdb")?.lowercase()?.takeIf { Regex("^nm\\d{5,}$").matches(it) },
            tmdb = get("Tmdb")?.takeIf { it.isNotEmpty() && it.all(Char::isDigit) },
        )
    }

    /** "1956-07-09T00:00:00.0000000Z" → "1956-07-09"; Jellyfin's "0001-…" = unknown. */
    private fun isoDate(v: String?): String? =
        v?.takeIf { it.length >= 10 && !it.startsWith("0001-") }?.substring(0, 10)?.takeIf { Regex("\\d{4}-\\d{2}-\\d{2}").matches(it) }

    /** Listing items carry Width/Height but no MediaSources: resolution only. */
    private fun listVersion(o: JsonObject): MediaVersion? {
        val res = resolutionLabel(o.int("Width"), o.int("Height")) ?: return null
        return MediaVersion(resolution = res)
    }

    /** A Jellyfin MediaSource → version info. */
    fun version(src: JsonObject): MediaVersion {
        val streams = src.arr("MediaStreams")?.objects().orEmpty()
        val video = streams.firstOrNull { it.str("Type") == "Video" }
        val defaultAudio = src.int("DefaultAudioStreamIndex")
        val audios = streams.filter { it.str("Type") == "Audio" }
        val audio = audios.firstOrNull { defaultAudio != null && it.int("Index") == defaultAudio }
            ?: audios.firstOrNull { it.bool("IsDefault") == true } ?: audios.firstOrNull()
        val rangeType = video?.str("VideoRangeType")?.uppercase().orEmpty()
        val hdr = when {
            rangeType.startsWith("DOVI") -> "DV"
            rangeType.startsWith("HDR10") -> "HDR10"
            rangeType == "HLG" -> "HLG"
            video?.str("VideoRange")?.uppercase() == "HDR" -> "HDR"
            else -> null
        }
        val atmos = audio?.let { a ->
            listOfNotNull(a.str("Profile"), a.str("DisplayTitle"), a.str("Title")).any { it.contains("atmos", ignoreCase = true) }
        } ?: false
        return MediaVersion(
            id = src.str("Id"),
            resolution = resolutionLabel(video?.int("Width"), video?.int("Height")),
            hdr = hdr,
            audio = if (atmos) "Atmos" else PlexParser.channelsLabel(audio?.int("Channels")),
            videoCodec = video?.str("Codec"),
            container = src.str("Container"),
            sizeBytes = src.long("Size")?.takeIf { it > 0 },
            name = src.str("Name"),
            height = video?.int("Height")?.takeIf { it > 0 },
            bitrateKbps = src.long("Bitrate")?.takeIf { it > 0 }?.div(1000)?.toInt(),
            durationMs = src.long("RunTimeTicks")?.takeIf { it > 0 }?.div(TICKS_PER_MS),
            linked = src.str("Type") == "Grouping",
        )
    }

    fun resolutionLabel(width: Int?, height: Int?): String? {
        val w = width ?: 0
        val h = height ?: 0
        return when {
            w >= 3200 || h >= 1600 -> "4K"
            w >= 1800 || h >= 800 -> "1080p"
            w >= 1200 || h >= 600 -> "720p"
            w > 0 || h > 0 -> "SD"
            else -> null
        }
    }

    private fun person(p: JsonObject, server: Server): Person? {
        val name = p.str("Name") ?: return null
        val kind = when (p.str("Type")) {
            "Actor", "GuestStar" -> PersonKind.ACTOR
            "Director" -> PersonKind.DIRECTOR
            "Writer" -> PersonKind.WRITER
            "Producer" -> PersonKind.PRODUCER
            else -> PersonKind.OTHER
        }
        val id = p.str("Id")
        return Person(
            name = name,
            role = p.str("Role") ?: if (kind == PersonKind.DIRECTOR) "Director" else null,
            kind = kind,
            photo = if (id != null) p.str("PrimaryImageTag")?.let { Artwork(imagePath(id, "Primary"), it) } else null,
            id = id,
            server = server,
        )
    }

    /** Jellyfin ISO-8601 timestamps ("2024-05-01T18:22:03.1234567Z") → epoch ms. */
    fun isoMillis(value: String?): Long? {
        if (value.isNullOrBlank() || value.startsWith("0001-")) return null
        return runCatching { Instant.parse(value).toEpochMilli() }
            .recoverCatching { OffsetDateTime.parse(value).toInstant().toEpochMilli() }
            .recoverCatching { LocalDateTime.parse(value).toInstant(ZoneOffset.UTC).toEpochMilli() }
            .getOrNull()
    }

    /** A bare BaseItemDto array (e.g. /Users/{uid}/Items/Latest). */
    fun itemArray(json: String, server: Server): List<MediaItem> =
        Js.parseArray(json).objects().mapNotNull { listed(it, server) }

    /** `SpecialFeatures` of the title [of]: videos with their `ExtraType`, without samples and themes. */
    fun specialFeatures(json: String, of: MediaItem): List<Extra> = Js.parseArray(json).objects().mapNotNull { o ->
        val kind = Extras.jellyfinKind(o.str("ExtraType")) ?: return@mapNotNull null
        item(o, of.server)?.let { Extras.of(it, kind, of) }
    }

    /** `ProviderIds` ({"Imdb": "tt…", "Tmdb": "…", "Tvdb": "…"}), keys case-insensitive. */
    fun externalIds(o: JsonObject): ExternalIds {
        val p = o.obj("ProviderIds") ?: return ExternalIds()
        fun get(name: String) = p.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }
            ?.value?.let { (it as? JsonPrimitive)?.contentOrNull }
        return ExternalIds.of(get("Imdb"), get("Tmdb"), get("Tvdb"))
    }

    /** /Users/Me → signed-in user, avatar as a server-relative user image. */
    fun user(json: String): SignedInUser? {
        val o = Js.parseObject(json)
        val name = o.str("Name") ?: return null
        val id = o.str("Id")
        val avatar = if (id != null) o.str("PrimaryImageTag")?.let { Artwork("/Users/$id/Images/Primary", it) } else null
        return SignedInUser(name = name, avatar = avatar)
    }

    private fun imagePath(itemId: String, type: String) = "/Items/$itemId/Images/$type"

    private fun kotlinx.serialization.json.JsonArray.firstTag(): String? =
        firstOrNull()?.let { (it as? JsonPrimitive)?.contentOrNull }?.takeIf { it.isNotBlank() }
}
