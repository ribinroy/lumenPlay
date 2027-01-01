package com.ribin.lumenplay.core.delete

import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.Server
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/**
 * Delete across servers ([DeletePlanner] decides, this asks and executes). Servers run in
 * parallel and independently: one failing never stops the others, and each ticked copy ends as
 * one [DeleteResult]. [services] gives the [DeleteService] of a server (null = not signed in).
 */
class CrossServerDelete(private val services: (Server) -> DeleteService?) {

    /** Each server's [DeleteAccess], asked in parallel (the menus decide from these). */
    suspend fun access(servers: Collection<Server>): Map<Server, DeleteAccess> = coroutineScope {
        servers.distinct().map { s -> async { s to (services(s)?.access() ?: DeleteAccess.Denied(DeleteReason.SIGNED_OUT)) } }
            .awaitAll().toMap()
    }

    /** [found] with each one's verdict (library folders read only where the access depends on them); what it already says stays. */
    suspend fun check(found: List<DeleteCopy>): List<DeleteCopy> = coroutineScope {
        val access = access(found.map { it.item.server })
        found.map { copy ->
            val c = copy.item
            async {
                val a = access.getValue(c.server)
                val folders = if (a is DeleteAccess.Folders) services(c.server)?.libraryIds(c)?.getOrNull() else null
                DeleteCopy(c, DeletePlanner.reasonFor(a, folders) ?: copy.reason)
            }
        }.awaitAll()
    }

    /** Delete the [ticked] (item keys) deletable [copies]; never throws. */
    suspend fun run(copies: List<DeleteCopy>, ticked: Set<String>): DeleteOutcome {
        val steps = DeletePlanner.plan(copies, ticked)
        return DeleteOutcome(coroutineScope { steps.map { async { execute(it) } }.awaitAll() })
    }

    private suspend fun execute(step: DeleteStep): DeleteResult {
        val item = step.target
        if (step is DeleteStep.Skip) return DeleteResult(item, false, DeletePlanner.message(step.reason, item.server.kind))
        val service = services(item.server)
            ?: return DeleteResult(item, false, DeletePlanner.message(DeleteReason.SIGNED_OUT, item.server.kind))
        val r = service.delete(item)
        r.exceptionOrNull()?.let { return DeleteResult(item, false, DeleteErrors.message(it, item.server)) }
        service.invalidate(item)
        return DeleteResult(item, true)
    }
}
