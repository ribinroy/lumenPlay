package com.ribin.lumenplay.core.requests

import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.RequestState
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind

/*
 * Requests: titles the user doesn't own, asked for through a Seerr / Jellyseerr / Overseerr server
 * they run at home (one API, `/api/v1`). Such a title is a normal MediaItem on the pseudo server
 * [Requests.SERVER] (as Watchlist titles are), so the cards and rows draw it like any other.
 */
object Requests {
    /** Pseudo server of titles that come from the request server (its kind is never shown). */
    val SERVER = Server(ServerKind.JELLYFIN, "requests", "Requests")

    /** A request title's item id: "movie:603" / "tv:1399" (the TMDb id). */
    fun itemId(type: MediaType, tmdbId: Int): String = "${if (type == MediaType.SERIES) "tv" else "movie"}:$tmdbId"

    /** The (type, TMDb id) of a request title; null for any other item. */
    fun refOf(item: MediaItem): RequestRef? =
        if (item.server.id == SERVER.id) RequestRef.parse(item.id) else null
}

/** True for a title that comes from the request server. */
val MediaItem.fromRequests: Boolean get() = server.id == Requests.SERVER.id

data class RequestRef(val type: MediaType, val tmdbId: Int) {
    val isTv: Boolean get() = type == MediaType.SERIES
    /** The API's name of [type]. */
    val apiType: String get() = if (isTv) "tv" else "movie"
    val id: String get() = Requests.itemId(type, tmdbId)

    companion object {
        fun parse(id: String): RequestRef? {
            val n = id.substringAfter(':', "").toIntOrNull()?.takeIf { it > 0 } ?: return null
            return when (id.substringBefore(':')) {
                "movie" -> RequestRef(MediaType.MOVIE, n)
                "tv" -> RequestRef(MediaType.SERIES, n)
                else -> null
            }
        }
    }
}

/** Which media server's accounts the request server signs people in with. */
enum class RequestMediaServer { PLEX, JELLYFIN, EMBY, NONE }

/** What a request server says about itself before anyone signs in. */
data class RequestServerInfo(
    val url: String,
    val name: String,
    val version: String,
    val mediaServer: RequestMediaServer,
    /** The media server's own name, when it says. */
    val mediaServerName: String? = null,
    /** Sign-in with a Plex / Jellyfin / Emby account is on. */
    val mediaLogin: Boolean = true,
    /** Sign-in with an email and password of the request server is on. */
    val localLogin: Boolean = true,
    val movies4k: Boolean = false,
    val series4k: Boolean = false,
    /** Single seasons may be requested (else only everything missing at once). */
    val partialRequests: Boolean = true,
    val specials: Boolean = false,
    /** Seerr / Jellyseerr; false = Overseerr (its status 6 means "deleted", not "blocked"). */
    val seerr: Boolean = true,
)

/** How LumenPlay proves who it is. Never logged: see [toString]. */
sealed interface RequestAuth {
    /** A signed-in session's cookie value (connect.sid). */
    data class Session(val cookie: String) : RequestAuth { override fun toString() = "Session(***)" }

    /** The server's API key (admin rights), with requests made as [userId]. */
    data class ApiKey(val key: String) : RequestAuth { override fun toString() = "ApiKey(***)" }
}

data class RequestUser(val id: Int, val name: String, val permissions: Long)

/** A connected request server: where it is, who we are there. Stored encrypted ([RequestStore]). */
data class RequestConnection(val info: RequestServerInfo, val user: RequestUser, val auth: RequestAuth) {
    val viaApiKey: Boolean get() = auth is RequestAuth.ApiKey
}

/** One season of a show the request server knows. */
data class RequestSeason(
    val number: Int,
    val name: String,
    val episodes: Int,
    val year: Int? = null,
    val state: RequestState = RequestState.NONE,
    val state4k: RequestState = RequestState.NONE,
) {
    fun stateOf(is4k: Boolean): RequestState = if (is4k) state4k else state
}

/** One request as the server lists it. [status] = MediaRequestStatus (1 pending … 5 completed). */
data class RequestEntry(
    val id: Int,
    val status: Int,
    val is4k: Boolean = false,
    val userId: Int? = null,
    val seasons: List<Int> = emptyList(),
)

/** A title's page: the item (cast, ids, overview…) and what can be asked for. */
data class RequestTitle(
    val item: MediaItem,
    val ref: RequestRef,
    val state: RequestState,
    val state4k: RequestState = RequestState.NONE,
    val seasons: List<RequestSeason> = emptyList(),
    val requests: List<RequestEntry> = emptyList(),
) {
    fun stateOf(is4k: Boolean): RequestState = if (is4k) state4k else state
}

/** One of the user's own requests, with its title. */
data class MyRequest(
    val id: Int,
    val item: MediaItem,
    val state: RequestState,
    val is4k: Boolean,
    val seasons: List<Int>,
    val cancellable: Boolean,
)

/** What is left of the user's request allowance for one type; [limit] 0 / null = no limit. */
data class RequestQuota(val limit: Int? = null, val days: Int? = null, val remaining: Int? = null, val restricted: Boolean = false)

data class RequestQuotas(val movies: RequestQuota = RequestQuota(), val series: RequestQuota = RequestQuota())
