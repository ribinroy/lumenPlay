package com.ribin.lumenplay.core.link

import com.ribin.lumenplay.core.model.ServerKind
import java.net.URI
import java.net.URLDecoder

/**
 * `lumenplay://` deep links (LumenTV's Continue Watching cards open titles here):
 *
 *   lumenplay://play?server=plex:<machineId>&id=<ratingKey>&pos=<ms>
 *   lumenplay://details?server=jellyfin:<serverId>&id=<itemId>
 *
 * Parsing is strict and pure: known actions only, server kind + id pattern-checked, item id
 * pattern-checked per kind, position numeric and bounded, any repeated / malformed parameter
 * rejects the whole link. Nothing in a link is ever used as a URL. Whether the server is one
 * that's actually configured is checked by the app against its ServerStore ([matches]).
 */
data class DeepLinkRequest(
    val action: Action,
    val kind: ServerKind,
    val serverId: String,
    val itemId: String,
    /** Start position in ms; null = let LumenPlay decide (saved position + Resume setting). */
    val positionMs: Long? = null,
) {
    enum class Action { PLAY, DETAILS }

    /** Route-style server key ("PLEX:<id>"), as the nav routes use. */
    val serverKey: String get() = "$kind:$serverId"

    /** True if this link targets the configured server [kind] / [id]. */
    fun matches(kind: ServerKind, id: String) = this.kind == kind && serverId == id
}

object DeepLink {
    const val SCHEME = "lumenplay"
    const val ACTION_PLAY = "play"
    const val ACTION_DETAILS = "details"

    private val SERVER_ID = Regex("^[A-Za-z0-9-]{1,64}$")
    private val PLEX_ITEM = Regex("^[0-9]{1,12}$")
    private val JELLYFIN_ITEM = Regex("^[0-9a-fA-F]{32}$|^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")
    /** Emby item ids are numeric (Jellyfin's are 32-hex GUIDs). */
    private val EMBY_ITEM = Regex("^[0-9]{1,19}$")
    private val POSITION = Regex("^[0-9]{1,10}$")
    private const val MAX_POSITION_MS = 48L * 60 * 60 * 1000 // nothing runs longer than 2 days
    private const val MAX_LENGTH = 512

    /** Build a link (used by tests; LumenTV builds the same shape). */
    fun build(r: DeepLinkRequest): String {
        val action = if (r.action == DeepLinkRequest.Action.PLAY) ACTION_PLAY else ACTION_DETAILS
        val pos = r.positionMs?.let { "&pos=$it" }.orEmpty()
        return "$SCHEME://$action?server=${r.kind.name.lowercase()}:${r.serverId}&id=${r.itemId}$pos"
    }

    /** The validated request, or null for anything that isn't exactly a well-formed link. */
    fun parse(link: String?): DeepLinkRequest? {
        if (link == null || link.length > MAX_LENGTH) return null
        val uri = runCatching { URI(link) }.getOrNull() ?: return null
        if (!uri.scheme.equals(SCHEME, ignoreCase = true)) return null
        if (uri.rawUserInfo != null || uri.port != -1 || !uri.rawPath.isNullOrEmpty() || uri.rawFragment != null) return null
        val action = when (uri.host?.lowercase()) {
            ACTION_PLAY -> DeepLinkRequest.Action.PLAY
            ACTION_DETAILS -> DeepLinkRequest.Action.DETAILS
            else -> return null
        }
        val params = query(uri.rawQuery ?: return null) ?: return null

        val server = params["server"] ?: return null
        val kind = when (server.substringBefore(':', "").lowercase()) {
            "plex" -> ServerKind.PLEX
            "jellyfin" -> ServerKind.JELLYFIN
            "emby" -> ServerKind.EMBY
            else -> return null
        }
        val serverId = server.substringAfter(':')
        if (!SERVER_ID.matches(serverId)) return null

        val itemId = params["id"] ?: return null
        val idOk = when (kind) {
            ServerKind.PLEX -> PLEX_ITEM.matches(itemId)
            ServerKind.JELLYFIN -> JELLYFIN_ITEM.matches(itemId)
            ServerKind.EMBY -> EMBY_ITEM.matches(itemId)
        }
        if (!idOk) return null

        val pos = params["pos"]?.let { p ->
            if (!POSITION.matches(p)) return null
            p.toLong().takeIf { it <= MAX_POSITION_MS } ?: return null
        }
        return DeepLinkRequest(action, kind, serverId, itemId, pos?.takeIf { action == DeepLinkRequest.Action.PLAY })
    }

    /** key → value; null if any key repeats or a pair is malformed. Unknown keys are ignored. */
    private fun query(raw: String): Map<String, String>? {
        val out = HashMap<String, String>()
        for (pair in raw.split('&')) {
            if (pair.isEmpty()) continue
            val eq = pair.indexOf('=')
            if (eq <= 0) return null
            val k = decode(pair.substring(0, eq)) ?: return null
            val v = decode(pair.substring(eq + 1)) ?: return null
            if (out.put(k, v) != null) return null
        }
        return out
    }

    private fun decode(s: String): String? = runCatching { URLDecoder.decode(s, "UTF-8") }.getOrNull()
}
