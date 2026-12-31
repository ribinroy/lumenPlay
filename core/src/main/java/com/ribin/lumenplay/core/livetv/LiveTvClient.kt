package com.ribin.lumenplay.core.livetv

import com.ribin.lumenplay.core.ClientIdentity
import com.ribin.lumenplay.core.jellyfin.JellyfinParser
import com.ribin.lumenplay.core.jellyfinHeaders
import com.ribin.lumenplay.core.model.Artwork
import com.ribin.lumenplay.core.model.JellyfinSession
import com.ribin.lumenplay.core.model.Page
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.net.Http
import com.ribin.lumenplay.core.net.HttpStatusException
import com.ribin.lumenplay.core.net.allPages
import com.ribin.lumenplay.core.net.apiUrl
import com.ribin.lumenplay.core.net.fetch
import com.ribin.lumenplay.core.net.runSuspendCatching
import com.ribin.lumenplay.core.net.trimUrl
import com.ribin.lumenplay.core.playback.JellyfinPlaybackParser
import com.ribin.lumenplay.core.playback.UrlSafety
import com.ribin.lumenplay.core.util.CoreLog
import com.ribin.lumenplay.core.util.Js
import com.ribin.lumenplay.core.util.arr
import com.ribin.lumenplay.core.util.bool
import com.ribin.lumenplay.core.util.int
import com.ribin.lumenplay.core.util.obj
import com.ribin.lumenplay.core.util.objects
import com.ribin.lumenplay.core.util.str
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/** What the device can decode from a live HLS stream (the server converts the rest). */
data class LiveCaps(val hevc: Boolean = false, val eac3: Boolean = false, val ac3: Boolean = true, val maxBitrateKbps: Int = 40_000)

/** Pure Jellyfin / Emby Live TV JSON → model (web port: tv/web/src/live/api.ts). */
object LiveParser {
    /** `Policy.EnableLiveTvAccess`: the admin's switch for this user. */
    fun access(userJson: String): Boolean = Js.parseObject(userJson).obj("Policy")?.bool("EnableLiveTvAccess") == true

    fun total(json: String): Int = Js.parseObject(json).let { it.int("TotalRecordCount") ?: it.arr("Items")?.size ?: 0 }

    fun channels(json: String, server: Server, start: Int = 0): Page<LiveChannel> {
        val o = Js.parseObject(json)
        val rows = o.arr("Items")?.objects().orEmpty()
        return Page(rows.mapNotNull { channel(it, server) }, start, o.int("TotalRecordCount") ?: (start + rows.size), rows.size)
    }

    private fun channel(o: JsonObject, server: Server): LiveChannel? {
        val id = o.str("Id") ?: return null
        if (o.str("ChannelType") == "Radio" || o.str("MediaType") == "Audio") return null
        return LiveChannel(
            server = server, id = id, name = o.str("Name") ?: return null,
            number = o.str("ChannelNumber") ?: o.str("Number"),
            logo = o.obj("ImageTags")?.str("Primary")?.let { Artwork("/Items/$id/Images/Primary", it) },
            favorite = o.obj("UserData")?.bool("IsFavorite") == true,
            now = o.obj("CurrentProgram")?.let { program(it, id) },
        )
    }

    fun programs(json: String): List<LiveProgram> = Js.parseObject(json).arr("Items")?.objects().orEmpty().mapNotNull { program(it, null) }

    private fun program(o: JsonObject, channel: String?): LiveProgram? {
        val start = JellyfinParser.isoMillis(o.str("StartDate")) ?: return null
        val end = JellyfinParser.isoMillis(o.str("EndDate")) ?: return null
        return LiveProgram(
            id = o.str("Id") ?: "$start", channelId = o.str("ChannelId") ?: channel ?: return null,
            title = o.str("Name") ?: return null, startMs = start, endMs = end,
            episodeTitle = o.str("EpisodeTitle"), overview = o.str("Overview"),
        )
    }

    fun guideEnd(json: String): Long? = JellyfinParser.isoMillis(Js.parseObject(json).str("EndDate"))

