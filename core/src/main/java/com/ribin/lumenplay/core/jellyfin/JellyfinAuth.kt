package com.ribin.lumenplay.core.jellyfin

import com.ribin.lumenplay.core.ClientIdentity
import com.ribin.lumenplay.core.net.Http
import com.ribin.lumenplay.core.net.SignInPoll
import com.ribin.lumenplay.core.net.apiUrl
import com.ribin.lumenplay.core.jellyfinHeaders
import com.ribin.lumenplay.core.model.JellyfinSession
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.net.exchange
import com.ribin.lumenplay.core.net.fetch
import com.ribin.lumenplay.core.net.runSuspendCatching
import com.ribin.lumenplay.core.net.trimUrl
import com.ribin.lumenplay.core.util.CoreLog
import com.ribin.lumenplay.core.util.Js
import com.ribin.lumenplay.core.util.bool
import com.ribin.lumenplay.core.util.obj
import com.ribin.lumenplay.core.util.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException

/**
 * Jellyfin easy sign-in: Quick Connect (code pairing, no password) plus validated LAN UDP
 * discovery. Adapted from LumenTV's JellyfinAuth.
 */
class JellyfinAuth(
    private val identity: ClientIdentity,
    private val http: OkHttpClient = Http.client,
) {
    data class QuickConnect(val secret: String, val code: String)

    /** Result of a completed sign-in. */
    data class Session(val token: String, val userId: String, val userName: String) {
        override fun toString() = "Session(userId=$userId, userName=$userName, token=***)"
    }

    /** A server that answered LAN discovery. */
    data class DiscoveredServer(val url: String, val name: String, val id: String?)

    private fun request(url: String): Request.Builder = Request.Builder().url(url).jellyfinHeaders(identity, token = null, ServerKind.JELLYFIN)

    /** GET /QuickConnect/Enabled → whether the server allows Quick Connect. */
    suspend fun quickConnectEnabled(baseUrl: String): Boolean = runSuspendCatching {
        val r = http.exchange(request("${baseUrl.trimUrl()}/QuickConnect/Enabled").get().build())
        r.isSuccessful && r.text.trim().equals("true", ignoreCase = true)
    }.getOrElse {
        CoreLog.w(TAG, "quickConnectEnabled failed", it)
        false
    }

    /** POST /QuickConnect/Initiate (GET on older servers) → a fresh (Secret, Code) pairing. */
    suspend fun initiate(baseUrl: String): Result<QuickConnect> = runSuspendCatching {
        val url = "${baseUrl.trimUrl()}/QuickConnect/Initiate"
        // 10.9+ wants POST; 10.8 only knows GET.
        var r = http.exchange(request(url).post(ByteArray(0).toRequestBody(null)).build())
        if (r.code == 404 || r.code == 405) r = http.exchange(request(url).get().build())
        if (!r.isSuccessful) error("initiate failed: HTTP ${r.code}")
        val obj = Js.parseObject(r.text)
        val secret = obj.str("Secret").orEmpty()
        val code = obj.str("Code").orEmpty()
        if (secret.isBlank() || code.isBlank()) error("initiate: missing Secret/Code")
        QuickConnect(secret = secret, code = code)
    }.onFailure { CoreLog.w(TAG, "initiate failed", it) }

    /**
     * Poll /QuickConnect/Connect until the user approves the code, then exchange the secret
     * for an access token via /Users/AuthenticateWithQuickConnect. A transient failure (no
     * answer, 5xx) is ridden out ([SignInPoll]); [CodeExpiredException] once [timeoutMs] passes
     * or the server no longer knows the code (404); other errors (401…) end it at once.
     */
    suspend fun poll(baseUrl: String, secret: String, timeoutMs: Long = 120_000): Result<Session> = runSuspendCatching {
        val base = baseUrl.trimUrl()
        val connectUrl = base.toHttpUrl().newBuilder().addPathSegments("QuickConnect/Connect")
            .addQueryParameter("Secret", secret).build().toString()
        SignInPoll.until(timeoutMs, POLL_INTERVAL_MS, "Timed out waiting for approval") {
            http.fetch(request(connectUrl).get().build()) { Js.parseObject(it).bool("Authenticated") == true }.takeIf { it }
        }
        val body = buildJsonObject { put("Secret", secret) }.toString().toRequestBody(JSON)
        http.fetch(request("$base/Users/AuthenticateWithQuickConnect").post(body).build(), parse = ::parseSession)
    }.onFailure { CoreLog.w(TAG, "poll failed", it) }

    /**
     * Approve ANOTHER device's Quick Connect [code] as [session]'s user
     * (`POST /QuickConnect/Authorize?code=…`, with the user's token). The user's own access is
     * implied by the token (no `userId`). Rules and messages: [QuickConnectApproval]. A 401 is
     * told apart (Quick Connect off vs. a revoked sign-in) by `GET /QuickConnect/Enabled`.
     */
    suspend fun approveQuickConnect(session: JellyfinSession, code: String): QuickConnectApproval.Result {
        val clean = QuickConnectApproval.normalize(code)
        if (clean.isEmpty()) return QuickConnectApproval.Result(QuickConnectApproval.Outcome.EMPTY)
        val r = runSuspendCatching {
            val url = session.baseUrl.apiUrl("QuickConnect/Authorize") { addQueryParameter("code", clean) }
            http.exchange(
                Request.Builder().url(url).jellyfinHeaders(identity, session.token, session.server.kind)
                    .post(ByteArray(0).toRequestBody(null)).build(),
            )
        }.getOrElse {
            CoreLog.w(TAG, "approveQuickConnect: no answer", it)
            return QuickConnectApproval.Result(QuickConnectApproval.Outcome.NETWORK)
        }
        val enabled = if (r.code == 401) quickConnectEnabledOrNull(session.baseUrl) else null
        val outcome = QuickConnectApproval.classify(r.code, r.text, enabled)
        if (outcome != QuickConnectApproval.Outcome.APPROVED) CoreLog.w(TAG, "approveQuickConnect: HTTP ${r.code} → $outcome")
        return QuickConnectApproval.Result(outcome, r.code)
    }

    /** [quickConnectEnabled], but null when the server didn't answer it. */
    private suspend fun quickConnectEnabledOrNull(baseUrl: String): Boolean? = runSuspendCatching {
        val r = http.exchange(request("${baseUrl.trimUrl()}/QuickConnect/Enabled").get().build())
        if (r.isSuccessful) r.text.trim().equals("true", ignoreCase = true) else null
    }.getOrNull()

    /**
     * Sign in with a Jellyfin user name + password (`POST /Users/AuthenticateByName`) — the
     * alternative to Quick Connect. The password is sent once and never stored or logged; only
     * the returned access token is kept (by the caller). Failures carry a user-facing message:
     * a 401 is [WRONG_CREDENTIALS], other HTTP errors "Jellyfin sign-in failed (HTTP n).".
     */
    suspend fun signIn(baseUrl: String, user: String, password: String): Result<Session> = runSuspendCatching {
        val url = baseUrl.apiUrl("Users/AuthenticateByName").toString()
        val body = buildJsonObject { put("Username", user); put("Pw", password) }.toString().toRequestBody(JSON)
        val r = try {
            http.exchange(request(url).post(body).build())
        } catch (e: IOException) {
            throw IllegalStateException("Couldn't reach the Jellyfin server.", e)
        }
        when {
            r.code == 401 -> error(WRONG_CREDENTIALS)
            !r.isSuccessful -> error("Jellyfin sign-in failed (HTTP ${r.code}).")
        }
        runCatching { parseSession(r.text) }.getOrElse { error("Jellyfin sign-in: unexpected answer.") }
    }.onFailure { CoreLog.w(TAG, "password sign-in failed: ${it.message}") }

    /**
     * LAN discovery: UDP-broadcast "who is JellyfinServer?" on :7359 and collect replies. A
     * reply only counts if the Address it advertises points at the host that actually sent
     * it (so another LAN device can't redirect us to an arbitrary URL). If several answer,
     * let the user pick. Failures → empty list.
     */
    suspend fun discoverServers(listenMs: Long = 2_000): List<DiscoveredServer> = withContext(Dispatchers.IO) {
        runCatching {
            val found = LinkedHashMap<String, DiscoveredServer>()
            DatagramSocket().use { socket ->
                socket.broadcast = true
                socket.soTimeout = 500
                val payload = "who is JellyfinServer?".toByteArray()
                socket.send(DatagramPacket(payload, payload.size, InetAddress.getByName("255.255.255.255"), 7359))
                val deadline = System.currentTimeMillis() + listenMs
                val buf = ByteArray(4096)
                // isActive: a cancelled caller stops listening within one soTimeout
                while (isActive && System.currentTimeMillis() < deadline) {
                    val packet = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(packet)
                    } catch (_: SocketTimeoutException) {
                        continue
                    }
                    val reply = String(packet.data, 0, packet.length, Charsets.UTF_8)
                    val sender = packet.address?.hostAddress ?: continue
                    parseDiscoveryReply(reply, sender) { host, ip -> sameHost(host, ip) }
                        ?.let { found[it.url] = it }
                        ?: CoreLog.w(TAG, "ignoring discovery reply from $sender")
                }
            }
            found.values.toList()
        }.getOrElse {
            CoreLog.w(TAG, "discoverServers failed", it)
            emptyList()
        }
    }

    /** Advertised host == the packet's sender (literal IP, or a name resolving to it). */
    private fun sameHost(advertised: String, sender: String): Boolean {
        if (advertised.equals(sender, ignoreCase = true)) return true
        return runCatching { InetAddress.getAllByName(advertised).any { it.hostAddress == sender } }.getOrDefault(false)
    }

    companion object {
        private const val TAG = "JellyfinAuth"
        internal val JSON = "application/json; charset=utf-8".toMediaType()

        /** Quick Connect approval is polled at this pace (the web client's own interval). */
        private const val POLL_INTERVAL_MS = 2_000L

        /** The sign-in error for a 401 from /Users/AuthenticateByName. */
        const val WRONG_CREDENTIALS = "Wrong user name or password."

        /** An AuthenticateByName / AuthenticateWithQuickConnect answer → [Session] (throws if incomplete). */
        internal fun parseSession(text: String): Session {
            val json = Js.parseObject(text)
            val user = json.obj("User") ?: error("no User")
            return Session(
                token = json.str("AccessToken") ?: error("no AccessToken"),
                userId = user.str("Id") ?: error("no user Id"),
                userName = user.str("Name").orEmpty(),
            )
        }

        /**
         * Validate one discovery reply. Pure apart from [sameHost] (injectable for tests).
         * Returns null unless the advertised Address is an http(s) URL on the sender's host.
         */
        fun parseDiscoveryReply(
            reply: String,
            sender: String,
            sameHost: (advertisedHost: String, sender: String) -> Boolean,
        ): DiscoveredServer? {
            val json = runCatching { Js.parseObject(reply) }.getOrNull() ?: return null
            val address = json.str("Address")?.trimUrl() ?: return null
            val url = address.toHttpUrlOrNull() ?: return null
            if (!sameHost(url.host, sender)) return null
            return DiscoveredServer(address, json.str("Name") ?: url.host, json.str("Id"))
        }
    }
}
