package com.ribin.lumenplay.mobile.ui

import android.net.Uri
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.mobile.MobileGraph

/** Navigation routes; a server is "<KIND>:<serverId>" (URL-encoded), as in the TV app. */
object Routes {
    const val SIGN_IN = "signin"
    const val HOME = "home"
    const val DETAILS = "details/{server}/{id}"
    const val PLAYER = "player/{server}/{id}?pos={pos}"

    const val ARG_SERVER = "server"
    const val ARG_ID = "id"
    const val ARG_POS = "pos"

    /** "Use the saved position" (core ResumePolicy.AUTO): may ask Resume / Start over. */
    const val POS_AUTO = -1L

    fun details(item: MediaItem) = "details/${Uri.encode(MobileGraph.serverKey(item.server))}/${Uri.encode(item.id)}"

    fun player(item: MediaItem, positionMs: Long = POS_AUTO) =
        "player/${Uri.encode(MobileGraph.serverKey(item.server))}/${Uri.encode(item.id)}?pos=${positionMs.coerceAtLeast(POS_AUTO)}"
}
