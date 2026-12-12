package com.ribin.lumenplay.core.library

import com.ribin.lumenplay.core.model.ServerKind

/**
 * Per-title server marks ("this is on Jellyfin", the card's corner mark, the player's tech-line
 * mark, "Watched on …") only mean something when two or more servers are connected: with one,
 * every title is evidently from it, so the UI shows none. Shared with the web app
 * (spec/cases/server-marks.json).
 */
object ServerMarks {
    /** [connected]: the servers signed in and shown for the current profile (one per kind). */
    fun visible(connected: Collection<ServerKind>): Boolean = connected.distinct().size >= 2

    /**
     * A row's "Plex + Jellyfin" subtitle: the servers [kinds] come from, in enum order; null when
     * there are none or marks are off ([named] = [visible] for the connected servers). Shared with
     * the web app (model.ts rowSubtitle; spec/cases/server-marks.json `rowSubtitle`).
     */
    fun rowSubtitle(kinds: Collection<ServerKind>, named: Boolean): String? =
        if (!named) null else kinds.distinct().sorted().joinToString(" + ") { it.label() }.ifEmpty { null }
}
