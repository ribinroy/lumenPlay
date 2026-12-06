package com.ribin.lumenplay.core.delete

import com.ribin.lumenplay.core.library.label
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.util.Js
import com.ribin.lumenplay.core.util.arr
import com.ribin.lumenplay.core.util.bool
import com.ribin.lumenplay.core.util.obj
import com.ribin.lumenplay.core.util.objects
import com.ribin.lumenplay.core.util.str
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import java.util.Locale

/**
 * The rules of Delete — pure and table-tested (spec/cases/delete.json; the web port replays the
 * same cases):
 *
 * - [access]: what a server lets the user delete — admins only, and only where deletion is on
 *   (Jellyfin / Emby: `Policy.EnableContentDeletion`, or the library folders in
 *   `EnableContentDeletionFromFolders`; Plex: the server setting `allowMediaDeletion`).
 * - [reasonFor]: whether one copy may go (its library folder against [DeleteAccess.Folders]).
 * - [plan]: only the copies the user ticked, nothing pre-ticked, never a non-deletable one.
 * - [label] / [total] / [name]: the texts of the pick-servers and confirm sheets.
 */
object DeletePlanner {

    /** What can be deleted: movies, whole shows, seasons and episodes. */
    fun deletable(type: MediaType): Boolean =
        type == MediaType.MOVIE || type == MediaType.SERIES || type == MediaType.SEASON || type == MediaType.EPISODE

    /**
     * A server's answer → access. Non-admins never delete. Jellyfin / Emby: [deletion] =
     * `EnableContentDeletion` (everywhere), else [folders] (`EnableContentDeletionFromFolders`).
     * Plex: [deletion] = the server's `allowMediaDeletion` ([folders] unused).
     */
    fun access(kind: ServerKind, admin: Boolean, deletion: Boolean, folders: Collection<String> = emptyList()): DeleteAccess = when {
        !admin -> DeleteAccess.Denied(DeleteReason.NOT_ADMIN)
        deletion -> DeleteAccess.Everywhere
        kind.jellyfinApi && folders.isNotEmpty() -> DeleteAccess.Folders(folders.map(::folderId).toSet())
        else -> DeleteAccess.Denied(DeleteReason.DELETION_OFF)
    }

    /**
     * Why a copy may NOT be deleted under [access] (null = it may). [libraryIds] are the copy's
     * ancestor / library ids (Jellyfin: `/Items/{id}/Ancestors`); unknown (null) under
     * [DeleteAccess.Folders] counts as not allowed — never delete on a guess.
     */
    fun reasonFor(access: DeleteAccess, libraryIds: Collection<String>?): DeleteReason? = when (access) {
        DeleteAccess.Everywhere -> null
        is DeleteAccess.Denied -> access.reason
        is DeleteAccess.Folders -> if (libraryIds?.any { folderId(it) in access.ids } == true) null else DeleteReason.FOLDER
    }

    /**
     * The menus' quick check (synchronous, before the copies are resolved): may Delete be offered
     * for a copy on a server with [access]? A folder-limited user gets the entry when the copy's
     * library isn't known yet; the pick sheet then checks it properly.
     */
    fun mayOffer(access: DeleteAccess?, libraryId: String?): Boolean = when (access) {
        null, is DeleteAccess.Denied -> false
        DeleteAccess.Everywhere -> true
        is DeleteAccess.Folders -> libraryId == null || folderId(libraryId) in access.ids
    }

    /** Jellyfin writes the same GUID with or without dashes, in either case: compare it bare. */
    fun folderId(id: String): String = id.replace("-", "").lowercase(Locale.ROOT)

    /** The ticked copies ([ticked] = item keys) in sheet order: delete the deletable ones, skip the rest. */
    fun plan(copies: List<DeleteCopy>, ticked: Set<String>): List<DeleteStep> =
        copies.filter { it.item.key in ticked }.map { c ->
            c.reason?.let { DeleteStep.Skip(c.item, it) } ?: DeleteStep.Delete(c.item)
        }

    /** "Plex ✓ · Jellyfin ✗" (copies in result order). */
    fun summary(results: List<DeleteResult>): String =
        results.joinToString(" · ") { "${it.server.kind.label()} ${if (it.ok) "✓" else "✗"}" }

