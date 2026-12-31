package com.ribin.lumenplay.core.requests

import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.net.Http
import com.ribin.lumenplay.core.net.HttpText
import com.ribin.lumenplay.core.net.apiUrl
import com.ribin.lumenplay.core.net.await
import com.ribin.lumenplay.core.net.limitedBody
import com.ribin.lumenplay.core.net.runSuspendCatching
import com.ribin.lumenplay.core.net.trimUrl
import com.ribin.lumenplay.core.util.Js
import com.ribin.lumenplay.core.util.bool
import com.ribin.lumenplay.core.util.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.ConnectionPool
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** A refusal or failure; [message] is already in plain words. */
class RequestException(val code: Int, message: String) : Exception(message) {
    /** The sign-in stopped working (expired session, revoked key). */
    val signedOut: Boolean get() = message == RequestRules.SIGNED_OUT
}

/**
 * The HTTP side shared by [RequestSignIn] and [RequestClient]. Redirects are never followed: the
 * session cookie, API key and sign-in bodies only ever go to the address the user entered.
 */
internal class RequestHttp(http: OkHttpClient) {
    private val http = http.newBuilder().followRedirects(false).followSslRedirects(false).build()

    /** Writes: always on a fresh connection, so they can't fail on (and be repeated for) a stale pooled one. */
    private val writes by lazy { this.http.newBuilder().connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS)).build() }

    /** A body OkHttp may send only once: a request that reached the server is never repeated. */
    private class OnceBody(text: String) : RequestBody() {
        private val bytes = text.encodeToByteArray()
        override fun contentType() = JSON
        override fun contentLength() = bytes.size.toLong()
        override fun isOneShot() = true
        override fun writeTo(sink: BufferedSink) { sink.write(bytes) }
    }

    class Answer(val text: HttpText, val cookie: String?)

    suspend fun send(url: HttpUrl, auth: RequestAuth?, asUser: Int?, method: String = "GET", body: JsonObject? = null): Answer {
        val b = Request.Builder().url(url).header("Accept", "application/json")
        when (auth) {
            is RequestAuth.Session -> b.header("Cookie", "$COOKIE=${auth.cookie}")
            is RequestAuth.ApiKey -> {
                b.header("X-API-Key", auth.key)
                asUser?.let { b.header("X-API-User", it.toString()) }
            }
            null -> {}
        }
        b.method(method, if (method == "POST") OnceBody((body ?: JsonObject(emptyMap())).toString()) else null)
        return (if (method == "GET") http else writes).newCall(b.build()).await().use { r ->
            withContext(Dispatchers.IO) {
                val cookie = r.headers("Set-Cookie").firstNotNullOfOrNull { c ->
                    c.substringBefore(';').takeIf { it.startsWith("$COOKIE=") }?.substringAfter('=')?.takeIf { it.isNotBlank() }
                }
                Answer(HttpText(r.code, r.limitedBody()), cookie)
            }
        }
    }

    /** [send] that must succeed: refusals become [RequestException]s in plain words. */
    suspend fun ok(url: HttpUrl, auth: RequestAuth?, asUser: Int?, method: String = "GET", body: JsonObject? = null): String {
        val r = guarded { send(url, auth, asUser, method, body) }.text
        // 202 = the server took the call but created nothing
        if (!r.isSuccessful || r.code == 202) throw RequestException(r.code, RequestRules.errorText(r.code, RequestParser.message(r.text)))
        return r.text
    }

    companion object {
        const val COOKIE = "connect.sid"
        private val JSON = "application/json".toMediaType()

        /** Network failures in plain words (a blocked cleartext address says so). */
        suspend fun <T> guarded(block: suspend () -> T): T = runSuspendCatching { block() }.getOrElse { e ->
            throw when {
                e is RequestException -> e
                e is IOException && e.message.orEmpty().startsWith("Blocked cleartext") ->
                    RequestException(0, "This address isn't on your home network, so it needs https://.")
                else -> RequestException(0, RequestRules.UNREACHABLE)
            }
        }

        fun url(base: String, path: String, extra: HttpUrl.Builder.() -> Unit = {}): HttpUrl = base.apiUrl("api/v1/$path", extra)
    }
}

/** Finding a request server and signing in to it. */
class RequestSignIn(client: OkHttpClient = Http.client) {
    private val http = RequestHttp(client)

