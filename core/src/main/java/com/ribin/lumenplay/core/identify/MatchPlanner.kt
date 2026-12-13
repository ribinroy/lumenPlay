package com.ribin.lumenplay.core.identify

import com.ribin.lumenplay.core.library.TitleIdentity
import com.ribin.lumenplay.core.library.label
import com.ribin.lumenplay.core.model.ExternalIds
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Server

/**
 * The cross-server rules of Identify / Refresh / Unmatch — pure and table-tested
 * (spec/cases/identify.json; the web port replays the same cases):
 *
 * - [targets]: what to act on — one movie / show per server. An episode or season card acts
 *   on its show (seasons and episodes follow the show's match).
 * - [lead]: whose search fills the candidate list — a Jellyfin / Emby copy when there is one
 *   (its candidates carry IMDb / TMDb ids, which map the choice onto the other servers; Plex's
 *   own agent answers with bare `plex://` guids).
 * - [plan]: the same action on every server that has the title. The chosen candidate goes to
 *   its own server as is; every other server looks it up by the candidate's provider ids.
 * - [pick]: which of a server's id-lookup results is the chosen title.
 */
object MatchPlanner {

    /** Only these can be identified (a season / episode follows its show). */
    fun identifiable(type: MediaType): Boolean = type == MediaType.MOVIE || type == MediaType.SERIES

    /**
     * One target per server from a merged title's [versions] (first copy per server wins):
     * movies / shows as they are; an episode or season with a known show id → that show
     * (title from `seriesTitle`); anything else is left out.
     */
    fun targets(versions: List<MediaItem>): List<MediaItem> =
        versions.mapNotNull(::targetOf).distinctBy { it.server }

    private fun targetOf(item: MediaItem): MediaItem? = when (item.type) {
        MediaType.MOVIE, MediaType.SERIES -> item
        MediaType.EPISODE, MediaType.SEASON -> item.seriesId?.let { sid ->
            MediaItem(item.server, sid, MediaType.SERIES, item.seriesTitle ?: item.title)
        }
        else -> null
    }

    /** The target whose server searches: the first editable Jellyfin / Emby copy, else the first editable one. */
    fun lead(targets: List<MediaItem>, editable: (Server) -> Boolean): MediaItem? {
        val ok = targets.filter { editable(it.server) }
        return ok.firstOrNull { it.server.kind.jellyfinApi } ?: ok.firstOrNull()
    }

    /**
     * Per-server steps for [action] on [targets]. A server the user can't edit is skipped
     * ([SkipReason.NOT_ALLOWED]). For [MatchAction.IDENTIFY] [chosen] is required: its own
     * server applies it; any other server looks up its ids, or is skipped
     * ([SkipReason.NO_SHARED_ID]) when it has none.
     */
    fun plan(action: MatchAction, targets: List<MediaItem>, editable: (Server) -> Boolean, chosen: MatchCandidate? = null): List<PlanStep> {
        require(action != MatchAction.IDENTIFY || chosen != null) { "identify needs a chosen candidate" }
        return targets.map { t ->
            when {
                !editable(t.server) -> PlanStep.Skip(t, SkipReason.NOT_ALLOWED)
                action == MatchAction.REFRESH -> PlanStep.Refresh(t)
                action == MatchAction.UNMATCH -> PlanStep.Unmatch(t)
                chosen!!.server == t.server -> PlanStep.Apply(t, chosen)
                chosen.ids.isEmpty -> PlanStep.Skip(t, SkipReason.NO_SHARED_ID)
                else -> PlanStep.Lookup(t, chosen.ids)
            }
        }
    }

    /**
     * The result of an id lookup that is [wanted]: the first candidate sharing an id with it;
     * failing that, the first candidate that carries no ids at all (Plex's agent resolves the
     * id itself but answers without ids, so its top hit is trusted). A candidate whose ids
     * differ is never picked — better a clear failure than the wrong film.
     */
    fun pick(wanted: ExternalIds, candidates: List<MatchCandidate>): MatchCandidate? =
        candidates.firstOrNull { TitleIdentity.idVerdict(it.ids, wanted) == TitleIdentity.IdVerdict.MATCH } ?: candidates.firstOrNull { it.ids.isEmpty }

    /** "Plex ✓ · Jellyfin ✗" (servers in result order). */
    fun summary(results: List<ServerResult>): String =
        results.joinToString(" · ") { "${it.server.kind.label()} ${if (it.ok) "✓" else "✗"}" }

    /** The user-facing reason for a skipped server. */
    fun message(reason: SkipReason, server: Server): String = when (reason) {
        SkipReason.NOT_ALLOWED -> if (server.kind.jellyfinApi) "Your ${server.kind.label()} user isn't an administrator."
        else "Only the Plex server's owner can change matches."
        SkipReason.NO_SHARED_ID -> "No IMDb or TMDb id to find it on ${server.kind.label()}."
    }
}