    /** A copy's row in the pick-servers sheet: "Plex · 4K HDR10 · MKV · 38.4 GB", "Jellyfin · Season 2". */
    fun label(item: MediaItem): String {
        val v = item.versions.firstOrNull()
        val video = listOfNotNull(v?.resolution, v?.hdr).joinToString(" ").ifBlank { null }
        val container = v?.container?.uppercase(Locale.ROOT)?.ifBlank { null }
        val what = if (video == null && container == null) scope(item) else null
        return listOfNotNull(item.server.kind.label(), what, video, container, size(sizeOf(item))).joinToString(" · ")
    }

    /** What is deleted, by level: "Whole show", "Season 2", "S2 · E5", "Movie". */
    fun scope(item: MediaItem): String = when (item.type) {
        MediaType.SERIES -> "Whole show"
        MediaType.SEASON -> item.seasonNumber?.let { if (it == 0) "Specials" else "Season $it" } ?: "Season"
        MediaType.EPISODE -> listOfNotNull(item.seasonNumber?.let { "S$it" }, item.episodeNumber?.let { "E$it" }).joinToString(" · ").ifBlank { "Episode" }
        else -> "Movie"
    }

    /** The title in the confirm sheet: "Dune", "Dark (whole show)", "Dark · Season 2", "Dark · S2 · E5 · Lost". */
    fun name(item: MediaItem): String = when (item.type) {
        MediaType.SERIES -> "${item.title} (whole show)"
        MediaType.SEASON -> "${item.seriesTitle ?: item.title} · ${scope(item)}"
        MediaType.EPISODE -> listOfNotNull(item.seriesTitle, scope(item), item.title.ifBlank { null }).joinToString(" · ")
        else -> item.title
    }

    /** The files' size on disk (every version's file; Plex deletes them all), null when unknown. */
    fun sizeOf(item: MediaItem): Long? =
        item.versions.mapNotNull { it.sizeBytes }.takeIf { it.isNotEmpty() }?.sum()

    /** The ticked copies' total: "46.0 GB"; "at least 38.4 GB" when some sizes are unknown; null when none is known. */
    fun total(items: List<MediaItem>): String? {
        val sizes = items.map(::sizeOf)
        val known = sizes.filterNotNull()
        if (known.isEmpty()) return null
        val text = size(known.sum())
        return if (known.size == sizes.size) text else "at least $text"
    }

    /** "58.2 GB" / "740 MB" (Format.size; the web's formatSize). */
    fun size(bytes: Long?): String? {
        val b = bytes?.takeIf { it > 0 } ?: return null
        val gb = b / 1_000_000_000.0
        return if (gb >= 1) String.format(Locale.US, "%.1f GB", gb) else "${b / 1_000_000} MB"
    }

    /** The user-facing reason a copy can't be deleted. */
    fun message(reason: DeleteReason, kind: ServerKind): String {
        val label = kind.label()
        return when (reason) {
            DeleteReason.NOT_ADMIN -> if (kind.jellyfinApi) "Your $label user isn't an administrator." else "Only the Plex server's owner can delete."
            DeleteReason.DELETION_OFF -> if (kind.jellyfinApi) "Deleting is turned off for your $label user." else "“Allow media deletion” is off in Plex's settings."
            DeleteReason.FOLDER -> "Your $label user can't delete from this library."
            DeleteReason.UNREACHABLE -> "Couldn't reach $label."
            DeleteReason.SIGNED_OUT -> "Not signed in to $label."
        }
    }

    // ── server answers ───────────────────────────────────────────────────────────────────

    /** Plex `GET /:/prefs` → is the server's "Allow media deletion" (`allowMediaDeletion`) on? */
    fun plexAllowsDeletion(prefsJson: String): Boolean {
        val setting = Js.parseObject(prefsJson).obj("MediaContainer")?.arr("Setting")?.objects()
            ?.firstOrNull { it.str("id") == "allowMediaDeletion" } ?: return false
        val v = setting["value"] as? JsonPrimitive ?: return false
        return v.booleanOrNull ?: (v.contentOrNull == "1" || v.contentOrNull.equals("true", ignoreCase = true))
    }

    /** Jellyfin / Emby `GET /Users/{uid}` → the user's delete access (from its `Policy`). */
    fun jellyfinAccess(kind: ServerKind, userJson: String): DeleteAccess {
        val p = Js.parseObject(userJson).obj("Policy")
        val folders = p?.arr("EnableContentDeletionFromFolders").orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.ifBlank { null } }
        return access(kind, p?.bool("IsAdministrator") == true, p?.bool("EnableContentDeletion") == true, folders)
    }
}