    /** What was typed → addresses to try, best first ("nas" → http://nas:5055, http://nas). */
    fun candidates(typed: String): List<String> {
        val t = typed.trim().trimUrl().removeSuffix("/api/v1").trimUrl()
        if (t.isEmpty()) return emptyList()
        val schemes = if (t.contains("://")) listOf(t) else listOf("http://$t", "https://$t")
        return schemes.mapNotNull { it.toHttpUrlOrNull() }.filter { it.username.isEmpty() && it.password.isEmpty() && it.query == null }
            .flatMap { u ->
                val explicit = Regex("^(?:https?://)?(?:\\[[^]]+]|[^/:]+):\\d+").containsMatchIn(t)
                val plain = u.newBuilder().fragment(null).build()
                if (explicit || u.isHttps || u.encodedPath != "/") listOf(plain) else listOf(plain.newBuilder().port(DEFAULT_PORT).build(), plain)
            }.map { it.toString().trimUrl() }.distinct()
    }

    /** The request server at the typed address. */
    suspend fun find(typed: String): Result<RequestServerInfo> = runSuspendCatching {
        val urls = candidates(typed)
        if (urls.isEmpty()) throw RequestException(0, "Enter the address of your request server.")
        var last: RequestException? = null
        for (u in urls) {
            val r = runSuspendCatching { probe(u) }
            r.getOrNull()?.let { return@runSuspendCatching it }
            val e = r.exceptionOrNull() as? RequestException ?: RequestException(0, RequestRules.UNREACHABLE)
            // an answer (wrong server, redirect, setup) says more than "unreachable"
            if (last == null || last.code == 0 && e.code != 0) last = e
        }
        throw last!!
    }

    private suspend fun probe(url: String): RequestServerInfo = RequestHttp.guarded {
        val status = http.send(RequestHttp.url(url, "status"), null, null).text
        if (status.code in 300..399) throw RequestException(status.code, "This address sends LumenPlay on to another one. Enter the final address (often https://…).")
        if (!status.isSuccessful) throw RequestException(status.code, NOT_ONE)
        val public = http.send(RequestHttp.url(url, "settings/public"), null, null).text
        val info = if (public.isSuccessful) runCatching { RequestParser.info(url, status.text, public.text) }.getOrNull() else null
        if (info == null) throw RequestException(public.code, NOT_ONE)
        if (!RequestParser.initialized(public.text)) throw RequestException(public.code, "This request server isn't set up yet. Finish its setup in a browser first.")
        info
    }

    /** POST /auth/plex: the server checks the plex.tv account itself. */
    suspend fun withPlex(info: RequestServerInfo, plexToken: String): Result<RequestConnection> =
        session(info, "auth/plex", buildJsonObject { put("authToken", plexToken) })

    /** POST /auth/jellyfin (Jellyfin and Emby). */
    suspend fun withMediaServer(info: RequestServerInfo, user: String, password: String): Result<RequestConnection> =
        session(info, "auth/jellyfin", buildJsonObject { put("username", user.trim()); put("password", password) })

    /** POST /auth/local. */
    suspend fun withLocal(info: RequestServerInfo, email: String, password: String): Result<RequestConnection> =
        session(info, "auth/local", buildJsonObject { put("email", email.trim()); put("password", password) })

    /**
     * Jellyfin Quick Connect through the request server: it starts one, [approve] lets the code in
     * with LumenPlay's own Jellyfin sign-in, and the server signs that user in. No password.
     * Older servers don't have it: [NO_QUICK_CONNECT].
     */
    suspend fun withQuickConnect(info: RequestServerInfo, approve: suspend (code: String) -> String?): Result<RequestConnection> = runSuspendCatching {
        val start = RequestHttp.guarded { http.send(RequestHttp.url(info.url, "auth/jellyfin/quickconnect/initiate"), null, null, "POST") }.text
        val o = if (start.isSuccessful) runCatching { Js.parseObject(start.text) }.getOrNull() else null
        val code = o?.str("code")
        val secret = o?.str("secret")
        if (code == null || secret == null) throw RequestException(start.code, NO_QUICK_CONNECT)
        approve(code)?.let { throw RequestException(0, it) }
        val check = http.ok(RequestHttp.url(info.url, "auth/jellyfin/quickconnect/check") { addQueryParameter("secret", secret) }, null, null)
        if (Js.parseObject(check).bool("authenticated") != true) throw RequestException(0, "Jellyfin didn't confirm the sign-in. Try again.")
        session(info, "auth/jellyfin/quickconnect/authenticate", buildJsonObject { put("secret", secret) }).getOrThrow()
    }

