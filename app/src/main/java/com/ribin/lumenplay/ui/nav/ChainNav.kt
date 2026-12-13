package com.ribin.lumenplay.ui.nav

import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import com.ribin.lumenplay.core.library.MergedTitle
import com.ribin.lumenplay.core.library.PersonRef
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.data.TitleIndex

/**
 * Details ↔ Person (and Details → More like this) open each other without end. On the 2 GB
 * stick that stack must not grow without limit, so both graphs (TV + phone) open these pages
 * only through [openDetailsPage] / [openPersonPage]:
 * - a page already in the back stack (same title — any of its versions — or same person) is
 *   popped back to instead of stacking another copy (A → B → A is back to A);
 * - the run of Details / Person pages on top of the stack holds at most [MAX_CHAIN] pages: a new
 *   one drops the oldest of the run (popped, the kept ones re-pushed: they reload when Back
 *   reaches them; Back from the oldest kept page goes to what was below the run).
 */
internal const val MAX_CHAIN = 8

/** A Details or Person page in the back stack. */
internal data class ChainKey(val person: Boolean, val server: String, val id: String)

internal sealed interface ChainPlan {
    /** Pop every entry above [index] (that page is the target). */
    data class PopTo(val index: Int) : ChainPlan

    /**
     * Push the target. [drop] > 0: first remove the [drop] oldest pages of the run that starts
     * at [runStart] (pop the run, re-push its kept pages).
     */
    data class Push(val runStart: Int, val drop: Int) : ChainPlan
}

/**
 * What opening one of [targets] does to [stack] (bottom first; null = any other screen).
 * The topmost match wins, as in NavController.popBackStack(route).
 */
internal fun planChain(stack: List<ChainKey?>, targets: Set<ChainKey>, max: Int = MAX_CHAIN): ChainPlan {
    val hit = stack.indexOfLast { it != null && it in targets }
    if (hit >= 0) return ChainPlan.PopTo(hit)
    var runStart = stack.size
    while (runStart > 0 && stack[runStart - 1] != null) runStart--
    val run = stack.size - runStart
    return ChainPlan.Push(runStart, drop = (run - max + 1).coerceAtLeast(0))
}

/** [item]'s Details (its other versions from [TitleIndex] count as the same page). */
fun NavController.openDetailsPage(item: MediaItem) =
    openDetailsPage(TitleIndex.find(item.key)?.takeIf { t -> t.versions.any { it.key == item.key } } ?: MergedTitle(item, listOf(item)))

/** [title]'s Details: back to it when it's already in the stack, else on top (bounded run). */
fun NavController.openDetailsPage(title: MergedTitle) {
    if (title.primary.type == MediaType.COLLECTION) {
        navigate(Routes.collection(title.primary)) { launchSingleTop = true }
        return
    }
    val targets = title.versions.mapTo(HashSet()) { ChainKey(false, Routes.serverKey(it.server), it.id) }
    // below the run (e.g. under a collection or Search): popBackStack(route) matches routes with
    // their arguments filled in, takes the topmost match, and is false when there is none
    val self = ChainKey(false, Routes.serverKey(title.primary.server), title.primary.id)
    openChainPage(targets + self, self, Routes.details(title.primary)) { title.versions.any { popBackStack(Routes.details(it), inclusive = false) } }
}

/** [ref]'s page: back to it when it's already in the stack, else on top (bounded run). */
fun NavController.openPersonPage(ref: PersonRef) {
    val route = Routes.person(ref)
    val self = ChainKey(true, Routes.serverKey(ref.server), ref.id)
    openChainPage(setOf(self), self, route) { popBackStack(route, inclusive = false) }
}

/**
 * The run is kept in each of its entries' saved state (the run up to and including that entry,
 * bottom first): navigation has no public way to list the back stack, and this survives
 * process death like the stack itself.
 */
private const val RUN_KEYS = "chain.keys"
private const val RUN_ROUTES = "chain.routes"

private fun NavController.openChainPage(targets: Set<ChainKey>, self: ChainKey, route: String, popBelowRun: () -> Boolean) {
    val run = currentBackStackEntry?.chainRun().orEmpty()
    when (val plan = planChain(run.map { it.first }, targets)) {
        is ChainPlan.PopTo -> repeat(run.size - 1 - plan.index) { popBackStack() }
        is ChainPlan.Push -> {
            if (popBelowRun()) return
            var kept = run
            if (plan.drop > 0) {
                kept = run.drop(plan.drop)
                repeat(run.size) { popBackStack() }
                kept.forEachIndexed { i, (_, r) -> pushChainEntry(r, kept.take(i + 1)) }
            }
            pushChainEntry(route, kept + (self to route))
        }
    }
}

private fun NavController.pushChainEntry(route: String, run: List<Pair<ChainKey, String>>) {
    navigate(route)
    // no saved state (can't happen once navigate returned): the page then starts a run of its own
    runCatching {
        val h = currentBackStackEntry?.savedStateHandle ?: return
        h[RUN_KEYS] = ArrayList(run.map { (k, _) -> k.encode() })
        h[RUN_ROUTES] = ArrayList(run.map { it.second })
    }
}

/** The run of Details / Person pages ending at this entry (empty: not such a page). */
private fun NavBackStackEntry.chainRun(): List<Pair<ChainKey, String>> {
    val self = chainKey() ?: return emptyList()
    val keys = runCatching { savedStateHandle.get<ArrayList<String>>(RUN_KEYS) }.getOrNull()
    val routes = runCatching { savedStateHandle.get<ArrayList<String>>(RUN_ROUTES) }.getOrNull()
    if (keys == null || routes == null || keys.size != routes.size) {
        // opened another way (a deep link, an older build's stack): a run of itself
        return chainRoute()?.let { listOf(self to it) }.orEmpty()
    }
    return keys.zip(routes).mapNotNull { (k, r) -> decodeChainKey(k)?.let { it to r } }
}

private fun ChainKey.encode() = "${if (person) "P" else "D"}\n$server\n$id"

private fun decodeChainKey(s: String): ChainKey? {
    val p = s.split('\n')
    return if (p.size == 3) ChainKey(p[0] == "P", p[1], p[2]) else null
}

private fun NavBackStackEntry.chainKey(): ChainKey? {
    val person = when (destination.route) {
        Routes.DETAILS -> false
        Routes.PERSON -> true
        else -> return null
    }
    val args = arguments ?: return null
    val server = args.getString(Routes.ARG_SERVER) ?: return null
    val id = args.getString(Routes.ARG_ID) ?: return null
    return ChainKey(person, server, id)
}

/** The filled-in route of a Details / Person entry (to re-push it). */
private fun NavBackStackEntry.chainRoute(): String? {
    val key = chainKey() ?: return null
    if (!key.person) return Routes.details(key.server, key.id)
    return Routes.person(key.server, key.id, arguments?.getString(Routes.ARG_NAME).orEmpty(), arguments?.getString(Routes.ARG_ROLE).orEmpty())
}
