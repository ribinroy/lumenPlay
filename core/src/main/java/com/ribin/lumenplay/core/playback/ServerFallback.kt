package com.ribin.lumenplay.core.playback

import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.ServerKind

/**
 * Cross-server fallback: when one server's copy of a title can't play (server unreachable,
 * unsupported file, stream error), the player switches to the same title on the other
 * server at the same position. Pure decisions; the player does the switching.
 */
object ServerFallback {
    /** The copy to switch to: same type, on a server not tried yet; null when there is none. */
    fun pick(current: MediaItem, versions: List<MediaItem>, triedServers: Set<String>): MediaItem? =
        versions.firstOrNull { v ->
            v.server != current.server &&
                "${v.server.kind}:${v.server.id}" !in triedServers &&
                v.type == current.type
        }

    /** Where to start the other copy: the current position, else the route's request. */
    fun startAt(currentPositionMs: Long, everPlayed: Boolean, requestedMs: Long): Long =
        if (everPlayed && currentPositionMs > 0L) currentPositionMs else requestedMs

    /** The notice shown in the player, e.g. "Switched to Jellyfin — the Plex copy couldn't play". */
    fun message(from: ServerKind, to: ServerKind): String = "Switched to ${name(to)} — the ${name(from)} copy couldn't play"

    private fun name(k: ServerKind) = when (k) {
        ServerKind.PLEX -> "Plex"
        ServerKind.JELLYFIN -> "Jellyfin"
    }
}
