package com.ribin.lumenplay.core.identify

import com.ribin.lumenplay.core.model.ExternalIds
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.Server

/*
 * Identify / Fix Match — the data that flows between the UI, the cross-server planner and the
 * per-server [MatchService]s. Pure Kotlin (no Android, no OkHttp) so the web port mirrors it
 * one to one (spec/cases/identify.json).
 */

/** What the user asked for on a title (movies and whole shows; seasons / episodes follow). */
enum class MatchAction {
    /** Re-match to a chosen candidate. */
    IDENTIFY,

    /** Re-download metadata + art for the current match. */
    REFRESH,

    /** Clear the match (the server forgets the title's provider ids). */
    UNMATCH,
}

/**
 * A search for candidates: free text (+ optional year), or provider ids (a pasted IMDb / TMDb /
 * TVDb id or link). With [ids] set the servers look the title up by id and [title] is unused.
 */
data class MatchQuery(
    val title: String? = null,
    val year: Int? = null,
    val ids: ExternalIds = ExternalIds(),
) {
    val byId: Boolean get() = !ids.isEmpty
    val isBlank: Boolean get() = !byId && title.isNullOrBlank()
}

/**
 * One match a server proposes for a title.
 *
 * [ref] is what that server needs back to apply it: the Plex `guid`, or Jellyfin's whole
 * RemoteSearchResult object (as JSON text — Jellyfin's Apply endpoint takes the object, not an
 * id). [ids] may be empty (Plex's own agent returns `plex://` guids without provider ids).
 * [posterUrl] is an absolute http(s) URL on the metadata provider (no server token needed).
 */
data class MatchCandidate(
    val server: Server,
    val name: String,
    val year: Int? = null,
    val overview: String? = null,
    val posterUrl: String? = null,
    val ids: ExternalIds = ExternalIds(),
    /** Who found it: "Plex", "TheMovieDb", "TheTVDB"… */
    val source: String,
    val ref: String,
)

/** Why a server was left out of an action (no request was sent to it). */
enum class SkipReason(val wire: String) {
    /** The signed-in user can't edit that server's library (not an admin / not the owner). */
    NOT_ALLOWED("not-allowed"),

    /** The chosen candidate has no IMDb / TMDb / TVDb id to find it on this server by. */
    NO_SHARED_ID("no-shared-id"),
}

/** One server's part of an action, decided before anything is sent. */
sealed interface PlanStep {
    /** That server's copy of the title. */
    val target: MediaItem

    /** Apply [candidate] (it came from this server's own search). */
    data class Apply(override val target: MediaItem, val candidate: MatchCandidate) : PlanStep

    /** Search this server by [ids] and apply the result whose ids agree (see [MatchPlanner.pick]). */
    data class Lookup(override val target: MediaItem, val ids: ExternalIds) : PlanStep

    data class Refresh(override val target: MediaItem) : PlanStep

    data class Unmatch(override val target: MediaItem) : PlanStep

    data class Skip(override val target: MediaItem, val reason: SkipReason) : PlanStep
}

/** How one server's part ended. [error] is user-facing text (null when [ok]). */
data class ServerResult(
    val server: Server,
    val ok: Boolean,
    val error: String? = null,
)

/**
 * The result of an action across servers: one [results] entry per server that has the title,
 * and the title's copies as the servers describe them now ([refreshed]; a server that failed
 * to answer is missing). Servers apply matches asynchronously, so a refreshed copy can still
 * show the old metadata for a few seconds.
 */
data class MatchOutcome(
    val action: MatchAction,
    val results: List<ServerResult>,
    val refreshed: List<MediaItem> = emptyList(),
) {
    val allOk: Boolean get() = results.isNotEmpty() && results.all { it.ok }
    val anyOk: Boolean get() = results.any { it.ok }

    /** "Plex ✓ · Jellyfin ✗" — the one-line result row. */
    val summary: String get() = MatchPlanner.summary(results)
}
