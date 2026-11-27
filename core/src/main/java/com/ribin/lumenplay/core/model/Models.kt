package com.ribin.lumenplay.core.model

/**
 * Common, backend-neutral domain model. Pure Kotlin (no Android, no UI) so it can move to a
 * Kotlin Multiplatform module later. Nothing here ever holds a server token except the
 * [ServerSession]s, which are built from secure storage at runtime and never persisted as-is.
 */

enum class ServerKind { PLEX, JELLYFIN }

/** A configured media server. [id] = Plex machineIdentifier / Jellyfin server Id. */
data class Server(
    val kind: ServerKind,
    val id: String,
    val name: String,
)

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
)

enum class MediaType { MOVIE, SERIES, SEASON, EPISODE, OTHER }

/** Cross-server identifiers used to de-duplicate titles between Plex and Jellyfin. */
data class ExternalIds(
    val imdb: String? = null,
    val tmdb: String? = null,
    val tvdb: String? = null,
) {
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
)

/** A fetchable image: URL without credentials + the headers that carry them. */
data class ImageRequest(
    val url: String,
    val headers: Map<String, String>,
) {
    override fun toString() = "ImageRequest(url=$url, headers=${headers.keys})"
}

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
    val seriesTitle: String? = null,
    val seriesId: String? = null,
    val seasonNumber: Int? = null,
    val episodeNumber: Int? = null,
) {
    /** Watched fraction 0..1 (0 when unknown). */
    val progress: Float
        get() {
            val d = durationMs ?: return 0f
            if (d <= 0L) return 0f
            return (resumePositionMs.toDouble() / d).toFloat().coerceIn(0f, 1f)
        }

    /** Stable cross-app key, e.g. "PLEX:<machineId>:1234". */
    val key: String get() = "${server.kind}:${server.id}:$id"
}

/** One page of a paged listing. */
data class Page<T>(
    val items: List<T>,
    val start: Int,
    val total: Int,
) {
    val hasMore: Boolean get() = start + items.size < total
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
)

/**
 * What LumenPlay may do on a server. Writes (progress reports, scrobble / mark watched) are
 * OFF unless explicitly enabled — the user's Plex access is read-only. Playback itself only
 * needs reads (streaming is a GET).
 */
data class ServerCapabilities(
    val canWrite: Boolean = false,
) {
    companion object {
        val READ_ONLY = ServerCapabilities(canWrite = false)
    }
}

/** A write was refused locally because the server is configured read-only. */
class WriteDisabledException(message: String) : IllegalStateException(message)
