package com.ribin.lumenplay.ui.delete

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.ribin.lumenplay.LumenPlayApp
import com.ribin.lumenplay.core.delete.DeleteAccess
import com.ribin.lumenplay.core.delete.DeleteCopy
import com.ribin.lumenplay.core.delete.DeleteOutcome
import com.ribin.lumenplay.core.delete.DeletePlanner
import com.ribin.lumenplay.core.library.MergedTitle
import com.ribin.lumenplay.core.library.label
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.playback.PlayableFiles
import com.ribin.lumenplay.data.MediaDeletes
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * The Delete flow of one screen (TV and phone draw it differently, the steps are the same):
 * every server's copy is resolved first → pick servers (checkboxes, NONE ticked; copies that
 * can't be deleted greyed with the reason) → confirm (title, servers, total size, "can't be
 * undone"; Cancel focused; Delete must be HELD ~2 s) → working → per-server result. The delete
 * runs in [MediaDeletes]' own scope, so a confirmed delete completes even if the screen goes.
 */
@Stable
class DeleteState internal constructor(private val deletes: MediaDeletes, access: State<Map<String, DeleteAccess>>) {

    sealed interface Step {
        /** What is deleted, at its level (movie, show, season, episode). */
        val target: MediaItem

        data class Resolving(override val target: MediaItem) : Step

        data class Pick(override val target: MediaItem, val copies: List<DeleteCopy>, val ticked: Set<String> = emptySet()) : Step {
            val anyDeletable: Boolean get() = copies.any { it.deletable }
            val chosen: List<DeleteCopy> get() = copies.filter { it.item.key in ticked && it.deletable }
        }

        data class Confirm(override val target: MediaItem, val copies: List<DeleteCopy>, val ticked: Set<String>) : Step {
            val chosen: List<DeleteCopy> get() = copies.filter { it.item.key in ticked && it.deletable }
        }

        data class Working(override val target: MediaItem, val chosen: List<DeleteCopy>) : Step

        data class Done(override val target: MediaItem, val outcome: DeleteOutcome) : Step
    }

    private val accessMap by access

    var step: Step? by mutableStateOf(null)
        private set

    private var job: Job? = null
    /** What the screen knows of the title: entries on a chosen server that aren't the one deleted stay. */
    private var known: List<MediaItem> = emptyList()

    /** Which files go and which stay, when that isn't obvious (confirm sheet). */
    fun filesNote(chosen: List<DeleteCopy>): String? = DeletePlanner.filesNote(chosen.map { it.item }, PlayableFiles.copies(known))

    /** Whether the menus offer Delete for [title] (a server that has it lets the user delete). */
    fun canDelete(title: MergedTitle): Boolean = deletes.canDelete(title, accessMap)

    fun canDelete(item: MediaItem): Boolean = deletes.canDelete(item, accessMap)

    /** Delete [item] at its level; [known] = other copies already at hand (a card's merged versions). */
    fun start(item: MediaItem, known: List<MediaItem> = emptyList()) {
        if (!DeletePlanner.deletable(item.type)) return
        job?.cancel()
        this.known = known
        step = Step.Resolving(item)
        job = deletes.scope.launch {
            val copies = deletes.copiesOf(item, known)
            if ((step as? Step.Resolving)?.target == item) step = Step.Pick(item, copies)
        }
    }

    fun start(title: MergedTitle) = start(title.primary, title.versions.filter { it.type == title.primary.type })

    /** Tick / untick a deletable copy. */
    fun toggle(copy: DeleteCopy) {
        val s = step as? Step.Pick ?: return
        if (!copy.deletable) return
        val k = copy.item.key
        step = s.copy(ticked = if (k in s.ticked) s.ticked - k else s.ticked + k)
    }

    /** Pick → Confirm (only with at least one ticked copy). */
    fun next() {
        val s = step as? Step.Pick ?: return
        if (s.chosen.isEmpty()) return
        step = Step.Confirm(s.target, s.copies, s.ticked)
    }

    /** Confirm → Pick (the ticks stay). */
    fun back() {
        val s = step as? Step.Confirm ?: return
        step = Step.Pick(s.target, s.copies, s.ticked)
    }

    /** The Delete button was held to the end. */
    fun confirm() {
        val s = step as? Step.Confirm ?: return
        val chosen = s.chosen
        if (chosen.isEmpty()) return
        step = Step.Working(s.target, chosen)
        job = deletes.scope.launch {
            val outcome = deletes.run(s.copies, s.ticked)
            if ((step as? Step.Working)?.target == s.target) step = Step.Done(s.target, outcome)
        }
    }

    /** Back / Cancel / Done: closes the sheet. A running delete keeps going. */
    fun close() {
        if (step !is Step.Working) job?.cancel()
        step = null
    }

    companion object {
        const val HOLD_MS = 2_000

        /** "Plex · Jellyfin". */
        fun servers(copies: List<DeleteCopy>): String = copies.joinToString(" · ") { it.item.server.kind.label() }

        /** The menu entry for a show's season on Details. */
        fun seasonEntry(season: MediaItem): String = "Delete ${DeletePlanner.scope(season)}…"

        /** The menu entry on Details for its own title. */
        fun titleEntry(item: MediaItem): String = when (item.type) {
            MediaType.SERIES -> "Delete show…"
            MediaType.EPISODE -> "Delete episode…"
            else -> "Delete…"
        }
    }
}

/** Shared copy (TV + phone), so both layouts say exactly the same. */
internal object DeleteCopyText {
    const val HEADING = "Delete"
    const val NOTHING = "None of the servers that have it let you delete it."
    const val TICK = "Tick at least one server."
    const val WARNING = "This deletes the files from the server's disk. It can't be undone."
    const val HOLD_TV = "Hold OK for 2 seconds to delete."
    const val HOLD_TOUCH = "Press and hold for 2 seconds to delete."
    const val HOLD_LABEL = "Hold to delete"
    const val HOLDING = "Keep holding…"
    const val FINDING = "Finding every server's copy…"
    const val WORKING = "Deleting…"
    const val OK_LINE = "Deleted from the server's disk"

    fun pickLead(target: MediaItem) = "Delete “${DeletePlanner.name(target)}” from which servers?"

    fun confirmTitle(target: MediaItem) = "Delete “${DeletePlanner.name(target)}”?"

    fun confirmFrom(chosen: List<DeleteCopy>): String =
        listOfNotNull("From ${DeleteState.servers(chosen)}", DeletePlanner.total(chosen.map { it.item })).joinToString(" · ")

    fun doneTitle(o: DeleteOutcome) = when {
        o.allOk -> "Deleted"
        o.anyOk -> "Partly deleted"
        else -> "Couldn't delete"
    }
}

/** One [DeleteState] per screen. */
@Composable
fun rememberDelete(): DeleteState {
    val deletes = (LocalContext.current.applicationContext as LumenPlayApp).graph.mediaDeletes
    val access = deletes.access.collectAsState()
    return remember(deletes) { DeleteState(deletes, access) }
}
