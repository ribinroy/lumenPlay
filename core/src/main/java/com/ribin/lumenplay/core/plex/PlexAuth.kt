package com.ribin.lumenplay.core.plex

import com.ribin.lumenplay.core.ClientIdentity
import com.ribin.lumenplay.core.model.SignedInUser
import com.ribin.lumenplay.core.net.Http
import com.ribin.lumenplay.core.net.exchange
import com.ribin.lumenplay.core.net.fetch
import com.ribin.lumenplay.core.net.runSuspendCatching
import com.ribin.lumenplay.core.plexHeaders
import com.ribin.lumenplay.core.util.CoreLog
import com.ribin.lumenplay.core.util.Js
import com.ribin.lumenplay.core.util.long
import com.ribin.lumenplay.core.util.str
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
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

    private fun request(url: String, token: String? = null): Request.Builder =
        Request.Builder().url(url).plexHeaders(identity, token)

    /**
     * POST /api/v2/pins → a fresh PIN. Non-strong PINs are the short 4-char codes that
     * plex.tv/link accepts (strong PINs are long codes meant for the app.plex.tv auth page).
     */
    suspend fun requestPin(strong: Boolean = false): Result<PlexPin> = runSuspendCatching {
        val req = request("$plexTv/api/v2/pins" + if (strong) "?strong=true" else "")
            .post(FormBody.Builder().build())
            .build()
        http.fetch(req) { text ->
            val obj = Js.parseObject(text)
            val id = obj.long("id") ?: -1L
            val code = obj.str("code").orEmpty()
            if (id <= 0L || code.isBlank()) error("requestPin: missing id/code")
            PlexPin(id = id, code = code)
        }
    }.onFailure { CoreLog.w(TAG, "requestPin failed", it) }

    /** Poll GET /api/v2/pins/{id} every ~2s until it carries an authToken or [timeoutMs] passes. */
    suspend fun pollToken(pinId: Long, timeoutMs: Long = 120_000): Result<String> = runSuspendCatching {
        val deadline = System.currentTimeMillis() + timeoutMs
        var token: String? = null
        while (token == null) {
            token = http.fetch(request("$plexTv/api/v2/pins/$pinId").get().build()) { Js.parseObject(it).str("authToken") }
            if (token == null) {
                if (System.currentTimeMillis() >= deadline) error("Timed out waiting for authorization")
                delay(POLL_INTERVAL_MS)
            }
        }
        token
    }.onFailure { CoreLog.w(TAG, "pollToken failed", it) }

    /**
     * The account's owned servers that answered /identity, each with its best reachable URL
     * (private LAN first, then any non-relay, then relay). All servers and all their URLs are
     * probed at once — probing one by one cost up to 6 s per dead address (a typical server
     * lists 4–6). Let the user pick if several.
     */
    suspend fun discoverServers(token: String): Result<List<DiscoveredServer>> = runSuspendCatching {
        val resources = http.fetch(request("$plexTv/api/v2/resources?includeHttps=1&includeRelay=1", token).get().build()) {
            PlexParser.resources(it)
        }
        coroutineScope {
            resources.map { r ->
                async {
                    pickByPriority(r.candidates, PROBE_GRACE_MS) { reachable(it, token) }
                        ?.let { DiscoveredServer(r.name, r.machineId, it) }
                }
            }.awaitAll().filterNotNull()
        }
    }.onFailure { CoreLog.w(TAG, "discoverServers failed", it) }

    /** plex.tv /api/v2/user → the signed-in account (name + avatar). */
    suspend fun account(token: String): Result<SignedInUser> = runSuspendCatching {
        http.fetch(request("$plexTv/api/v2/user", token).get().build()) { PlexParser.account(it) ?: error("account: no name") }
    }.onFailure { CoreLog.w(TAG, "account failed", it) }

    /** Quick GET {uri}/identity with the token; HTTP 200 means reachable. */
    private suspend fun reachable(uri: String, token: String): Boolean =
        runSuspendCatching { probe.exchange(request("$uri/identity", token).get().build()).isSuccessful }.getOrDefault(false)

    companion object {
        private const val TAG = "PlexAuth"

        /** Where the user enters the PIN code. */
        const val LINK_URL = "plex.tv/link"

        /**
         * After a lower-ranked URL answers, how long better-ranked probes still in flight may
         * take to win. A LAN /identity answers in milliseconds; without this a relay that
         * happened to answer first would carry every stream through Plex's slow relay.
         */
        const val PROBE_GRACE_MS = 500L

        /** plex.tv asks clients to poll a PIN no faster than this. */
        private const val POLL_INTERVAL_MS = 2_000L
    }
}
