package com.ribin.lumenplay.core.jellyfin

import com.ribin.lumenplay.core.model.Artwork
import com.ribin.lumenplay.core.model.ExternalIds
import com.ribin.lumenplay.core.model.Library
import com.ribin.lumenplay.core.model.LibraryKind
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Page
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.model.SignedInUser
import com.ribin.lumenplay.core.util.Js
import com.ribin.lumenplay.core.util.arr
import com.ribin.lumenplay.core.util.bool
import com.ribin.lumenplay.core.util.int
import com.ribin.lumenplay.core.util.long
import com.ribin.lumenplay.core.util.obj
import com.ribin.lumenplay.core.util.objects
import com.ribin.lumenplay.core.util.str
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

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
        val items = o.arr("Items")?.objects().orEmpty().mapNotNull { item(it, server) }
        val start = o.int("StartIndex") ?: requestedStart
        val total = o.int("TotalRecordCount") ?: (start + items.size)
        return Page(items, start, total)
    }

    /** A single BaseItemDto (item details). */
    fun itemDetails(json: String, server: Server): MediaItem? = item(Js.parseObject(json), server)

    fun item(o: JsonObject, server: Server): MediaItem? {
        val id = o.str("Id") ?: return null
        val type = when (o.str("Type")) {
            "Movie" -> MediaType.MOVIE
            "Series" -> MediaType.SERIES
            "Season" -> MediaType.SEASON
            "Episode" -> MediaType.EPISODE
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
            played = user?.bool("Played") == true,
            poster = if (isEpisode) (seriesPrimary ?: ownPrimary) else ownPrimary,
            backdrop = backdrop,
            still = if (isEpisode) ownPrimary else null,
            seriesTitle = if (isEpisode || type == MediaType.SEASON) o.str("SeriesName") else null,
            seriesId = if (isEpisode || type == MediaType.SEASON) o.str("SeriesId") else null,
            seasonNumber = when (type) {
                MediaType.EPISODE -> o.int("ParentIndexNumber")
                MediaType.SEASON -> o.int("IndexNumber")
                else -> null
            },
            episodeNumber = if (isEpisode) o.int("IndexNumber") else null,
        )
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
