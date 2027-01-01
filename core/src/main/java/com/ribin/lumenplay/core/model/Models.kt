package com.ribin.lumenplay.core.model

import java.io.Serializable

/**
 * Common, backend-neutral domain model. Pure Kotlin (no Android, no UI) so it can move to a
 * Kotlin Multiplatform module later. Nothing here ever holds a server token except the
 * [ServerSession]s, which are built from secure storage at runtime and never persisted as-is.
 */

/** Supported server kinds. EMBY speaks the same REST API as Jellyfin (Jellyfin forked Emby). */
enum class ServerKind { PLEX, JELLYFIN, EMBY;
    /** Speaks the Jellyfin / Emby REST API (shared client, playback and progress reporting). */
    val jellyfinApi: Boolean get() = this == JELLYFIN || this == EMBY
}

/** A configured media server. [id] = Plex machineIdentifier / Jellyfin server Id. */
data class Server(
    val kind: ServerKind,
    val id: String,
    val name: String,
) : Serializable {
    /** "kind:id": the one key every per-server map / set uses (offline state, favorites, routes …). */
    val key: String get() = "$kind:$id"
}

/** Everything needed to call a server: where it is and who we are. */
sealed interface ServerSession {
    val server: Server
    val baseUrl: String
    val token: String
}

data class PlexSession(
    override val server: Server,
    override val baseUrl: String,
    override val token: String,
) : ServerSession {
    override fun toString() = "PlexSession(server=$server, baseUrl=$baseUrl, token=***)"
}

/** A Jellyfin — or Emby (same API) — session; [server].kind says which. */
data class JellyfinSession(
    override val server: Server,
    override val baseUrl: String,
    override val token: String,
    val userId: String,
) : ServerSession {
    override fun toString() = "JellyfinSession(server=$server, baseUrl=$baseUrl, userId=$userId, token=***)"
}

enum class LibraryKind { MOVIES, SHOWS, MUSIC, PHOTOS, MIXED, OTHER }

/** A top-level library: Plex section / Jellyfin user view. */
data class Library(
    val server: Server,
    val id: String,
    val title: String,
    val kind: LibraryKind,
) : Serializable

/**
 * [COLLECTION] = a Plex collection / Jellyfin box set (its titles are its children).
 * [CHANNEL] = a Live TV channel (Home's "On now" row): tuned to, never resumed or marked watched.
 */
enum class MediaType { MOVIE, SERIES, SEASON, EPISODE, COLLECTION, OTHER, CHANNEL }

/** Where a title stands on the user's request server (core/requests). */
enum class RequestState { NONE, REQUESTED, PROCESSING, PARTIAL, AVAILABLE, DECLINED, FAILED, BLOCKED }

/** Cross-server identifiers used to de-duplicate titles between Plex and Jellyfin. */
data class ExternalIds(
    val imdb: String? = null,
    val tmdb: String? = null,
    val tvdb: String? = null,
) : Serializable {
    val isEmpty: Boolean get() = imdb == null && tmdb == null && tvdb == null

    /** True when both items share at least one provider id. */
    fun matches(other: ExternalIds): Boolean =
        (imdb != null && imdb == other.imdb) ||
            (tmdb != null && tmdb == other.tmdb) ||
            (tvdb != null && tvdb == other.tvdb)

    companion object {
        private val IMDB = Regex("^tt\\d{5,}$")
        private val NUMERIC = Regex("^\\d+$")

        /** Normalised constructor: drops values that don't look like the provider's id format. */
        fun of(imdb: String?, tmdb: String?, tvdb: String?) = ExternalIds(
            imdb = imdb?.trim()?.lowercase()?.takeIf { IMDB.matches(it) },
            tmdb = tmdb?.trim()?.takeIf { NUMERIC.matches(it) },
            tvdb = tvdb?.trim()?.takeIf { NUMERIC.matches(it) },
        )
    }
}

/**
 * A server-relative image reference (Plex `thumb`/`art` key, or a Jellyfin
 * `/Items/{id}/Images/{type}` path + cache tag). Never contains a token — turn it into a
 * fetchable [ImageRequest] with `ArtworkUrls`.
 */
