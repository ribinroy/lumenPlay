package com.ribin.lumenplay.core.delete

import com.ribin.lumenplay.core.library.label
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.net.HttpStatusException
import java.io.IOException

/**
 * Delete on ONE server ([PlexDeleteService], [JellyfinDeleteService] — the latter also serves
 * Emby). Every call is a separate request; failures are [Result] failures, never thrown.
 */
interface DeleteService {
    val server: Server

    /**
     * What the signed-in user may delete here. Asked once and remembered; a server that doesn't
     * answer gives [DeleteReason.UNREACHABLE] without remembering it.
     */
    suspend fun access(): DeleteAccess

    /** [item]'s library folder ids (Jellyfin / Emby: its ancestors), for [DeleteAccess.Folders]. */
    suspend fun libraryIds(item: MediaItem): Result<List<String>>

    /** Delete [item] — a movie, show, season or episode — and its files on the server's disk. */
    suspend fun delete(item: MediaItem): Result<Unit>

    /** Drop anything cached about [item] after it was deleted. */
    fun invalidate(item: MediaItem) {}
}

/** User-facing text for a failed delete. */
object DeleteErrors {
    fun message(t: Throwable, server: Server): String {
        val label = server.kind.label()
        return when (t) {
            is HttpStatusException -> when (t.code) {
                401, 403 -> "Not allowed: $label refused to delete it."
                404 -> "$label doesn't have it any more."
                else -> "$label answered with an error (HTTP ${t.code})."
            }
            is IOException -> "Couldn't reach $label."
            else -> "$label: something went wrong."
        }
    }
}

/**
 * [DeleteService.access] asked once per session: the server's answer — including a 401 / 403
 * refusal (not an admin) — is remembered; any other failure answers [DeleteReason.UNREACHABLE]
 * and is asked again next time.
 */
internal class CachedAccess(private val probe: suspend () -> Result<DeleteAccess>) {
    @Volatile private var known: DeleteAccess? = null

    suspend fun get(): DeleteAccess {
        known?.let { return it }
        val r = probe()
        val refused = (r.exceptionOrNull() as? HttpStatusException)?.takeIf { it.code == 401 || it.code == 403 }
        val answer = r.getOrNull() ?: refused?.let { DeleteAccess.Denied(DeleteReason.NOT_ADMIN) }
        return answer?.also { known = it } ?: DeleteAccess.Denied(DeleteReason.UNREACHABLE)
    }
}
