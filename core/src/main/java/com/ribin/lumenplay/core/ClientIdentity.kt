package com.ribin.lumenplay.core

import com.ribin.lumenplay.core.model.ServerKind
import okhttp3.Request

/**
 * Who LumenPlay says it is to Plex / Jellyfin. [deviceId] must be stable per install
 * (Jellyfin binds access tokens to it; Plex lists it under authorized devices) — get it from
 * `ServerStore.deviceId()`.
 */
data class ClientIdentity(
    val deviceId: String,
    val version: String,
    val product: String = "LumenPlay",
    val deviceName: String = "Android TV",
    val platform: String = "Android",
) {
    /** Headers plex.tv and Plex Media Server expect on every request (no token). */
    fun plexHeaders(): Map<String, String> = mapOf(
        "X-Plex-Product" to product,
        "X-Plex-Version" to version,
        "X-Plex-Client-Identifier" to deviceId,
        "X-Plex-Platform" to platform,
        "X-Plex-Device" to deviceName,
        "X-Plex-Device-Name" to deviceName,
        "Accept" to "application/json",
    )

    /**
     * Jellyfin / Emby `MediaBrowser Client="…", Device="…", DeviceId="…", Version="…"[, Token="…"]`
     * value; includes the token when given. Jellyfin sends it as `Authorization` (and
     * `X-Emby-Authorization`), Emby as `X-Emby-Authorization` only — see [jellyfinAuthHeaders].
     */
    fun jellyfinAuthorization(token: String? = null): String {
        val parts = mutableListOf(
            "Client=\"${clean(product)}\"",
            "Device=\"${clean(deviceName)}\"",
            "DeviceId=\"${clean(deviceId)}\"",
            "Version=\"${clean(version)}\"",
        )
        if (!token.isNullOrBlank()) parts += "Token=\"${clean(token)}\""
        return "MediaBrowser " + parts.joinToString(", ")
    }

    // Header values are quoted; never let a value break out of its quotes.
    private fun clean(v: String) = v.replace("\"", "").replace(",", " ").replace("\n", " ").trim()
}

/**
 * Plex identity headers plus [token] in `X-Plex-Token` (never in the URL, where it would end
 * up in logs and caches). [extra] is applied before the token so it can never replace it.
 */
fun Request.Builder.plexHeaders(identity: ClientIdentity, token: String?, extra: Map<String, String> = emptyMap()): Request.Builder = apply {
    identity.plexHeaders().forEach { (k, v) -> header(k, v) }
    extra.forEach { (k, v) -> header(k, v) }
    if (token != null) header("X-Plex-Token", token)
}

/**
 * The auth headers for a Jellyfin-API server of [kind] (JELLYFIN or EMBY).
 *
 * Jellyfin with "Enable legacy authorization" OFF (the default since 10.9) reads ONLY the
 * standard `Authorization: MediaBrowser …, Token="…"` header (and the `ApiKey` query
 * parameter); `X-Emby-Authorization`, `X-Emby-Token` and `api_key` are ignored there, so every
 * request would be anonymous (401). Jellyfin 10.8 reads `Authorization` too. The legacy headers
 * still ride along for servers with legacy authorization on (they are ignored otherwise).
 * Emby keeps its own `X-Emby-Authorization` + `X-Emby-Token` and no `Authorization`.
 */
fun jellyfinAuthHeaders(identity: ClientIdentity, token: String?, kind: ServerKind): Map<String, String> = buildMap {
    val auth = identity.jellyfinAuthorization(token)
    if (kind == ServerKind.JELLYFIN) put("Authorization", auth)
    put("X-Emby-Authorization", auth)
    if (!token.isNullOrBlank()) put("X-Emby-Token", token)
}

/** Jellyfin / Emby auth ([jellyfinAuthHeaders] for the server's [kind]); JSON answers. */
fun Request.Builder.jellyfinHeaders(identity: ClientIdentity, token: String?, kind: ServerKind): Request.Builder = apply {
    header("Accept", "application/json")
    jellyfinAuthHeaders(identity, token, kind).forEach { (k, v) -> header(k, v) }
}
