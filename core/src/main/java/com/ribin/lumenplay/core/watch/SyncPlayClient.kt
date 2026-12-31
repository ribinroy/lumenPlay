package com.ribin.lumenplay.core.watch

import com.ribin.lumenplay.core.ClientIdentity
import com.ribin.lumenplay.core.jellyfinHeaders
import com.ribin.lumenplay.core.model.JellyfinSession
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.net.Http
import com.ribin.lumenplay.core.net.apiUrl
import com.ribin.lumenplay.core.net.fetch
import com.ribin.lumenplay.core.net.runSuspendCatching
import com.ribin.lumenplay.core.util.Js
import com.ribin.lumenplay.core.util.arr
import com.ribin.lumenplay.core.util.objects
import com.ribin.lumenplay.core.util.str
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToLong

/** The socket of one group membership. */
interface GroupSocket {
    fun keepAlive()
    fun close()
}

/** Called on any thread. */
interface SocketEvents {
    /** Connected: the server has tied the socket to this device's session; say something every [everyMs]. */
    fun open(everyMs: Long)

    /** Any word from the server ([m] null: not about groups). */
    fun message(m: GroupMessage?)

    /** Gone (refused or dropped). Said once; not after [GroupSocket.close]. */
    fun down()
}

/** What [WatchTogether] needs of a server ([SyncPlayClient]; the demo and tests have their own). */
interface GroupClient {
    val serverId: String
    val userName: String
    suspend fun access(): GroupAccess
    suspend fun groups(): List<GroupInfo>

    /** When the server got the request and answered it (its clock, epoch ms). */
    suspend fun time(): Pair<Double, Double>
    suspend fun create(name: String)
    suspend fun join(groupId: String)
    suspend fun leave()
    suspend fun setQueue(ids: List<String>, startMs: Double)
    suspend fun setItem(playlistItemId: String)
    suspend fun next(playlistItemId: String)
    suspend fun pause()
    suspend fun unpause()
    suspend fun seek(posMs: Double)
    suspend fun ping(ms: Long)
    suspend fun report(ready: Boolean, serverNow: Double, posMs: Double, playing: Boolean, playlistItemId: String)

    /** The ids of [episodeId] and the episodes after it; just itself when the server can't say. */
    suspend fun episodesFrom(seriesId: String, episodeId: String): List<String>
    fun connect(events: SocketEvents): GroupSocket
}

/**
 * One Jellyfin server's SyncPlay: the REST calls and the WebSocket (web
 * src/watchTogether/client.ts). Both send the same `Authorization` header, so the server ties the
 * group to the one session (app + device id) that holds the socket — and the token is never in
 * an address. OkHttp runs no network interceptors for a WebSocket (TokenRedirectGuard would not
 * see a redirect), so this one follows none; the application-level cleartext guard applies.
 */
