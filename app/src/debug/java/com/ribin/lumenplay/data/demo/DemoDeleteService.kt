package com.ribin.lumenplay.data.demo

import com.ribin.lumenplay.core.delete.DeleteAccess
import com.ribin.lumenplay.core.delete.DeleteService
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import kotlinx.coroutines.delay

/**
 * Debug demo mode: Delete against a fake server, for screenshots of the whole flow. Nothing is
 * sent anywhere and nothing on any disk changes: a "deleted" copy is only hidden in memory
 * (MediaDeletes' session list) until the app is force-stopped. The demo Plex server allows
 * deleting everywhere; the demo Jellyfin user only from its Films library, so a show's
 * Jellyfin copy shows greyed with its reason.
 */
internal class DemoDeleteService(override val server: Server) : DeleteService {

    override suspend fun access(): DeleteAccess =
        if (server.kind == ServerKind.PLEX) DeleteAccess.Everywhere else DeleteAccess.Folders(setOf(FILMS))

    override suspend fun libraryIds(item: MediaItem): Result<List<String>> =
        Result.success(listOf(item.libraryId ?: if (item.type == MediaType.MOVIE) FILMS else "js"))

    override suspend fun delete(item: MediaItem): Result<Unit> { delay(DELETE_MS); return Result.success(Unit) }

    private companion object {
        const val FILMS = "jm"
        const val DELETE_MS = 900L
    }
}
