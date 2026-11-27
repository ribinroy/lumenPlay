package com.ribin.lumenplay.core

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

    /** Jellyfin `X-Emby-Authorization` value; includes the token when given. */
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