    /**
     * PlaybackInfo's answer. A stream that was opened but has no playlist for us comes back with an
     * empty [LiveStream.url]: it still holds the tuner, so the caller has to release it.
     */
    fun stream(json: String, session: JellyfinSession, channel: LiveChannel): LiveStream {
        val o = Js.parseObject(json)
        val src = o.arr("MediaSources")?.objects()?.firstOrNull() ?: throw LiveTvException(refusal(o.str("ErrorCode")))
        val parsed = JellyfinPlaybackParser.source(src, 0, channel.id, o)
        return LiveStream(
            session = session, channel = channel,
            url = src.str("TranscodingUrl")?.let { resolve(session.baseUrl, it) }.orEmpty(),
            mediaSourceId = parsed.id, playSessionId = o.str("PlaySessionId").orEmpty(), liveStreamId = src.str("LiveStreamId"),
            // index −1: the server hasn't looked into the stream (M3U sources), nothing to pick by
            audio = parsed.audio.filter { (it.serverIndex ?: -1) >= 0 },
            subtitles = parsed.subtitles.filter { (it.serverIndex ?: -1) >= 0 },
        )
    }

    private fun refusal(code: String?): String = when (code) {
        "NotAllowed" -> "This account may not watch this channel."
        "RateLimitExceeded" -> "Too many streams are open for this account."
        else -> "The server has no stream for this channel."
    }

    /** `/videos/…?api_key=…` → absolute, without the token; another host's address is refused. */
    private fun resolve(baseUrl: String, path: String): String? {
        val base = baseUrl.trimUrl()
        val url = runCatching { (if (path.startsWith("/")) base + path else path).toHttpUrl() }.getOrNull() ?: return null
        val b = base.toHttpUrl()
        return if (url.host != b.host || url.port != b.port || url.scheme != b.scheme) null else UrlSafety.strip(url).toString()
    }
}

/**
 * Live TV on Jellyfin and Emby (the same REST API): access, channels, guide, and a stream's whole
 * life. Watching always goes through the server's HLS: it keeps what was sent since tuning in
 * (pause and rewind), and it frees the tuner by itself when the app vanishes.
 *
 * Endpoints: Jellyfin LiveTvController, MediaInfoController (PlaybackInfo with AutoOpenLiveStream,
 * LiveStreams/Close), PlaystateController; Emby dev.emby.media LiveTvService / MediaInfoService.
 */
