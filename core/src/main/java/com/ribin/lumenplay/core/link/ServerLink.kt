package com.ribin.lumenplay.core.link

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * "Easy link" between LumenPlay and LumenTV: LumenTV (the launcher) picks up the Plex /
 * Jellyfin servers configured here so the user never signs in twice.
 *
 * Transport: LumenPlay's exported `ServerLinkProvider` answers one `ContentProvider.call()`
 * ([METHOD_GET_SERVERS]) with a Bundle holding [KEY_PAYLOAD] = the JSON produced by
 * [LinkCodec.encode]. The two apps are signed with DIFFERENT keys, so a signature
 * permission can't protect it; instead the provider checks the calling UID's package name
 * AND signing-certificate SHA-256 against [LinkTrust] pins and refuses everyone else. (A
 * normal-level custom permission was tried and dropped: Android revokes its grant when the
 * defining app is updated after the requester, and it added nothing over the pin.)
 *
 * The payload contains access tokens: never log it, never put it in a URL.
 */
object LinkContract {
    const val AUTHORITY = "com.ribin.lumenplay.serverlink"
    const val METHOD_GET_SERVERS = "getServers"
    /**
     * Which servers are configured, WITHOUT tokens: [KEY_SERVER_KEYS] = ["plex:<id>", …].
     * LumenTV asks before opening a title here (deep link) instead of the server's own app.
     */
    const val METHOD_SERVER_KEYS = "serverKeys"
    const val KEY_SERVER_KEYS = "serverKeys"
    const val KEY_PAYLOAD = "payload"
    const val KEY_VERSION = "v"
    const val VERSION = 1

    /** The only app allowed to read the servers. */
    const val LUMENTV_PACKAGE = "com.ribin.lumentv"

    /**
     * SHA-256 of LumenTV's release signing certificate (CN=LumenTV; app/keystore in the
     * LumenTV repo). Local debug builds of LumenTV are signed with the same key. Rotating
     * LumenTV's key means adding the new digest here and shipping LumenPlay first.
     */
    val LUMENTV_CERT_SHA256: Set<String> = setOf(
        "24d76e9e1e78ae692fc8ea23f00a1ccff66f20cc15c3d713898a17c60940489f",
    )
}

/** One configured server as exported to LumenTV. [token] is a secret. */
data class LinkedServer(
    val kind: Kind,
    val baseUrl: String,
    /** Plex machineIdentifier / Jellyfin server Id. */
    val serverId: String,
    val serverName: String,
    val userName: String,
    /** Absolute avatar URL without credentials (Jellyfin's needs the token as a header). */
    val userAvatarUrl: String? = null,
    val token: String,
    /** Jellyfin only: the user the token belongs to. */
    val userId: String? = null,
    /** Jellyfin only: the DeviceId the token is bound to (send it with the token). */
    val deviceId: String? = null,
) {
    /** EMBY: same shape as JELLYFIN (user id + bound DeviceId). Older LumenTVs drop unknown kinds. */
    enum class Kind(val wire: String) { PLEX("plex"), JELLYFIN("jellyfin"), EMBY("emby") }

    override fun toString() =
        "LinkedServer(kind=$kind, baseUrl=$baseUrl, serverId=$serverId, serverName=$serverName, " +
            "userName=$userName, userId=$userId, token=***)"
}

/** JSON wire format of the link payload (versioned; unknown fields are ignored). */
object LinkCodec {
    private val json = Json { ignoreUnknownKeys = true }

    fun encode(servers: List<LinkedServer>): String = buildJsonObject {
        put("v", LinkContract.VERSION)
        put("servers", buildJsonArray {
            servers.forEach { s ->
                add(buildJsonObject {
                    put("kind", s.kind.wire)
                    put("baseUrl", s.baseUrl)
                    put("serverId", s.serverId)
                    put("serverName", s.serverName)
                    put("userName", s.userName)
                    s.userAvatarUrl?.let { put("userAvatarUrl", it) }
                    put("token", s.token)
                    s.userId?.let { put("userId", it) }
                    s.deviceId?.let { put("deviceId", it) }
                })
            }
        })
    }.toString()

    /** Lenient decode: malformed or incomplete entries are dropped, never thrown. */
    fun decode(text: String): List<LinkedServer> {
        val root = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return emptyList()
        val list = root["servers"] as? JsonArray ?: return emptyList()
        return list.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            fun str(k: String) = (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.trim()?.ifEmpty { null }
            val kind = LinkedServer.Kind.entries.firstOrNull { it.wire == str("kind") } ?: return@mapNotNull null
            val base = str("baseUrl")?.trimEnd('/') ?: return@mapNotNull null
            if (!base.startsWith("http://") && !base.startsWith("https://")) return@mapNotNull null
            val token = str("token") ?: return@mapNotNull null
            val userId = str("userId")
            // Jellyfin / Emby tokens are bound to a user: an entry without one is unusable
            if ((kind == LinkedServer.Kind.JELLYFIN || kind == LinkedServer.Kind.EMBY) && userId == null) return@mapNotNull null
            LinkedServer(
                kind = kind,
                baseUrl = base,
                serverId = str("serverId").orEmpty(),
                serverName = str("serverName").orEmpty(),
                userName = str("userName").orEmpty(),
                userAvatarUrl = str("userAvatarUrl"),
                token = token,
                userId = userId,
                deviceId = str("deviceId"),
            )
        }
    }
}

/** Caller verification for the link provider — pure, so it is unit-tested. */
object LinkTrust {
    /** "AB:CD:…" / "abcd…" → "abcd…". */
    fun normalize(digest: String): String = digest.replace(":", "").replace(" ", "").lowercase()

    /**
     * True only if the calling UID maps to exactly ONE package, that package is
     * [expectedPackage], it has at least one signer, and EVERY signer's SHA-256 is pinned.
     * (A shared UID or an extra unknown signer is rejected.)
     */
    fun isTrusted(
        callerPackages: List<String>,
        callerCertSha256: List<String>,
        expectedPackage: String,
        pinnedSha256: Set<String>,
    ): Boolean {
        if (callerPackages.size != 1 || callerPackages[0] != expectedPackage) return false
        if (callerCertSha256.isEmpty()) return false
        val pins = pinnedSha256.map(::normalize).filter { it.length == 64 }.toSet()
        if (pins.isEmpty()) return false
        return callerCertSha256.all { normalize(it) in pins }
    }
}
