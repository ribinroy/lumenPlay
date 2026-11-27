package com.ribin.lumenplay.core.plex

import com.ribin.lumenplay.core.ClientIdentity
import com.ribin.lumenplay.core.model.SignedInUser
import com.ribin.lumenplay.core.net.Http
import com.ribin.lumenplay.core.net.limitedBody
import com.ribin.lumenplay.core.util.CoreLog
import com.ribin.lumenplay.core.util.Js
import com.ribin.lumenplay.core.util.long
import com.ribin.lumenplay.core.util.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * plex.tv PIN ("link") sign-in + owned-server discovery. Adapted from LumenTV's PlexAuth.
 *
 * The user types [PlexPin.code] at [LINK_URL]; the resulting account token works as the
 * server's X-Plex-Token. Note: these plex.tv calls (create PIN) are account-level, not
 * writes to the user's media server.
 */
class PlexAuth(
    private val identity: ClientIdentity,
    private val http: OkHttpClient = Http.client,
    private val probe: OkHttpClient = Http.probe,
    private val plexTv: String = "https://plex.tv",
) {
    data class PlexPin(val id: Long, val code: String)

    /** A reachable owned server. */
    data class DiscoveredServer(val name: String, val machineId: String, val baseUrl: String)

    private fun Request.Builder.plexHeaders(token: String? = null): Request.Builder = apply {
        identity.plexHeaders().forEach { (k, v) -> header(k, v) }
        if (token != null) header("X-Plex-Token", token)
    }

    /**
     * POST /api/v2/pins → a fresh PIN. Non-strong PINs are the short 4-char codes that
     * plex.tv/link accepts (strong PINs are long codes meant for the app.plex.tv auth page).
     */
    suspend fun requestPin(strong: Boolean = false): Result<PlexPin> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("$plexTv/api/v2/pins" + if (strong) "?strong=true" else "")
                .post(FormBody.Builder().build())
                .plexHeaders()
                .build()
            http.newCall(req).execute().use { resp ->
                val text = resp.limitedBody()
                if (!resp.isSuccessful) error("requestPin failed: HTTP ${resp.code}")
                val obj = Js.parseObject(text)
                val id = obj.long("id") ?: -1L
                val code = obj.str("code").orEmpty()
                if (id <= 0L || code.isBlank()) error("requestPin: missing id/code")
                PlexPin(id = id, code = code)
            }
        }.onFailure { CoreLog.w(TAG, "requestPin failed", it) }
    }

    /** Poll GET /api/v2/pins/{id} every ~2s until it carries an authToken or [timeoutMs] passes. */
    suspend fun pollToken(pinId: Long, timeoutMs: Long = 120_000): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val deadline = System.currentTimeMillis() + timeoutMs
                while (true) {
                    val req = Request.Builder().url("$plexTv/api/v2/pins/$pinId").get().plexHeaders().build()
                    val token = http.newCall(req).execute().use { resp ->
                        val text = resp.limitedBody()
                        if (!resp.isSuccessful) error("pollToken failed: HTTP ${resp.code}")
                        Js.parseObject(text).str("authToken")
                    }
                    if (token != null) return@runCatching token
                    if (System.currentTimeMillis() >= deadline) error("Timed out waiting for authorization")
                    delay(2_000)
                }
                @Suppress("UNREACHABLE_CODE")
                error("unreachable")
            }.onFailure { CoreLog.w(TAG, "pollToken failed", it) }
        }

    /**
     * The account's owned servers that answered /identity, each with its first reachable
     * URL (private LAN first, then any non-relay, then relay). Let the user pick if several.
     */
    suspend fun discoverServers(token: String): Result<List<DiscoveredServer>> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("$plexTv/api/v2/resources?includeHttps=1&includeRelay=1")
                .get()
                .plexHeaders(token)
                .build()
            val resources = http.newCall(req).execute().use { resp ->
                val text = resp.limitedBody()
                if (!resp.isSuccessful) error("discoverServers failed: HTTP ${resp.code}")
                PlexParser.resources(text)
            }
            resources.mapNotNull { r ->
                r.candidates.firstOrNull { reachable(it, token) }?.let { DiscoveredServer(r.name, r.machineId, it) }
            }
        }.onFailure { CoreLog.w(TAG, "discoverServers failed", it) }
    }

    /** plex.tv /api/v2/user → the signed-in account (name + avatar). */
    suspend fun account(token: String): Result<SignedInUser> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder().url("$plexTv/api/v2/user").get().plexHeaders(token).build()
            http.newCall(req).execute().use { resp ->
                val text = resp.limitedBody()
                if (!resp.isSuccessful) error("account failed: HTTP ${resp.code}")
                PlexParser.account(text) ?: error("account: no name")
            }
        }.onFailure { CoreLog.w(TAG, "account failed", it) }
    }

    /** Quick GET {uri}/identity with the token; HTTP 200 means reachable. */
    private fun reachable(uri: String, token: String): Boolean = runCatching {
        val req = Request.Builder().url("$uri/identity").get().plexHeaders(token).build()
        probe.newCall(req).execute().use { it.isSuccessful }
    }.getOrDefault(false)

    companion object {
        private const val TAG = "PlexAuth"

        /** Where the user enters the PIN code. */
        const val LINK_URL = "plex.tv/link"
    }
}