class SyncPlayClient(
    private val identity: ClientIdentity,
    private val session: JellyfinSession,
    override val userName: String,
    private val http: OkHttpClient = Http.client,
) : GroupClient {
    override val serverId: String get() = session.server.id

    private val socketHttp: OkHttpClient by lazy {
        http.newBuilder()
            .followRedirects(false).followSslRedirects(false)
            .callTimeout(0, TimeUnit.MILLISECONDS).readTimeout(0, TimeUnit.MILLISECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .build()
    }

    private fun url(path: String, extra: HttpUrl.Builder.() -> Unit = {}): HttpUrl = session.baseUrl.apiUrl(path, extra)
    private fun request(url: HttpUrl) = Request.Builder().url(url).jellyfinHeaders(identity, session.token, ServerKind.JELLYFIN)
    private suspend fun <T> get(path: String, extra: HttpUrl.Builder.() -> Unit = {}, parse: (String) -> T): T =
        http.fetch(request(url(path, extra)).get().build(), parse = parse)

    private suspend fun post(path: String, body: JsonObjectBuilder.() -> Unit = {}) {
        http.fetch(request(url("SyncPlay/$path")).post(buildJsonObject(body).toString().toRequestBody(JSON)).build()) { }
    }

    override suspend fun access(): GroupAccess = get("Users/Me") { SyncProtocol.access(Js.parseObject(it)) }

    /** The open groups whose titles this user may all watch (the server leaves out the others). */
    override suspend fun groups(): List<GroupInfo> = get("SyncPlay/List") { t -> Js.parseArray(t).mapNotNull { SyncProtocol.group(it as? JsonObject) } }

    override suspend fun time(): Pair<Double, Double> = get("GetUtcTime") {
        val o = Js.parseObject(it)
        val a = SyncProtocol.serverTime(o.str("RequestReceptionTime"))
        val b = SyncProtocol.serverTime(o.str("ResponseTransmissionTime"))
        if (a == null || b == null) error("GetUtcTime: no time")
        a to b
    }

    override suspend fun create(name: String) = post("New") { put("GroupName", name) }
    override suspend fun join(groupId: String) = post("Join") { put("GroupId", groupId) }
    override suspend fun leave() = post("Leave")
    override suspend fun setQueue(ids: List<String>, startMs: Double) = post("SetNewQueue") {
        putJsonArray("PlayingQueue") { ids.forEach { add(it) } }
        put("PlayingItemPosition", 0)
        put("StartPositionTicks", ticks(startMs))
    }
    override suspend fun setItem(playlistItemId: String) = post("SetPlaylistItem") { put("PlaylistItemId", playlistItemId) }
    override suspend fun next(playlistItemId: String) = post("NextItem") { put("PlaylistItemId", playlistItemId) }
    override suspend fun pause() = post("Pause")
    override suspend fun unpause() = post("Unpause")
    override suspend fun seek(posMs: Double) = post("Seek") { put("PositionTicks", ticks(posMs)) }
    override suspend fun ping(ms: Long) = post("Ping") { put("Ping", ms) }
    override suspend fun report(ready: Boolean, serverNow: Double, posMs: Double, playing: Boolean, playlistItemId: String) =
        post(if (ready) "Ready" else "Buffering") {
            put("When", SyncProtocol.isoTime(serverNow))
            put("PositionTicks", ticks(posMs))
            put("IsPlaying", playing)
            put("PlaylistItemId", playlistItemId)
        }

    override suspend fun episodesFrom(seriesId: String, episodeId: String): List<String> = runSuspendCatching {
        get("Shows/$seriesId/Episodes", {
            addQueryParameter("UserId", session.userId)
            addQueryParameter("StartItemId", episodeId)
            addQueryParameter("Limit", QUEUE_MAX.toString())
        }) { t -> Js.parseObject(t).arr("Items")?.objects().orEmpty().mapNotNull { it.str("Id") } }
    }.getOrDefault(emptyList()).takeIf { it.firstOrNull() == episodeId } ?: listOf(episodeId)

    override fun connect(events: SocketEvents): GroupSocket {
        val over = AtomicBoolean(false)
        val opened = AtomicBoolean(false)
        fun down() { if (over.compareAndSet(false, true)) events.down() }
        val ws = socketHttp.newWebSocket(
            request(url("socket")).get().build(),
            object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) {
                    if (over.get()) return
                    val m = SyncProtocol.message(text)
                    // the server's first word (ForceKeepAlive) comes once the session holds this socket
                    if (opened.compareAndSet(false, true)) {
                        events.open(((m as? GroupMessage.KeepAlive)?.timeoutSec ?: 60).coerceAtLeast(10) * 500L)
                    }
                    events.message(m)
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null); down() }
                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = down()
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = down()
            },
        )
        return object : GroupSocket {
            override fun keepAlive() { if (!ws.send("""{"MessageType":"KeepAlive"}""")) down() }
            override fun close() { over.set(true); if (!ws.close(1000, null)) ws.cancel() }
        }
    }

    private fun ticks(ms: Double): Long = ms.roundToLong() * SYNC_TICKS_PER_MS

    private companion object {
        val JSON = "application/json".toMediaType()

        /** Episodes queued behind the one a group starts with. */
        const val QUEUE_MAX = 100
    }
}
