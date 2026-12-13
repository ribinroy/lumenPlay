package com.ribin.lumenplay.ui.nav

import android.net.Uri
import androidx.navigation.NavController
import com.ribin.lumenplay.core.library.MergedTitle
import com.ribin.lumenplay.core.library.PersonRef
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Server

/**
 * Navigation routes (single activity, Compose navigation). A server is addressed as
 * "<KIND>:<serverId>" (URL-encoded in the route).
 */
object Routes {
    const val HOME = "home"
    const val ONBOARDING = "onboarding"
    const val SETTINGS = "settings"
    const val DETAILS = "details/{server}/{id}"
    /** A Plex collection / Jellyfin box set: its titles (merged across servers). */
    const val COLLECTION = "collection/{server}/{id}"
    /** [ARG_TRAILER]: a title's trailer — nothing is reported to the server or remembered locally. */
    const val PLAYER = "player/{server}/{id}?pos={pos}&trailer={trailer}"
    /** A cast / crew member: who they are + their titles on every server ([person]). */
    const val PERSON = "person/{server}/{id}?name={name}&role={role}"
    /** Top-nav tabs. Movies and Shows are separate destinations (saved / restored independently). */
    const val MOVIES = "movies"
    const val SHOWS = "shows"
    /** Every participating server's favorites, merged (the Movies / Shows grid). */
    const val FAVORITES = "favorites"
    const val SEARCH = "search"

    const val ARG_SERVER = "server"
    const val ARG_ID = "id"
    const val ARG_POS = "pos"
    const val ARG_TRAILER = "trailer"
    const val ARG_KIND = "kind"
    const val ARG_NAME = "name"
    const val ARG_ROLE = "role"

    fun serverKey(server: Server) = server.key

    fun details(item: MediaItem) = "details/${Uri.encode(serverKey(item.server))}/${Uri.encode(item.id)}"

    /** [ref]'s page; the ref itself is handed over in [PersonHandoff] (its face isn't in the route). */
    fun person(ref: PersonRef): String {
        PersonHandoff.put(ref)
        return "person/${Uri.encode(serverKey(ref.server))}/${Uri.encode(ref.id)}?name=${Uri.encode(ref.name)}&role=${Uri.encode(ref.role.orEmpty())}"
    }

    fun collection(item: MediaItem) = "collection/${Uri.encode(serverKey(item.server))}/${Uri.encode(item.id)}"

    /**
     * Play [item] (the chosen version) from [positionMs] (0 = from the start). Pass
     * [POS_AUTO] to apply Settings → Resume to the saved position (may ask first). A trailer
     * (Details' Trailer button: type [MediaType.OTHER]) plays as one: no reports, no resume memory.
     */
    fun player(item: MediaItem, positionMs: Long) =
        "player/${Uri.encode(serverKey(item.server))}/${Uri.encode(item.id)}?pos=${positionMs.coerceAtLeast(POS_AUTO)}" +
            if (item.type == MediaType.OTHER) "&trailer=true" else ""

    /** Deep link targets (server key + item id from a validated lumenplay:// link). */
    fun details(serverKey: String, id: String) = "details/${Uri.encode(serverKey)}/${Uri.encode(id)}"
    fun player(serverKey: String, id: String, positionMs: Long) =
        "player/${Uri.encode(serverKey)}/${Uri.encode(id)}?pos=${positionMs.coerceAtLeast(POS_AUTO)}"

    /** "Use the saved position and the Resume preference" (see core ResumePolicy.AUTO). */
    const val POS_AUTO = -1L
}

/**
 * The [PersonRef] a person route was opened with (its face isn't in the route). In memory only,
 * and only the last [MAX] people (a small LRU: a long browsing session doesn't keep every ref).
 */
object PersonHandoff {
    private const val MAX = 16
    private val refs = object : LinkedHashMap<String, PersonRef>(MAX, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, PersonRef>?) = size > MAX
    }

    fun put(ref: PersonRef) { synchronized(refs) { refs[key(Routes.serverKey(ref.server), ref.id)] = ref } }

    fun get(serverKey: String, id: String): PersonRef? = synchronized(refs) { refs[key(serverKey, id)] }

    private fun key(serverKey: String, id: String) = "$serverKey|$id"
}

/**
 * "More like this" on Details: [title]'s Details. Already in the back stack (A → B → A): back to
 * that page instead of stacking another copy, so Details → More like this → Details can't grow
 * without limit on the 2 GB stick (web: screens/details.ts openSimilar).
 */
fun NavController.openSimilarDetails(title: MergedTitle) {
    // popBackStack(route) matches routes with their arguments filled in and takes the topmost
    // match; it's false (and pops nothing) when that title's Details isn't in the stack.
    if (title.versions.any { popBackStack(Routes.details(it), inclusive = false) }) return
    navigate(Routes.details(title.primary))
}