    private suspend fun session(info: RequestServerInfo, path: String, body: JsonObject): Result<RequestConnection> = runSuspendCatching {
        val r = RequestHttp.guarded { http.send(RequestHttp.url(info.url, path), null, null, "POST", body) }
        if (!r.text.isSuccessful) throw RequestException(r.text.code, signInError(r.text.code, RequestParser.message(r.text.text), local = path == "auth/local"))
        val cookie = r.cookie ?: throw RequestException(r.text.code, "The request server didn't start a session.")
        val auth = RequestAuth.Session(cookie)
        RequestConnection(info, RequestParser.user(http.ok(RequestHttp.url(info.url, "auth/me"), auth, null)), auth)
    }

    /** Who [key] can make requests as (GET /user); the server's own admin first. */
    suspend fun usersFor(info: RequestServerInfo, key: String): Result<List<RequestUser>> = runSuspendCatching {
        val auth = RequestAuth.ApiKey(key.trim())
        if (auth.key.isEmpty() || auth.key.any { it.code !in 33..126 }) throw RequestException(0, WRONG_KEY)
        val r = RequestHttp.guarded { http.send(RequestHttp.url(info.url, "user") { addQueryParameter("take", "100") }, auth, null) }.text
        if (r.code == 401 || r.code == 403) throw RequestException(r.code, WRONG_KEY)
        if (!r.isSuccessful) throw RequestException(r.code, RequestRules.errorText(r.code, RequestParser.message(r.text)))
        RequestParser.users(r.text).sortedBy { it.id }.ifEmpty { throw RequestException(r.code, "The request server has no users yet.") }
    }

    fun withApiKey(info: RequestServerInfo, key: String, user: RequestUser) = RequestConnection(info, user, RequestAuth.ApiKey(key.trim()))

    companion object {
        const val DEFAULT_PORT = 5055
        const val NOT_ONE = "There is no Seerr, Jellyseerr or Overseerr at this address."
        const val NO_QUICK_CONNECT = "This request server can't sign you in without a password. Use your username and password."
        const val WRONG_KEY = "The request server doesn't accept this API key."

        /** A refused sign-in in plain words. */
        fun signInError(code: Int, message: String?, local: Boolean = false): String {
            val m = message.orEmpty()
            return when {
                "csrf" in m.lowercase() -> RequestRules.errorText(code, m)
                m == "INVALID_CREDENTIALS" || code == 401 -> "Wrong username or password."
                m == "CONNECTION_ERROR" || m == "INVALID_URL" -> "The request server can't reach its media server right now."
                code == 403 && local -> "Wrong email or password." // (the server says no more than "Access denied.")
                code == 403 -> "The request server doesn't let this account in. Its admin has to add you first."
                m.contains("disabled", ignoreCase = true) -> "The request server has this way of signing in turned off."
                m.isNotEmpty() && m.contains(' ') -> "The request server says: ${m.take(160)}"
                else -> "The request server answered with an error (HTTP $code)."
            }
        }
    }
}

/** What LumenPlay asks a connected request server: [RequestClient], or the demo mode's made-up one. */
interface RequestBackend {
    val connection: RequestConnection
    suspend fun search(query: String): Result<List<MediaItem>>
    suspend fun trending(): Result<List<MediaItem>>
    suspend fun details(ref: RequestRef): Result<RequestTitle>
    suspend fun mine(): Result<List<MyRequest>>
    suspend fun quotas(): Result<RequestQuotas>
    suspend fun request(title: RequestTitle, seasons: List<Int>, is4k: Boolean): Result<Unit>
    suspend fun cancel(requestId: Int): Result<Unit>
    suspend fun refreshed(): Result<RequestConnection>
    suspend fun signOut()
}

/** Calls to one connected request server. */
class RequestClient(override val connection: RequestConnection, client: OkHttpClient = Http.client) : RequestBackend {
    private val http = RequestHttp(client)
    private val info get() = connection.info
    private val user get() = connection.user

    /** Titles of "My requests" already looked up (its list only has ids). */
    private val known = ConcurrentHashMap<RequestRef, MediaItem>()
    private val lookups = Semaphore(LOOKUPS_AT_ONCE)

    private suspend fun get(path: String, extra: HttpUrl.Builder.() -> Unit = {}): String =
        http.ok(RequestHttp.url(info.url, path, extra), connection.auth, user.id)

    private suspend fun <T> parsed(text: String, parse: (String) -> T): T = withContext(Dispatchers.Default) {
        runCatching { parse(text) }.getOrElse { throw RequestException(0, "The request server sent an answer LumenPlay doesn't understand.") }
    }

