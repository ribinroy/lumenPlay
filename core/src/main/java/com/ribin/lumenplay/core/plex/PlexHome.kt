package com.ribin.lumenplay.core.plex

import com.ribin.lumenplay.core.ClientIdentity
import com.ribin.lumenplay.core.net.Http
import com.ribin.lumenplay.core.net.limitedBody
import com.ribin.lumenplay.core.profiles.ProfileJson
import com.ribin.lumenplay.core.profiles.ProfileUser
import com.ribin.lumenplay.core.util.CoreLog
import com.ribin.lumenplay.core.util.Js
import com.ribin.lumenplay.core.util.objects
import com.ribin.lumenplay.core.util.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Plex Home on plex.tv (account level — never the user's media server). Reads the Home's
 * users; [switchTo] is the ONE plex.tv POST LumenPlay makes, and only when the user picks a
 * profile in "Who's watching?". Tokens travel in the `X-Plex-Token` header, PINs in the
 * form body; neither ever goes into a URL or a log.
 */
class PlexHome(
    private val identity: ClientIdentity,
    private val http: OkHttpClient = Http.client,
    private val plexTv: String = "https://plex.tv",
) {
    /** Switching outcome. */
    sealed interface Switch {
        /** [userToken]: the picked user's plex.tv token. */
        data class Ok(val userToken: String) : Switch {
            override fun toString() = "Ok(userToken=***)"
        }
        data object WrongPin : Switch
        data class Failed(val message: String) : Switch
    }

    /** GET /api/v2/home/users → the Home's users (+ uuid → username). */
    suspend fun users(token: String): Result<Pair<List<ProfileUser>, Map<String, String>>> =
        get("api/v2/home/users", token) { ProfileJson.plexHomeUsers(it) }

    /** GET /api/v2/user → the token's own Plex user uuid. */
    suspend fun myUuid(token: String): Result<String> =
        get("api/v2/user", token) { ProfileJson.plexUuid(it) ?: error("user: no uuid") }

    /**
     * POST /api/v2/home/users/{uuid}/switch (with the PIN for protected users) → that user's
     * token. 401/403/422 with a PIN given = wrong PIN.
     */
    suspend fun switchTo(ownerToken: String, uuid: String, pin: String?): Switch = withContext(Dispatchers.IO) {
        runCatching {
            val url = plexTv.toHttpUrl().newBuilder().addPathSegments("api/v2/home/users").addPathSegment(uuid).addPathSegment("switch").build()
            val body = FormBody.Builder().apply { if (!pin.isNullOrEmpty()) add("pin", pin) }.build()
            val req = Request.Builder().url(url).post(body).apply {
                identity.plexHeaders().forEach { (k, v) -> header(k, v) }
                header("X-Plex-Token", ownerToken)
            }.build()
            http.newCall(req).execute().use { resp ->
                val text = resp.limitedBody()
                when {
                    resp.isSuccessful -> Js.parseObject(text).str("authToken")?.let { Switch.Ok(it) } ?: Switch.Failed("No token in the reply")
                    resp.code in setOf(401, 403, 422) && !pin.isNullOrEmpty() -> Switch.WrongPin
                    else -> Switch.Failed("HTTP ${resp.code}")
                }
            }
        }.getOrElse {
            CoreLog.w(TAG, "switch failed", it)
            Switch.Failed(it.message ?: "Network error")
        }
    }

    /**
     * The token a Home user uses on the owner's server [machineId]: the server resource's
     * `accessToken` from GET /api/v2/resources, else the user token itself.
     */
    suspend fun serverToken(userToken: String, machineId: String): Result<String> =
        get("api/v2/resources?includeHttps=1", userToken) { json ->
            Js.parseArray(json).objects().firstOrNull { it.str("clientIdentifier") == machineId }?.str("accessToken") ?: userToken
        }

    private suspend fun <T> get(pathAndQuery: String, token: String, parse: (String) -> T): Result<T> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder().url("$plexTv/$pathAndQuery").get().apply {
                identity.plexHeaders().forEach { (k, v) -> header(k, v) }
                header("X-Plex-Token", token)
            }.build()
            http.newCall(req).execute().use { resp ->
                val text = resp.limitedBody()
                if (!resp.isSuccessful) error("GET ${pathAndQuery.substringBefore('?')} failed: HTTP ${resp.code}")
                parse(text)
            }
        }.onFailure { CoreLog.w(TAG, "plex.tv GET failed", it) }
    }

    private companion object {
        const val TAG = "PlexHome"
    }
}
