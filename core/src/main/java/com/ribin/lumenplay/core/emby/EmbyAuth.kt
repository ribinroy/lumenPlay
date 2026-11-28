package com.ribin.lumenplay.core.emby

import com.ribin.lumenplay.core.ClientIdentity
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.net.Http
import com.ribin.lumenplay.core.net.limitedBody
import com.ribin.lumenplay.core.net.trimUrl
import com.ribin.lumenplay.core.util.Js
import com.ribin.lumenplay.core.util.obj
import com.ribin.lumenplay.core.util.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Emby sign-in. Emby speaks Jellyfin's REST API (browsing and playback reuse the Jellyfin
 * client with an EMBY-kind session), but has no Quick Connect: users sign in with their Emby
 * user name + password (`POST /Users/AuthenticateByName`). The password is sent once over the
 * LAN / https and never stored — only the access token is (Keystore-encrypted).
 */
class EmbyAuth(private val identity: ClientIdentity, private val http: OkHttpClient = Http.client) {

    data class Session(val token: String, val userId: String, val userName: String, val avatarTag: String?, val serverId: String?) {
        override fun toString() = "EmbySession(userId=$userId, userName=$userName, token=***)"
    }

    /** GET /System/Info/Public → the server, if it's an Emby server (Jellyfin answers too: refused). */
    suspend fun publicInfo(baseUrl: String): Result<Server> = withContext(Dispatchers.IO) {
        runCatching {
            val url = baseUrl.trimUrl().toHttpUrl().newBuilder().addPathSegments("System/Info/Public").build()
            http.newCall(Request.Builder().url(url).header("Accept", "application/json").build()).execute().use { r ->
                if (!r.isSuccessful) error("HTTP ${r.code}")
                EmbyParser.publicInfo(r.limitedBody()) ?: error("not an Emby server")
            }
        }
    }

    /** POST /Users/AuthenticateByName with the user name + password → access token + user. */
    suspend fun signIn(baseUrl: String, user: String, password: String): Result<Session> = withContext(Dispatchers.IO) {
        runCatching {
            val url = baseUrl.trimUrl().toHttpUrl().newBuilder().addPathSegments("Users/AuthenticateByName").build()
            val body = buildJsonObject { put("Username", user); put("Pw", password) }.toString()
            val req = Request.Builder().url(url)
                .header("X-Emby-Authorization", identity.jellyfinAuthorization())
                .header("Accept", "application/json")
                .post(body.toRequestBody("application/json".toMediaType()))
                .build()
            http.newCall(req).execute().use { r ->
                when {
                    r.code == 401 -> error("Emby didn't accept that user name or password.")
                    !r.isSuccessful -> error("Emby sign-in failed (HTTP ${r.code}).")
                }
                EmbyParser.session(r.limitedBody()) ?: error("Emby sign-in: unexpected answer")
            }
        }
    }
}

/** Pure JSON mapping for the Emby-only endpoints (JVM-tested). */
object EmbyParser {
    /** /System/Info/Public → server identity; null unless the product is Emby (Jellyfin uses the same endpoint). */
    fun publicInfo(json: String): Server? {
        val o = runCatching { Js.parseObject(json) }.getOrNull() ?: return null
        val id = o.str("Id") ?: return null
        val product = o.str("ProductName").orEmpty()
        if (product.contains("jellyfin", ignoreCase = true)) return null
        return Server(ServerKind.EMBY, id, o.str("ServerName") ?: "Emby")
    }

    /** /Users/AuthenticateByName → session. */
    fun session(json: String): EmbyAuth.Session? {
        val o = runCatching { Js.parseObject(json) }.getOrNull() ?: return null
        val token = o.str("AccessToken") ?: return null
        val user = o.obj("User") ?: return null
        val id = user.str("Id") ?: return null
        return EmbyAuth.Session(token, id, user.str("Name") ?: "Emby user", user.str("PrimaryImageTag"), o.str("ServerId") ?: user.str("ServerId"))
    }
}
