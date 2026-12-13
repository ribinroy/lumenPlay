package com.ribin.lumenplay.ui.identify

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
import com.ribin.lumenplay.core.identify.MatchAction
import com.ribin.lumenplay.core.identify.MatchCandidate
import com.ribin.lumenplay.core.identify.MatchOutcome
import com.ribin.lumenplay.core.identify.MatchPlanner
import com.ribin.lumenplay.core.identify.MatchQueryParser
import com.ribin.lumenplay.core.library.MergedTitle
import com.ribin.lumenplay.core.library.label
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.data.MatchFixes
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

/**
 * The Identify / Refresh / Unmatch flow of one screen (TV and phone draw it differently, the
 * steps are the same): Identify → search → pick a candidate → working → per-server result;
 * Unmatch → confirm → working → result; Refresh → working → result. The server work runs in
 * [MatchFixes]' own scope, so a confirmed fix completes even if the screen goes away.
 */
@Stable
class FixMatchState internal constructor(private val fixes: MatchFixes, editable: State<Set<String>>) {

    sealed interface Step {
        val title: MergedTitle
        val targets: List<MediaItem>

        /** The search sheet. [candidates] null = nothing searched yet. */
        data class Identify(
            override val title: MergedTitle,
            override val targets: List<MediaItem>,
            val query: String,
            val searching: Boolean = false,
            val candidates: List<MatchCandidate>? = null,
            val error: String? = null,
        ) : Step

        data class ConfirmUnmatch(override val title: MergedTitle, override val targets: List<MediaItem>) : Step

        data class Working(override val title: MergedTitle, override val targets: List<MediaItem>, val action: MatchAction) : Step

        data class Done(override val title: MergedTitle, override val targets: List<MediaItem>, val outcome: MatchOutcome) : Step
    }

    private val editableKeys by editable

    var step: Step? by mutableStateOf(null)
        private set

    private var searchJob: Job? = null

    /** Whether the menus offer the actions for [title] (some server that has it lets the user edit). */
    fun canFix(title: MergedTitle): Boolean = fixes.canFix(title, editableKeys)

    /**
     * Every server's copy of the title being fixed ([MatchFixes.targetsOf]). A card only knows
     * the copies of its row (Continue Watching: the one in progress), so the sheet opens on
     * those and this lookup fills in the rest; searches and actions wait for it, since the
     * lead server and the plan must come from the full set (every server that has the title).
     */
    private var resolved: Deferred<List<MediaItem>>? = null

    fun start(action: MatchAction, title: MergedTitle) {
        val targets = MatchPlanner.targets(title.versions)
        if (targets.isEmpty()) return
        searchJob?.cancel()
        val all = fixes.scope.async { fixes.targetsOf(title) }
        resolved = all
        when (action) {
            MatchAction.IDENTIFY -> {
                val t = targets.first()
                // a show opened from an episode card has no year; its Details copy may
                val year = title.versions.firstOrNull { it.type == t.type && it.id == t.id }?.year ?: t.year
                val text = MatchQueryParser.prefill(t.title, year)
                step = Step.Identify(title, targets, text)
                search(text)
            }
            MatchAction.REFRESH -> execute(MatchAction.REFRESH, title, targets, null)
            MatchAction.UNMATCH -> {
                step = Step.ConfirmUnmatch(title, targets)
                fixes.scope.launch {
                    val full = all.await()
                    val now = step as? Step.ConfirmUnmatch ?: return@launch
                    if (resolved === all && now.title == title) step = now.copy(targets = full)
                }
            }
        }
    }

    /** The step shown for [title] again, now with its full [targets] (the sheet's "on Plex · Jellyfin" follows). */
    private fun retarget(title: MergedTitle, targets: List<MediaItem>) {
        val s = step ?: return
        if (s.title != title || s.targets == targets) return
        step = when (s) {
            is Step.Identify -> s.copy(targets = targets)
            is Step.ConfirmUnmatch -> s.copy(targets = targets)
            is Step.Working -> s.copy(targets = targets)
            is Step.Done -> s
        }
    }

    /** Search again with the field's [text] (title + "(year)", or an IMDb / TMDb id or link). */
    fun search(text: String) {
        val s = step as? Step.Identify ?: return
        val query = MatchQueryParser.parse(text)
        if (query.isBlank) { step = s.copy(query = text, candidates = emptyList(), error = null); return }
        step = s.copy(query = text, searching = true, error = null)
        searchJob?.cancel()
        val all = resolved
        searchJob = fixes.scope.launch {
            val targets = all?.await() ?: s.targets
            retarget(s.title, targets)
            val r = fixes.search(targets, query)
            val now = step as? Step.Identify ?: return@launch
            step = now.copy(
                searching = false,
                candidates = r.getOrNull() ?: now.candidates,
                error = r.exceptionOrNull()?.let { "Search failed. Check the server and try again." },
            )
        }
    }

    fun choose(candidate: MatchCandidate) {
        val s = step as? Step.Identify ?: return
        execute(MatchAction.IDENTIFY, s.title, s.targets, candidate)
    }

    fun confirmUnmatch() {
        val s = step as? Step.ConfirmUnmatch ?: return
        execute(MatchAction.UNMATCH, s.title, s.targets, null)
    }

    /** Back / Done: closes the sheet. A running fix keeps going (its result still reloads the screens). */
    fun close() {
        searchJob?.cancel()
        step = null
    }

    private fun execute(action: MatchAction, title: MergedTitle, targets: List<MediaItem>, chosen: MatchCandidate?) {
        searchJob?.cancel()
        step = Step.Working(title, targets, action)
        val all = resolved
        fixes.scope.launch {
            // every server that has the title, even when the sheet was closed meanwhile
            val full = all?.await() ?: targets
            retarget(title, full)
            val outcome = fixes.run(action, full, chosen)
            // still showing this title's progress (not closed, not another title) → the result
            if ((step as? Step.Working)?.title == title) step = Step.Done(title, full, outcome)
        }
    }

    companion object {
        /** Sheet titles, per action. */
        fun heading(action: MatchAction): String = when (action) {
            MatchAction.IDENTIFY -> "Identify"
            MatchAction.REFRESH -> "Refresh metadata"
            MatchAction.UNMATCH -> "Unmatch"
        }

        /** "Applies to Plex · Jellyfin" — every server the action goes to. */
        fun scope(targets: List<MediaItem>): String =
            targets.joinToString(" · ") { it.server.kind.label() }
    }
}

/** One [FixMatchState] per screen. */
@Composable
fun rememberFixMatch(): FixMatchState {
    val fixes = (LocalContext.current.applicationContext as LumenPlayApp).graph.matchFixes
    val editable = fixes.editable.collectAsState()
    return remember(fixes) { FixMatchState(fixes, editable) }
}
