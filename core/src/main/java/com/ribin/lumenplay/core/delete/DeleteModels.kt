package com.ribin.lumenplay.core.delete

import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.Server

/*
 * Delete media from a server's disk — the data that flows between the UI, the pure
 * [DeletePlanner] and the per-server [DeleteService]s. Pure Kotlin (no Android, no OkHttp) so
 * the web port mirrors it one to one (spec/cases/delete.json).
 */

/** Why a copy can't be deleted (no request is ever sent for it). */
enum class DeleteReason(val wire: String) {
    /** Jellyfin / Emby: not an administrator. Plex: not the server's owner / admin token. */
    NOT_ADMIN("not-admin"),

    /** Jellyfin / Emby: the user's policy allows no deletion. Plex: "Allow media deletion" is off. */
    DELETION_OFF("deletion-off"),

    /** Jellyfin / Emby: the user may delete only from other libraries (EnableContentDeletionFromFolders). */
    FOLDER("folder"),

    /** The server didn't answer the permission check (asked again next time). */
    UNREACHABLE("unreachable"),

    /** The entry itself couldn't be read just now, so which files would go isn't known. */
    UNREAD("unread"),

    /** Not signed in to that server any more. */
    SIGNED_OUT("signed-out"),
}

/**
 * What the signed-in user may delete on one server (asked once per session, see
 * [DeleteService.access]): everything, only items under some library folders (Jellyfin /
 * Emby `EnableContentDeletionFromFolders`), or nothing.
 */
sealed interface DeleteAccess {
    data object Everywhere : DeleteAccess

    /** Only items whose library folder (an ancestor id) is in [ids]. */
    data class Folders(val ids: Set<String>) : DeleteAccess

    data class Denied(val reason: DeleteReason) : DeleteAccess
}

/** One server's copy of what is being deleted; [reason] null = this copy may be deleted. */
data class DeleteCopy(val item: MediaItem, val reason: DeleteReason? = null) {
    val deletable: Boolean get() = reason == null
}

/** One ticked copy's part of a delete, decided before anything is sent. */
sealed interface DeleteStep {
    val target: MediaItem

    data class Delete(override val target: MediaItem) : DeleteStep

    /** Ticked but not deletable (the UI greys these out, so this is a safety net). */
    data class Skip(override val target: MediaItem, val reason: DeleteReason) : DeleteStep
}

/** How one copy's delete ended. [error] is user-facing text (null when [ok]). */
data class DeleteResult(val item: MediaItem, val ok: Boolean, val error: String? = null) {
    val server: Server get() = item.server
}

/** Every ticked copy's result; [deleted] = the copies that are gone now. */
data class DeleteOutcome(val results: List<DeleteResult>) {
    val allOk: Boolean get() = results.isNotEmpty() && results.all { it.ok }
    val anyOk: Boolean get() = results.any { it.ok }
    val deleted: List<MediaItem> get() = results.filter { it.ok }.map { it.item }

    /** "Plex ✓ · Jellyfin ✗" — the one-line result row. */
    val summary: String get() = DeletePlanner.summary(results)
}
