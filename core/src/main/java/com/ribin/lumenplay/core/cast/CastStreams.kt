package com.ribin.lumenplay.core.cast

import com.ribin.lumenplay.core.ClientIdentity
import com.ribin.lumenplay.core.model.JellyfinSession
import com.ribin.lumenplay.core.model.PlexSession
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.model.ServerSession
import com.ribin.lumenplay.core.net.Http
import com.ribin.lumenplay.core.net.fetch
import com.ribin.lumenplay.core.net.runSuspendCatching
import com.ribin.lumenplay.core.net.trimUrl
import com.ribin.lumenplay.core.playback.AudioTrack
import com.ribin.lumenplay.core.playback.JellyfinStreams
import com.ribin.lumenplay.core.playback.PlayMethod
import com.ribin.lumenplay.core.playback.PlaybackAttempt
import com.ribin.lumenplay.core.playback.PlaybackItem
import com.ribin.lumenplay.core.playback.PlaybackSource
import com.ribin.lumenplay.core.playback.PlexStreams
import com.ribin.lumenplay.core.playback.SubtitleTrack
import com.ribin.lumenplay.core.playback.TranscodeTarget
import com.ribin.lumenplay.core.plexHeaders
import com.ribin.lumenplay.core.util.Js
import com.ribin.lumenplay.core.util.obj
import com.ribin.lumenplay.core.util.str
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/** A WebVTT subtitle the receiver loads next to the stream. */
data class CastTextTrack(val id: Long, val url: String, val language: String?, val name: String?) {
    override fun toString() = "CastTextTrack(id=$id, language=$language, name=$name, url=***)"
}

/**
 * What a sender hands the receiver: the URL (with the server token in its query — a Cast
 * receiver can't send request headers), its type, where to start, the subtitles, and [meta]
 * (rides along as the media's customData, so a sender that reconnects to a running session
 * knows which title to report progress for).
 */
data class CastMedia(
    val url: String,
    val contentType: String,
    val decision: CastDecision,
    val startMs: Long,
    val durationMs: Long?,
    val title: String,
    val subtitle: String?,
    val textTracks: List<CastTextTrack>,
    val meta: CastMeta,
) {
    val hls: Boolean get() = decision.hls

    /** Never log the URLs: they carry the token. */
    override fun toString() = "CastMedia(${decision.method} ${decision.subtitle}, type=$contentType, startMs=$startMs, tracks=${textTracks.size}, url=***)"
}

/** Which title a cast session plays (the receiver keeps it as the media's customData). No token. */
data class CastMeta(
    val serverKey: String,
    val itemId: String,
    val mediaSourceId: String,
    val playSessionId: String,
    val method: PlayMethod,
    val audioIndex: Int? = null,
    val subtitleIndex: Int? = null,
) {
    fun toJson(): String = buildJsonObject {
        put(KEY, buildJsonObject {
            put("server", JsonPrimitive(serverKey))
            put("item", JsonPrimitive(itemId))
            put("source", JsonPrimitive(mediaSourceId))
            put("session", JsonPrimitive(playSessionId))
            put("method", JsonPrimitive(method.name))
            audioIndex?.let { put("audio", JsonPrimitive(it)) }
            subtitleIndex?.let { put("sub", JsonPrimitive(it)) }
        })
    }.toString()

    companion object {
        private const val KEY = "lumenplay"

        /** The meta in a receiver's customData (null: another app's media, or not ours). */
        fun parse(json: String?): CastMeta? = runCatching {
            val o = Js.parseObject(json ?: return null).obj(KEY) ?: return null
            CastMeta(
                serverKey = o.str("server") ?: return null,
                itemId = o.str("item") ?: return null,
                mediaSourceId = o.str("source") ?: return null,
                playSessionId = o.str("session") ?: return null,
                method = PlayMethod.valueOf(o.str("method") ?: return null),
                audioIndex = o["audio"]?.jsonPrimitive?.intOrNull,
                subtitleIndex = o["sub"]?.jsonPrimitive?.intOrNull,
            )
        }.getOrNull()
    }
}