class LiveTvClient(
    private val identity: ClientIdentity,
    private val http: OkHttpClient = Http.client,
) {
    /** Tuning can take a while (lock on, first picture); the open must not be given up early. */
    private val tuning by lazy { http.newBuilder().callTimeout(75, TimeUnit.SECONDS).readTimeout(75, TimeUnit.SECONDS).build() }

    /** Does the server offer Live TV to this user: allowed, and at least one channel. */
    suspend fun available(s: JellyfinSession): Result<Boolean> = runSuspendCatching {
        get(s, "Users/${s.userId}", LiveParser::access) &&
            get(s, "LiveTv/Channels", LiveParser::total) { channelQuery(s); addQueryParameter("Limit", "1") } > 0
    }.onFailure { CoreLog.w(TAG, "availability", it) }

    /** Every TV channel (no radio), sorted ([LiveGuide.sortChannels]). */
    suspend fun channels(s: JellyfinSession): Result<List<LiveChannel>> = runSuspendCatching {
        LiveGuide.sortChannels(allPages(CHANNEL_PAGE, MAX_CHANNELS) { start, size ->
            get(s, "LiveTv/Channels", { LiveParser.channels(it, s.server, start) }) {
                channelQuery(s)
                addQueryParameter("StartIndex", start.toString())
                addQueryParameter("Limit", size.toString())
                addQueryParameter("AddCurrentProgram", "false")
            }
        })
    }.onFailure { CoreLog.w(TAG, "channels", it) }

    /** Home's "On now": the favourite channels first, each with its current programme. */
    suspend fun onNow(s: JellyfinSession, limit: Int = 30): Result<List<LiveChannel>> = runSuspendCatching {
        if (!get(s, "Users/${s.userId}", LiveParser::access)) return@runSuspendCatching emptyList()
        suspend fun list(favorites: Boolean) = get(s, "LiveTv/Channels", { LiveParser.channels(it, s.server).items }) {
            channelQuery(s)
            if (favorites) addQueryParameter("IsFavorite", "true")
            addQueryParameter("Limit", limit.toString())
            addQueryParameter("AddCurrentProgram", "true")
            addQueryParameter("Fields", "CurrentProgram,Overview")
        }
        LiveGuide.sortChannels((list(true) + list(false)).distinctBy { it.id }).take(limit)
    }.onFailure { CoreLog.w(TAG, "on now", it) }

    /** What [channelIds] show between [fromMs] and [toMs] (anything overlapping it). */
    suspend fun programs(s: JellyfinSession, channelIds: List<String>, fromMs: Long, toMs: Long): Result<List<LiveProgram>> = runSuspendCatching {
        get(s, "LiveTv/Programs", LiveParser::programs) {
            addQueryParameter("UserId", s.userId)
            addQueryParameter("ChannelIds", channelIds.joinToString(","))
            addQueryParameter("MinEndDate", iso(fromMs))
            addQueryParameter("MaxStartDate", iso(toMs))
            addQueryParameter("SortBy", "StartDate")
            addQueryParameter("Fields", "Overview")
            addQueryParameter("EnableImages", "false")
            addQueryParameter("EnableUserData", "false")
            addQueryParameter("EnableTotalRecordCount", "false")
        }
    }.onFailure { CoreLog.w(TAG, "programs", it) }

    /** Where the server's guide ends; null when it doesn't say. */
    suspend fun guideEnd(s: JellyfinSession): Long? = runSuspendCatching { get(s, "LiveTv/GuideInfo", LiveParser::guideEnd) }.getOrNull()

    // ── A stream's life ──

    /**
     * Tune: the server opens the channel and answers with an HLS playlist. Whoever calls this
     * must wait for the answer (a dropped request leaves the tuner on) — [LiveTuner] does.
     * The start is reported right away: newer servers only close what was reported.
     */
    suspend fun open(s: JellyfinSession, channel: LiveChannel, caps: LiveCaps): Result<LiveStream> = runSuspendCatching {
        val body = buildJsonObject {
            put("UserId", s.userId)
            put("AutoOpenLiveStream", true)
            put("DeviceProfile", profile(caps))
        }
        val url = s.baseUrl.apiUrl("Items/${channel.id}/PlaybackInfo") {
            addQueryParameter("UserId", s.userId)
            // Emby reads these from the query
            if (s.server.kind == ServerKind.EMBY) {
                addQueryParameter("AutoOpenLiveStream", "true")
                addQueryParameter("IsPlayback", "true")
                addQueryParameter("MaxStreamingBitrate", (caps.maxBitrateKbps * 1000L).toString())
            }
        }
        val stream = try {
            tuning.fetch(post(s, url, body)) { LiveParser.stream(it, s, channel) }
        } catch (e: HttpStatusException) {
            throw if (e.code >= 500) LiveTvException(TUNE_FAILED) else e
        }
        if (stream.url.isEmpty()) {
            release(stream)
            throw LiveTvException("The server can't convert this channel for this device.")
        }
        report(stream, "Sessions/Playing")
        stream
    }.onFailure { CoreLog.w(TAG, "open", it) }

    /** Every few seconds while watching, paused too: the server's sign of life. */
    suspend fun progress(stream: LiveStream): Boolean = report(stream, "Sessions/Playing/Progress")

    /**
     * Give the tuner back. The stop report closes the live stream; only when the server didn't take
     * it, the stream is closed directly — never both, the server counts the closes per viewer.
     */
    suspend fun release(stream: LiveStream) {
        endEncoding(stream)
        repeat(RELEASE_TRIES) { n ->
            if (n > 0) delay(1_500L * n)
            if (report(stream, "Sessions/Playing/Stopped")) return
            if (close(stream)) return
        }
        CoreLog.w(TAG, "the live stream could not be closed")
    }

    /**
     * [stream] with another audio or (burned in) subtitle track: the same tuner, a new playlist.
     * The old conversion is ended by the caller once the new one plays ([endEncoding]).
     */
    suspend fun switchTracks(stream: LiveStream, audioIndex: Int?, subtitleIndex: Int?, newSession: String): LiveStream {
        val url = stream.url.toHttpUrl().newBuilder().apply {
            set("AudioStreamIndex", audioIndex?.toString())
            set("SubtitleStreamIndex", subtitleIndex?.toString())
            set("SubtitleMethod", if (subtitleIndex != null) "Encode" else null)
            set("PlaySessionId", newSession)
            // a burned-in picture can't be copied
            if (subtitleIndex != null) set("AllowVideoStreamCopy", "false") else removeAll("AllowVideoStreamCopy")
        }.build().toString()
        val next = stream.copy(url = url, playSessionId = newSession, audioIndex = audioIndex, subtitleIndex = subtitleIndex)
        report(next, "Sessions/Playing")
        return next
    }

    /** Ends the server's conversion (not the tuner). */
    suspend fun endEncoding(stream: LiveStream) {
        val url = stream.session.baseUrl.apiUrl("Videos/ActiveEncodings") {
            addQueryParameter("DeviceId", identity.deviceId)
            addQueryParameter("PlaySessionId", stream.playSessionId)
        }
        runSuspendCatching { http.fetch(request(stream.session, url).delete().build()) { } }
    }

    private suspend fun close(stream: LiveStream): Boolean {
        val id = stream.liveStreamId ?: return true
        val url = stream.session.baseUrl.apiUrl("LiveStreams/Close") {
            addQueryParameter("LiveStreamId", id)
            addQueryParameter("PlaySessionId", stream.playSessionId)
        }
        return runSuspendCatching { http.fetch(post(stream.session, url, null)) { } }.isSuccess
    }

    private suspend fun report(stream: LiveStream, path: String): Boolean {
        // no position: a channel has nothing to resume, and none must be stored for it.
        // Always "paused": for a playing session the server reports progress to itself every second,
        // which would keep the tuner on for minutes after the app was killed. Paused, the
        // conversion ends a minute after our last request and the tuner is free.
        val body = buildJsonObject {
            put("ItemId", stream.channel.id)
            put("MediaSourceId", stream.mediaSourceId)
            put("PlaySessionId", stream.playSessionId)
            stream.liveStreamId?.let { put("LiveStreamId", it) }
            put("IsPaused", true)
            put("CanSeek", true)
            put("PlayMethod", "Transcode")
        }
        return runSuspendCatching { http.fetch(post(stream.session, stream.session.baseUrl.apiUrl(path), body)) { } }
            .onFailure { CoreLog.w(TAG, path, it) }.isSuccess
    }

    private suspend fun <T> get(s: JellyfinSession, path: String, parse: (String) -> T, query: HttpUrl.Builder.() -> Unit = {}): T =
        http.fetch(request(s, s.baseUrl.apiUrl(path, query)).get().build(), parse = parse)

    private fun post(s: JellyfinSession, url: HttpUrl, body: JsonObject?): Request =
        request(s, url).post(body?.toString().orEmpty().toRequestBody("application/json".toMediaType())).build()

    private fun request(s: JellyfinSession, url: HttpUrl) = Request.Builder().url(url).jellyfinHeaders(identity, s.token, s.server.kind)

    private fun HttpUrl.Builder.channelQuery(s: JellyfinSession) {
        addQueryParameter("UserId", s.userId)
        addQueryParameter("Type", "TV")
    }

    private fun HttpUrl.Builder.removeAll(name: String) = build().queryParameterNames.filter { it.equals(name, ignoreCase = true) }.forEach { removeAllQueryParameters(it) }

    private fun HttpUrl.Builder.set(name: String, value: String?) {
        removeAll(name)
        if (value != null) addQueryParameter(name, value)
    }

    companion object {
        private const val TAG = "LiveTv"
        private const val CHANNEL_PAGE = 500
        private const val MAX_CHANNELS = 5_000
        private const val RELEASE_TRIES = 3

        /** Jellyfin answers a busy tuner and a dead channel with the same bare 500. */
        const val TUNE_FAILED = "The server couldn't tune in: every tuner may be in use, or the channel has no signal."

        private fun iso(ms: Long): String = java.time.Instant.ofEpochMilli(ms).toString()

        /** Only HLS: picture and sound are copied when the device takes them, else converted. */
        internal fun profile(c: LiveCaps): JsonObject = buildJsonObject {
            put("MaxStreamingBitrate", c.maxBitrateKbps * 1000L)
            putJsonArray("DirectPlayProfiles") { }
            putJsonArray("TranscodingProfiles") {
                addJsonObject {
                    put("Type", "Video")
                    put("Context", "Streaming")
                    put("Protocol", "hls")
                    put("Container", "ts")
                    put("VideoCodec", if (c.hevc) "h264,hevc" else "h264")
                    put("AudioCodec", listOfNotNull("aac", "ac3".takeIf { c.ac3 }, "eac3".takeIf { c.eac3 }).joinToString(","))
                    put("MaxAudioChannels", "6")
                    put("MinSegments", 1)
                    put("BreakOnNonKeyFrames", true)
                }
            }
            putJsonArray("SubtitleProfiles") {
                listOf("dvbsub", "dvdsub", "pgssub").forEach { f -> addJsonObject { put("Format", f); put("Method", "Encode") } }
            }
            putJsonArray("CodecProfiles") { }
            putJsonArray("ContainerProfiles") { }
        }
    }
}
