package com.ribin.lumenplay.core.identify

import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.net.runSuspendCatching
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/**
 * Runs Identify / Refresh / Unmatch on every server that has a title, in one go
 * ([MatchPlanner] decides, this executes). Servers run in parallel and independently: one
 * failing never stops the others, and each ends as one [ServerResult]. After a change the
 * server's cached metadata is dropped and the title re-read, so Home / Details can re-merge.
 *
 * [services] gives the [MatchService] of a server (null = not signed in any more).
 */
class CrossServerMatch(private val services: (Server) -> MatchService?) {

    /** Which of [servers] let the user change matches, asked in parallel. */
    suspend fun editable(servers: Collection<Server>): Set<Server> = coroutineScope {
        servers.distinct().map { s -> async { s.takeIf { services(it)?.canEdit() == true } } }.awaitAll().filterNotNull().toSet()
    }

    /** Candidates from the [MatchPlanner.lead] server for [query] (failure when none may edit). */
    suspend fun search(targets: List<MediaItem>, editable: Set<Server>, query: MatchQuery): Result<List<MatchCandidate>> {
        val lead = MatchPlanner.lead(targets, editable::contains) ?: return Result.failure(IllegalStateException("No server allows changing matches."))
        val service = services(lead.server) ?: return Result.failure(IllegalStateException("Not signed in to ${lead.server.name}."))
        return service.search(lead, query)
    }

    /** [action] on every target ([chosen] for [MatchAction.IDENTIFY]); never throws. */
    suspend fun run(action: MatchAction, targets: List<MediaItem>, editable: Set<Server>, chosen: MatchCandidate? = null): MatchOutcome {
        val steps = MatchPlanner.plan(action, targets, editable::contains, chosen)
        val done = coroutineScope { steps.map { async { execute(it) } }.awaitAll() }
        return MatchOutcome(action, done.map { it.first }, done.mapNotNull { it.second })
    }

    /** One step → its result + the re-read copy (after a change that went through). */
    private suspend fun execute(step: PlanStep): Pair<ServerResult, MediaItem?> {
        val server = step.target.server
        if (step is PlanStep.Skip) return ServerResult(server, false, MatchPlanner.message(step.reason, server)) to null
        val service = services(server) ?: return ServerResult(server, false, "Not signed in to ${server.name}.") to null
        val r = when (step) {
            is PlanStep.Apply -> service.apply(step.target, step.candidate)
            is PlanStep.Lookup -> runSuspendCatching {
                val found = service.search(step.target, MatchQuery(ids = step.ids)).getOrThrow()
                val pick = MatchPlanner.pick(step.ids, found) ?: throw MatchNotFoundException(server)
                service.apply(step.target, pick).getOrThrow()
            }
            is PlanStep.Refresh -> service.refresh(step.target)
            is PlanStep.Unmatch -> service.unmatch(step.target)
            is PlanStep.Skip -> error("handled above")
        }
        val error = r.exceptionOrNull() ?: run {
            service.invalidate(step.target)
            return ServerResult(server, true) to service.reload(step.target).getOrNull()
        }
        return ServerResult(server, false, MatchErrors.message(error, server)) to null
    }
}