/**
 * Builds what a Cast receiver plays from one of the user's servers: the file itself or the
 * server's HLS ([CastPlan]), with the server token in the query.
 *
 * **Tokens.** The Default Media Receiver fetches the URLs itself and can't send headers, so the
 * token goes in the query (`X-Plex-Token`, Jellyfin `ApiKey` — the only query name Jellyfin
 * accepts with legacy authorisation off —, Emby `api_key`). It travels to the Cast device on
 * the LAN and from there only to the user's own server: every URL is checked to be on the
 * session's own scheme / host / port ([ownServer]). Plex gets a transient token
 * ([plexTransientToken]: `/security/token?type=delegation`, valid ~48 h / until the server
 * restarts) instead of the account's; Jellyfin / Emby's access token is already per device
 * session (revoked when LumenPlay signs out).
 */
object CastStreams {
    /** The transcode target for a receiver: H.264 1080p SDR, stereo AAC. */
    fun target(isLocal: Boolean): TranscodeTarget = TranscodeTarget(
        videoCodecs = listOf("h264"),
        audioCodecs = listOf("aac"),
        maxBitrateKbps = if (isLocal) CastFormats.LAN_BITRATE_KBPS else CastFormats.REMOTE_BITRATE_KBPS,
        maxWidth = CastFormats.MAX_WIDTH,
        maxHeight = CastFormats.MAX_HEIGHT,
        maxAudioChannels = CastFormats.AUDIO_CHANNELS,
        toneMap = true,
    )

    /** The query parameter that carries [kind]'s token. */
    fun tokenParam(kind: ServerKind): String = when (kind) {
        ServerKind.PLEX -> "X-Plex-Token"
        ServerKind.JELLYFIN -> "ApiKey"
        ServerKind.EMBY -> "api_key"
    }

    /** The play method a receiver's [method] amounts to (progress reports name it). */
    fun playMethod(method: CastMethod): PlayMethod = when (method) {
        CastMethod.DIRECT -> PlayMethod.DIRECT_PLAY
        CastMethod.REMUX -> PlayMethod.DIRECT_STREAM
        CastMethod.TRANSCODE -> PlayMethod.TRANSCODE
    }

