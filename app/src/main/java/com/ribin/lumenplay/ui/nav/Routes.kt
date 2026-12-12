package com.ribin.lumenplay.ui.nav

import android.net.Uri
import com.ribin.lumenplay.core.library.PersonRef
import com.ribin.lumenplay.core.model.MediaItem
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
    const val PLAYER = "player/{server}/{id}?pos={pos}"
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
    const val ARG_KIND = "kind"
    const val ARG_NAME = "name"
    const val ARG_ROLE = "role"

    fun serverKey(server: Server) = "${server.kind}:${server.id}"

    fun details(item: MediaItem) = "details/${Uri.encode(serverKey(item.server))}/${Uri.encode(item.id)}"

    /** [ref]'s page; the ref itself is handed over in [PersonHandoff] (its face isn't in the route). */
    fun person(ref: PersonRef): String {
        PersonHandoff.put(ref)
        return "person/${Uri.encode(serverKey(ref.server))}/${Uri.encode(ref.id)}?name=${Uri.encode(ref.name)}&role=${Uri.encode(ref.role.orEmpty())}"
    }

    fun collection(item: MediaItem) = "collection/${Uri.encode(serverKey(item.server))}/${Uri.encode(item.id)}"

    /**
     * Play [item] (the chosen version) from [positionMs] (0 = from the start). Pass
     * [POS_AUTO] to apply Settings → Resume to the saved position (may ask first).
     */
    fun player(item: MediaItem, positionMs: Long) =
        "player/${Uri.encode(serverKey(item.server))}/${Uri.encode(item.id)}?pos=${positionMs.coerceAtLeast(POS_AUTO)}"

    /** Deep link targets (server key + item id from a validated lumenplay:// link). */
    fun details(serverKey: String, id: String) = "details/${Uri.encode(serverKey)}/${Uri.encode(id)}"
    fun player(serverKey: String, id: String, positionMs: Long) =
        "player/${Uri.encode(serverKey)}/${Uri.encode(id)}?pos=${positionMs.coerceAtLeast(POS_AUTO)}"

    /** "Use the saved position and the Resume preference" (see core ResumePolicy.AUTO). */
    const val POS_AUTO = -1L
}

/** The [PersonRef] a person route was opened with (its face isn't in the route). In memory only. */
object PersonHandoff {
    private val refs = java.util.concurrent.ConcurrentHashMap<String, PersonRef>()

    fun put(ref: PersonRef) { refs[key(Routes.serverKey(ref.server), ref.id)] = ref }

    fun get(serverKey: String, id: String): PersonRef? = refs[key(serverKey, id)]

    private fun key(serverKey: String, id: String) = "$serverKey|$id"
}
