package com.ribin.lumenplay.ui.nav

import android.net.Uri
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

    fun serverKey(server: Server) = "${server.kind}:${server.id}"

    fun details(item: MediaItem) = "details/${Uri.encode(serverKey(item.server))}/${Uri.encode(item.id)}"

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