data class Artwork(
    val path: String,
    val tag: String? = null,
) : Serializable

/** A fetchable image: URL without credentials + the headers that carry them. */
data class ImageRequest(
    val url: String,
    val headers: Map<String, String>,
) {
    override fun toString() = "ImageRequest(url=$url, headers=${headers.keys})"
}

/** One playable file/version of a title (Plex Media / Jellyfin MediaSource), for chips + version picker. */
data class MediaVersion(
    val id: String? = null,
    /** "4K", "1080p", "720p", "SD"… */
    val resolution: String? = null,
    /** "HDR10", "HLG", "DV" — null for SDR / unknown. */
    val hdr: String? = null,
    /** "Atmos", "5.1", "7.1", "Stereo"… */
    val audio: String? = null,
    val videoCodec: String? = null,
    val container: String? = null,
    val sizeBytes: Long? = null,
    /** The file's own name as the server gives it (version title or file name); shown only through `PlayableFiles`. */
    val name: String? = null,
    /** Picture height and overall bitrate, for the quality caps. */
    val height: Int? = null,
    val bitrateKbps: Int? = null,
    /** This file's length (another cut of the title runs longer or shorter). */
    val durationMs: Long? = null,
    /** Jellyfin / Emby: another entry of the library, merged into this title by hand ("Merge versions"); deleting the title leaves it. */
    val linked: Boolean = false,
) : Serializable

enum class PersonKind { ACTOR, DIRECTOR, WRITER, PRODUCER, OTHER }

/**
 * Cast / crew. [photoUrl] is an absolute https URL that needs no token (Plex metadata
 * agents host people images on metadata-static.plex.tv); [photo] is a server-relative
 * image (Jellyfin person image — fetch via `ArtworkUrls`, token in a header).
 */
data class Person(
    val name: String,
    val role: String? = null,
    val kind: PersonKind = PersonKind.ACTOR,
    val photoUrl: String? = null,
    val photo: Artwork? = null,
    /**
     * The person's id on [server], as the API returns it: Jellyfin / Emby `People[].Id`,
     * Plex the `Role` / `Director` / `Writer` tag `id` (a library-wide tag id, usable as an
     * `actor=` / `director=` / `writer=` filter). Null if the server sent none.
     */
    val id: String? = null,
    val server: Server? = null,
) : Serializable