    override suspend fun search(query: String): Result<List<MediaItem>> = runSuspendCatching {
        // encoded in full: the server refuses reserved characters ("Mission: Impossible") as they are
        parsed(get("search") { addEncodedQueryParameter("query", encodeQuery(query.trim())); addQueryParameter("page", "1") }) { RequestParser.titles(it, info.seerr) }
    }

    override suspend fun trending(): Result<List<MediaItem>> = runSuspendCatching {
        parsed(get("discover/trending") { addQueryParameter("page", "1") }) { RequestParser.titles(it, info.seerr) }
    }

    override suspend fun details(ref: RequestRef): Result<RequestTitle> = runSuspendCatching {
        parsed(get("${ref.apiType}/${ref.tmdbId}")) { RequestParser.details(it, ref, info) }.also { known[ref] = it.item }
    }

    /** The user's own requests, newest first, each with its title (looked up once per session). */
    override suspend fun mine(): Result<List<MyRequest>> = runSuspendCatching {
        val list = parsed(get("request") {
            addQueryParameter("take", MINE_LIMIT.toString()); addQueryParameter("skip", "0"); addQueryParameter("filter", "all")
            addQueryParameter("sort", "added"); addQueryParameter("requestedBy", user.id.toString())
        }) { RequestParser.requests(it) }
        coroutineScope {
            list.map { l ->
                async {
                    val item = known[l.ref] ?: lookups.withPermit { details(l.ref).getOrNull()?.item } ?: return@async null
                    val state = RequestRules.requestState(l.entry.status, l.mediaStatus)
                    MyRequest(l.entry.id, item.copy(request = state), state, l.entry.is4k, l.entry.seasons, RequestRules.cancellable(l.entry, user))
                }
            }.awaitAll().filterNotNull()
        }
    }

    override suspend fun quotas(): Result<RequestQuotas> = runSuspendCatching { parsed(get("user/${user.id}/quota"), RequestParser::quotas) }

    /**
     * POST /request — a real action: the server may start a download. Sent once, never retried
     * (RequestHttp: writes use a one-shot body).
     */
    override suspend fun request(title: RequestTitle, seasons: List<Int>, is4k: Boolean): Result<Unit> = runSuspendCatching {
        val body = buildJsonObject {
            put("mediaType", title.ref.apiType)
            put("mediaId", title.ref.tmdbId)
            put("is4k", is4k)
            if (title.ref.isTv) {
                title.item.ids.tvdb?.toIntOrNull()?.let { put("tvdbId", it) }
                put("seasons", buildJsonArray { seasons.sorted().forEach { add(JsonPrimitive(it)) } })
            }
        }
        http.ok(RequestHttp.url(info.url, "request"), connection.auth, user.id, "POST", body)
        Unit
    }

    /** DELETE /request/{id}. */
    override suspend fun cancel(requestId: Int): Result<Unit> = runSuspendCatching {
        val r = RequestHttp.guarded { http.send(RequestHttp.url(info.url, "request/$requestId"), connection.auth, user.id, "DELETE") }.text
        // already gone = what the user wanted
        if (!r.isSuccessful && r.code != 404) throw RequestException(r.code, RequestRules.errorText(r.code, RequestParser.message(r.text)))
    }

    /** The account as it is now (permissions may have changed) and the server's switches. */
    override suspend fun refreshed(): Result<RequestConnection> = runSuspendCatching {
        val now = RequestSignInInfo.read(http, info)
        val u = RequestParser.user(get("auth/me"))
        connection.copy(info = now, user = u)
    }

    /** Ends the session on the server too (an API key has none). */
    override suspend fun signOut() {
        if (connection.viaApiKey) return
        runSuspendCatching { http.send(RequestHttp.url(info.url, "auth/logout"), connection.auth, null, "POST") }
    }

    companion object {
        const val MINE_LIMIT = 40
        private const val LOOKUPS_AT_ONCE = 4

        /** RFC 3986 unreserved characters stay, everything else is %XX (JS encodeURIComponent + !'()*). */
        fun encodeQuery(q: String): String = buildString {
            for (b in q.encodeToByteArray()) {
                val c = (b.toInt() and 0xFF)
                val ch = c.toChar()
                if (c < 128 && (ch.isLetterOrDigit() || ch in "-_.~")) append(ch) else append('%').append(c.toString(16).uppercase().padStart(2, '0'))
            }
        }
    }
}

private object RequestSignInInfo {
    suspend fun read(http: RequestHttp, info: RequestServerInfo): RequestServerInfo {
        val status = http.ok(RequestHttp.url(info.url, "status"), null, null)
        val public = http.ok(RequestHttp.url(info.url, "settings/public"), null, null)
        return RequestParser.info(info.url, status, public)
    }
}
