package com.ribin.lumenplay.core.identify

import com.ribin.lumenplay.core.library.label
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.net.HttpStatusException
import java.io.IOException

/**
 * Identify / Fix Match on ONE server ([PlexMatchService], [JellyfinMatchService] — the latter
 * also serves Emby). Targets are movies or shows of [server] (see [MatchPlanner.targets]).
 * Every call is a separate request; failures are [Result] failures, never thrown.
 */
interface MatchService {
    val server: Server

    /**
     * Whether the signed-in user may change this server's matches (Jellyfin / Emby: an
     * administrator; Plex: the server owner / admin token). Asked once and remembered; a
     * network failure answers false without remembering it.
     */
    suspend fun canEdit(): Boolean

    /** Candidates for [target] (by title + year, or by provider ids). */
    suspend fun search(target: MediaItem, query: MatchQuery): Result<List<MatchCandidate>>

    /** Re-match [target] to [candidate] (one of this server's own [search] results). */
    suspend fun apply(target: MediaItem, candidate: MatchCandidate): Result<Unit>

    /** Re-download [target]'s metadata and art, keeping its match. */
    suspend fun refresh(target: MediaItem): Result<Unit>

    /** Clear [target]'s match. */
    suspend fun unmatch(target: MediaItem): Result<Unit>

    /** Drop any cached metadata of [target] (after a change), so the next read is fresh. */
    fun invalidate(target: MediaItem) {}

    /** [target] as the server describes it now. */
    suspend fun reload(target: MediaItem): Result<MediaItem>
}

/** An id lookup on a server found nothing that is the chosen title. */
class MatchNotFoundException(server: Server) :
    IllegalStateException("${server.kind.label()} couldn't find this title by its id.")

/** User-facing text for a failed server call. */
object MatchErrors {
    fun message(t: Throwable, server: Server): String = when (t) {
        is MatchNotFoundException -> t.message.orEmpty()
        is HttpStatusException -> when (t.code) {
            401, 403 -> MatchPlanner.message(SkipReason.NOT_ALLOWED, server)
            404 -> "${server.kind.label()} doesn't have this title any more."
            else -> "${server.kind.label()} answered with an error (HTTP ${t.code})."
        }
        is IOException -> "Couldn't reach ${server.kind.label()}."
        else -> "${server.kind.label()}: something went wrong."
    }
}