data class MediaItem(
    val server: Server,
    val id: String,
    val type: MediaType,
    val title: String,
    val year: Int? = null,
    val overview: String? = null,
    val ids: ExternalIds = ExternalIds(),
    /** Runtime in milliseconds, if known. */
    val durationMs: Long? = null,
    /** Saved resume position in milliseconds (0 = start). */
    val resumePositionMs: Long = 0L,
    val played: Boolean = false,
    /** Portrait poster (series poster for episodes). */
    val poster: Artwork? = null,
    /** Wide background art. */
    val backdrop: Artwork? = null,
    /** Episode still / own thumbnail (episodes only). */
    val still: Artwork? = null,
    /** Clear logo / title art (episodes and seasons: the series'), shown in place of the name. */
    val logo: Artwork? = null,
    val seriesTitle: String? = null,
    val seriesId: String? = null,
    val seasonNumber: Int? = null,
    val episodeNumber: Int? = null,
    /** A file holding several episodes: the last one's number (Jellyfin / Emby `IndexNumberEnd`). */
    val episodeNumberEnd: Int? = null,
    /** Season id (episodes only): Plex parentRatingKey / Jellyfin SeasonId. */
    val seasonId: String? = null,
    val genres: List<String> = emptyList(),
    /** "PG-13", "TV-MA"… */
    val contentRating: String? = null,
    /** ISO date "yyyy-MM-dd" of first release, if known. */
    val releaseDate: String? = null,
    /** When it was added to the library (epoch ms). */
    val addedAtMs: Long? = null,
    /** When the signed-in user last played it (epoch ms). */
    val lastPlayedAtMs: Long? = null,
    /** Library (Plex section / Jellyfin view) the item belongs to, when the server says. */
    val libraryId: String? = null,
    /** Files / versions (details responses carry the most info; listings at least resolution). */
    val versions: List<MediaVersion> = emptyList(),
    /** The file to play, when one of several was chosen (`PlayableFiles.expand`: it is then the first of [versions]). */
    val fileId: String? = null,
    /** How many files the server says the item has, when a listing gives only the number (Jellyfin / Emby `MediaSourceCount`). */
    val fileCount: Int = 0,
    /** Cast & crew (details responses only). */
    val people: List<Person> = emptyList(),
    /** Server-side id of a playable trailer, if the server has one (Plex primary extra). */
    val trailerId: String? = null,
    /** Jellyfin: the item has local trailers (fetch them via the client). */
    val hasLocalTrailer: Boolean = false,
    /** Jellyfin / Emby `RemoteTrailers` as YouTube ids, best first ([com.ribin.lumenplay.core.library.RemoteTrailer.ranked]); details only. */
    val remoteTrailerYoutubeIds: List<String> = emptyList(),
    /** Episodes left to watch (series / seasons), if known. */
    val unwatchedCount: Int? = null,
    /** Shows: at least one episode is watched, when the listing says ([com.ribin.lumenplay.core.library.LibraryFilters]). */
    val started: Boolean = false,
    /** Server sort title (Plex `titleSort`, Jellyfin `SortName`) when it differs from [title]. */
    val sortTitle: String? = null,
    /** Audience / community rating on a 0–10 scale, if known. */
    val rating: Double? = null,
    /** Collections: how many titles they hold, if known. */
    val childCount: Int? = null,
    /** Plex only: the agent GUID `plex://movie/…` / `plex://show/…` (maps a title to the plex.tv Watchlist). */
    val plexGuid: String? = null,
    /** Jellyfin / Emby `UserData.IsFavorite` as the server sent it (favorites live in `core/favorites`). */
    val favorite: Boolean = false,
    /** Titles from the request server only (core/requests): where a request for it stands. */
    val request: RequestState? = null,
) : Serializable {
    /** Watched fraction 0..1 (0 when unknown). */
    val progress: Float
        get() {
            val d = durationMs ?: return 0f
            if (d <= 0L) return 0f
            return (resumePositionMs.toDouble() / d).toFloat().coerceIn(0f, 1f)
        }

    /** The single best YouTube trailer (Details' Trailer button fallback), if any. */
    val remoteTrailerYoutubeId: String? get() = remoteTrailerYoutubeIds.firstOrNull()

    /** Stable cross-app key, e.g. "PLEX:<machineId>:1234". */
    val key: String get() = "${server.kind}:${server.id}:$id"
}

/** One page of a paged listing. */
data class Page<T>(
    val items: List<T>,
    val start: Int,
    val total: Int,
    /** Server rows this page covered: more than [items] when some were dropped (e.g. collections). */
    val scanned: Int = items.size,
) {
    val hasMore: Boolean get() = start + scanned < total
}

/**
 * Who is signed in on a server, for display. [avatar] is either an absolute https URL
 * (Plex account avatars live on plex.tv and need no token) or a server-relative [Artwork]
 * (Jellyfin user image — fetch it via `ArtworkUrls` so the token stays in a header).
 */
data class SignedInUser(
    val name: String,
    val avatarUrl: String? = null,
    val avatar: Artwork? = null,
) : Serializable

/**
 * Whether a server takes LumenPlay's progress and watched-state writes (progress reports,
 * scrobble / mark watched). Saved Plex, Jellyfin and Emby servers all do; Settings → Servers
 * "Sync progress & watched" turns the writes on or off. Playback itself only needs reads
 * (streaming is a GET). Match fixes (`identify`) are gated by the server's own admin rights,
 * not by this.
 */
data class ServerCapabilities(
    val canWrite: Boolean = false,
    /**
     * Settings → Servers "Use favorites" for this server (default on): off = favorites are
     * neither read from nor written to it (Plex: the plex.tv Watchlist).
     */
    val favorites: Boolean = true,
) {
    companion object {
        val READ_ONLY = ServerCapabilities(canWrite = false)
    }
}

/** A write was refused locally because syncing to that server is off. */
class WriteDisabledException(message: String) : IllegalStateException(message)