    fun build(
        session: ServerSession,
        serverKey: String,
        item: PlaybackItem,
        source: PlaybackSource,
        audio: AudioTrack?,
        subtitle: SubtitleTrack?,
        decision: CastDecision,
        startMs: Long,
        playSessionId: String,
        identity: ClientIdentity,
        token: String,
        isLocal: Boolean,
        title: String = item.item.title,
        subtitleLine: String? = null,
    ): CastMedia {
        val base = session.baseUrl
        val itemId = item.item.id
        val kind = session.server.kind
        val attempt = PlaybackAttempt(
            method = playMethod(decision.method),
            copyVideo = decision.method == CastMethod.REMUX,
            copyAudio = decision.copyAudio,
            burnSubtitle = subtitle?.takeIf { decision.subtitle == CastSubtitle.BURN },
            audioPassthrough = false,
            target = target(isLocal),
            reasons = emptyList(),
        )
        val raw: HttpUrl = when (session) {
            is PlexSession -> if (decision.method == CastMethod.DIRECT) {
                (PlexStreams.directPlay(base, source) ?: error("No playable file for this version")).toHttpUrl()
            } else {
                // offset 0: the receiver starts at the resume point itself (a VOD playlist it can seek in)
                PlexStreams.transcode(base, itemId, source, attempt, audio, playSessionId, 0L, isLocal).newBuilder()
                    .addQueryParameter("X-Plex-Client-Identifier", identity.deviceId)
                    .addQueryParameter("X-Plex-Product", identity.product)
                    .addQueryParameter("X-Plex-Version", identity.version)
                    .addQueryParameter("X-Plex-Platform", "Chromecast")
                    .addQueryParameter("X-Plex-Device", "Chromecast")
                    .addQueryParameter("X-Plex-Client-Profile-Extra", PlexStreams.profileExtra(attempt.target))
                    .build()
            }
            is JellyfinSession -> if (decision.method == CastMethod.DIRECT) {
                JellyfinStreams.directPlay(base, itemId, source).toHttpUrl()
            } else {
                JellyfinStreams.hls(base, itemId, source, attempt, audio, playSessionId, identity.deviceId).toHttpUrl()
            }
        }
        val url = withToken(raw, kind, token)
        val tracks = if (session is JellyfinSession && decision.subtitle == CastSubtitle.SIDECAR) {
            listOfNotNull(subtitle?.let { vttTrack(base, kind, itemId, source, it, token) })
        } else emptyList()
        (listOf(url) + tracks.map { it.url }).forEach { require(ownServer(it, base)) { "cast URL off the server's own host" } }
        return CastMedia(
            url = url,
            contentType = if (decision.hls) HLS_TYPE else if (source.container?.lowercase()?.startsWith("webm") == true) "video/webm" else "video/mp4",
            decision = decision,
            startMs = startMs.coerceAtLeast(0L),
            durationMs = source.durationMs ?: item.item.durationMs,
            title = title,
            subtitle = subtitleLine,
            textTracks = tracks,
            meta = CastMeta(
                serverKey = serverKey,
                itemId = itemId,
                mediaSourceId = source.id,
                playSessionId = playSessionId,
                method = attempt.method,
                audioIndex = audio?.serverIndex,
                subtitleIndex = subtitle?.serverIndex?.takeIf { decision.subtitle != CastSubtitle.NONE },
            ),
        )
    }

    /** A Jellyfin / Emby text subtitle converted to WebVTT by the server (embedded or external). */
    fun vttTrack(baseUrl: String, kind: ServerKind, itemId: String, source: PlaybackSource, sub: SubtitleTrack, token: String): CastTextTrack? {
        val idx = sub.serverIndex ?: return null
        if (sub.format.isImage || sub.isLocal) return null
        val url = baseUrl.trimUrl().toHttpUrl().newBuilder()
            .addPathSegments("Videos/$itemId/${source.id}/Subtitles/$idx/0/Stream.vtt")
            .build()
        return CastTextTrack(TEXT_TRACK_ID, withToken(url, kind, token), sub.language, sub.displayTitle ?: sub.title)
    }

    /** True when [url] is on [baseUrl]'s own scheme, host and port (the only place a token may go). */
    fun ownServer(url: String, baseUrl: String): Boolean {
        val u = url.toHttpUrlOrNull() ?: return false
        val b = baseUrl.trimUrl().toHttpUrlOrNull() ?: return false
        return u.scheme == b.scheme && u.host == b.host && u.port == b.port
    }

    private fun withToken(url: HttpUrl, kind: ServerKind, token: String): String =
        url.newBuilder().setQueryParameter(tokenParam(kind), token).build().toString()

    /**
     * A short-lived Plex token for the receiver (`GET /security/token?type=delegation&scope=all`,
     * what Plex's own apps hand a Cast device): null when the server doesn't give one — the caller
     * then uses the session's token.
     */
    suspend fun plexTransientToken(session: PlexSession, identity: ClientIdentity, http: OkHttpClient = Http.client): String? =
        runSuspendCatching {
            val url = session.baseUrl.trimUrl().toHttpUrl().newBuilder()
                .addPathSegments("security/token")
                .addQueryParameter("type", "delegation")
                .addQueryParameter("scope", "all")
                .build()
            http.fetch(Request.Builder().url(url).get().plexHeaders(identity, session.token).build()) { body ->
                Js.parseObject(body).obj("MediaContainer")?.str("token")
            }
        }.getOrNull()?.takeIf { it.isNotBlank() }

    const val HLS_TYPE = "application/x-mpegURL"
    const val TEXT_TRACK_ID = 1L
}
