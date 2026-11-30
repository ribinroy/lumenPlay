package com.ribin.lumenplay.core.jellyfin

import com.ribin.lumenplay.core.ClientIdentity
import com.ribin.lumenplay.core.net.Http
import com.ribin.lumenplay.core.net.limitedBody
import com.ribin.lumenplay.core.net.trimUrl
import com.ribin.lumenplay.core.util.CoreLog
import com.ribin.lumenplay.core.util.Js
import com.ribin.lumenplay.core.util.bool
import com.ribin.lumenplay.core.util.obj
import com.ribin.lumenplay.core.util.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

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

    private fun Request.Builder.jfHeaders(): Request.Builder = this
        .header("X-Emby-Authorization", identity.jellyfinAuthorization())
        .header("Accept", "application/json")

    /** GET /QuickConnect/Enabled → whether the server allows Quick Connect. */
    suspend fun quickConnectEnabled(baseUrl: String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder().url("${baseUrl.trimUrl()}/QuickConnect/Enabled").get().jfHeaders().build()
            http.newCall(req).execute().use { resp ->
                resp.isSuccessful && resp.limitedBody().trim().equals("true", ignoreCase = true)
            }
        }.getOrElse {
            CoreLog.w(TAG, "quickConnectEnabled failed", it)
            false
        }
    }

    /** POST /QuickConnect/Initiate (GET on older servers) → a fresh (Secret, Code) pairing. */
    suspend fun initiate(baseUrl: String): Result<QuickConnect> = withContext(Dispatchers.IO) {
        runCatching {
            val url = "${baseUrl.trimUrl()}/QuickConnect/Initiate"
            fun call(post: Boolean) = http.newCall(
                Request.Builder().url(url).apply { if (post) post(ByteArray(0).toRequestBody(null)) else get() }
                    .jfHeaders().build(),
            ).execute()
            // 10.9+ wants POST; 10.8 only knows GET.
            var resp = call(post = true)
            if (resp.code == 404 || resp.code == 405) { resp.close(); resp = call(post = false) }
            resp.use {
                val text = it.limitedBody()
                if (!it.isSuccessful) error("initiate failed: HTTP ${it.code}")
                val obj = Js.parseObject(text)
                val secret = obj.str("Secret").orEmpty()
                val code = obj.str("Code").orEmpty()
                if (secret.isBlank() || code.isBlank()) error("initiate: missing Secret/Code")
                QuickConnect(secret = secret, code = code)
            }
        }.onFailure { CoreLog.w(TAG, "initiate failed", it) }
    }

    /**
     * Poll /QuickConnect/Connect until the user approves the code, then exchange the secret
     * for an access token via /Users/AuthenticateWithQuickConnect.
     */
    suspend fun poll(baseUrl: String, secret: String, timeoutMs: Long = 120_000): Result<Session> =
        withContext(Dispatchers.IO) {
            runCatching {
                val base = baseUrl.trimUrl()
                val deadline = System.currentTimeMillis() + timeoutMs
                while (true) {
                    val connectUrl = base.toHttpUrl().newBuilder().addPathSegments("QuickConnect/Connect")
                        .addQueryParameter("Secret", secret).build()
                    val authenticated = http.newCall(Request.Builder().url(connectUrl).get().jfHeaders().build())
                        .execute().use { resp ->
                            val text = resp.limitedBody()
                            if (!resp.isSuccessful) error("Connect failed: HTTP ${resp.code}")
                            Js.parseObject(text).bool("Authenticated") == true
                        }
                    if (authenticated) {
                        val body = buildJsonObject { put("Secret", secret) }.toString().toRequestBody(JSON)
                        val authReq = Request.Builder()
                            .url("$base/Users/AuthenticateWithQuickConnect")
                            .jfHeaders()
                            .post(body)
                            .build()
                        return@runCatching http.newCall(authReq).execute().use { resp ->
                            val text = resp.limitedBody()
                            if (!resp.isSuccessful) error("AuthenticateWithQuickConnect: HTTP ${resp.code}")
                            parseSession(text)
                        }
                    }
                    if (System.currentTimeMillis() >= deadline) error("Timed out waiting for approval")
                    delay(2_000)
                }
                @Suppress("UNREACHABLE_CODE")
                error("unreachable")
            }.onFailure { CoreLog.w(TAG, "poll failed", it) }
        }

    /**
     * Sign in with a Jellyfin user name + password (`POST /Users/AuthenticateByName`) — the
     * alternative to Quick Connect. The password is sent once and never stored or logged; only
     * the returned access token is kept (by the caller). Failures carry a user-facing message:
     * a 401 is [WRONG_CREDENTIALS], other HTTP errors "Jellyfin sign-in failed (HTTP n).".
     */
    suspend fun signIn(baseUrl: String, user: String, password: String): Result<Session> = withContext(Dispatchers.IO) {
        runCatching {
            val url = baseUrl.trimUrl().toHttpUrl().newBuilder().addPathSegments("Users/AuthenticateByName").build()
            val body = buildJsonObject { put("Username", user); put("Pw", password) }.toString().toRequestBody(JSON)
            val req = Request.Builder().url(url).jfHeaders().post(body).build()
            val call = try {
                http.newCall(req).execute()
            } catch (e: java.io.IOException) {
                throw IllegalStateException("Couldn't reach the Jellyfin server.", e)
            }
            call.use { r ->
                when {
                    r.code == 401 -> error(WRONG_CREDENTIALS)
                    !r.isSuccessful -> error("Jellyfin sign-in failed (HTTP ${r.code}).")
                }
                runCatching { parseSession(r.limitedBody()) }.getOrElse { error("Jellyfin sign-in: unexpected answer.") }
            }
        }.onFailure { CoreLog.w(TAG, "password sign-in failed: ${it.message}") }
    }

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
                while (System.currentTimeMillis() < deadline) {
                    val packet = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(packet)
                    } catch (_: java.net.SocketTimeoutException) {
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
