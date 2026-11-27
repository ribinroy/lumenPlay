package com.ribin.lumenplay.core.playback

import com.ribin.lumenplay.core.ClientIdentity
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.PlexSession
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.net.Http
import com.ribin.lumenplay.core.net.limitedBody
import com.ribin.lumenplay.core.net.trimUrl
import com.ribin.lumenplay.core.plex.PlexClient
import com.ribin.lumenplay.core.plex.PlexParser
import com.ribin.lumenplay.core.prefs.Languages
import com.ribin.lumenplay.core.util.CoreLog
import com.ribin.lumenplay.core.util.Js
import com.ribin.lumenplay.core.util.arr
import com.ribin.lumenplay.core.util.bool
import com.ribin.lumenplay.core.util.int
import com.ribin.lumenplay.core.util.long
import com.ribin.lumenplay.core.util.obj
import com.ribin.lumenplay.core.util.objects
import com.ribin.lumenplay.core.util.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/** Pure Plex JSON → playback model (Media / Part / Stream, Marker, Chapter). */
object PlexPlaybackParser {

    fun item(json: String, server: Server): PlaybackItem? {
        val o = Js.parseObject(json).obj("MediaContainer")?.arr("Metadata")?.objects()?.firstOrNull() ?: return null
        val item = PlexParser.item(o, server) ?: return null
        val sources = o.arr("Media")?.objects().orEmpty().mapIndexedNotNull { i, m -> source(m, i) }
        return PlaybackItem(item, sources, chapters(o, item.durationMs), markers(o))
    }

    fun source(m: JsonObject, index: Int): PlaybackSource? {
        val part = m.arr("Part")?.objects()?.firstOrNull() ?: return null
        val streams = part.arr("Stream")?.objects().orEmpty()
        val v = streams.firstOrNull { it.int("streamType") == 1 }
        var audioOrdinal = 0
        var subOrdinal = 0
        val audio = mutableListOf<AudioTrack>()
        val subs = mutableListOf<SubtitleTrack>()
        for (s in streams) {
            when (s.int("streamType")) {
                2 -> audio += audioTrack(s, audioOrdinal++)
                3 -> {
                    val external = s.str("key") != null && s.int("index") == null
                    subs += subtitleTrack(s, if (external) -1 else subOrdinal++, external)
                }
            }
        }
        val partId = part.str("id")
        return PlaybackSource(
            id = m.str("id") ?: partId ?: index.toString(),
            index = index,
            container = Codecs.container(part.str("container") ?: m.str("container")),
            durationMs = (part.long("duration") ?: m.long("duration"))?.takeIf { it > 0 },
            bitrateKbps = m.int("bitrate")?.takeIf { it > 0 },
            sizeBytes = part.long("size")?.takeIf { it > 0 },
            video = v?.let(::video),
            audio = audio,
            subtitles = subs,
            partId = partId,
            partKey = part.str("key"),
            trickplay = if (partId != null && part.str("indexes")?.contains("sd") == true) TrickplayInfo.PlexBif("/library/parts/$partId/indexes/sd") else null,
            name = m.str("title"),
        )
    }

    fun video(s: JsonObject): VideoInfo {
        val trc = s.str("colorTrc")?.lowercase()
        val dovi = s.bool("DOVIPresent") == true
        val title = (s.str("displayTitle").orEmpty() + " " + s.str("extendedDisplayTitle").orEmpty())
        val hdr = when {
            dovi -> HdrKind.DOLBY_VISION
            title.contains("HDR10+", ignoreCase = true) -> HdrKind.HDR10_PLUS
            trc == "smpte2084" -> HdrKind.HDR10
            trc == "arib-std-b67" -> HdrKind.HLG
            else -> HdrKind.SDR
        }
        return VideoInfo(
            codec = Codecs.video(s.str("codec")),
            profile = s.str("profile"),
            bitDepth = s.int("bitDepth"),
            width = s.int("width"),
            height = s.int("height"),
            frameRate = s.str("frameRate")?.toFloatOrNull(),
            bitrateKbps = s.int("bitrate"),
            hdr = hdr,
            doviProfile = if (dovi) s.int("DOVIProfile") else null,
            doviBlCompatId = if (dovi) s.int("DOVIBLCompatID") else null,
            hdr10Fallback = dovi && trc == "smpte2084",
        )
    }

    fun audioTrack(s: JsonObject, ordinal: Int): AudioTrack {
        val code = s.str("languageCode")
        val titles = listOfNotNull(s.str("displayTitle"), s.str("extendedDisplayTitle"), s.str("title"))
        return AudioTrack(
            id = s.str("id") ?: "a$ordinal",
            ordinal = ordinal,
            codec = Codecs.audio(s.str("codec"), s.str("profile")),
            channels = s.int("channels"),
            language = Languages.normalize(code) ?: code ?: Languages.normalize(s.str("languageTag")),
            languageName = s.str("language"),
            title = s.str("title"),
            displayTitle = s.str("extendedDisplayTitle") ?: s.str("displayTitle"),
            isDefault = s.bool("default") == true,
            isSelected = s.bool("selected") == true,
            atmos = titles.any { it.contains("atmos", ignoreCase = true) },
        )
    }

    fun subtitleTrack(s: JsonObject, ordinal: Int, external: Boolean): SubtitleTrack {
        val code = s.str("languageCode")
        val title = s.str("title")
        return SubtitleTrack(
            id = s.str("id") ?: "s$ordinal",
            ordinal = ordinal,
            codec = s.str("codec") ?: s.str("format") ?: "unknown",
            language = Languages.normalize(code) ?: code ?: Languages.normalize(s.str("languageTag")),
            languageName = s.str("language"),
            title = title,
            displayTitle = s.str("extendedDisplayTitle") ?: s.str("displayTitle"),
            isDefault = s.bool("default") == true,
            isForced = s.bool("forced") == true || title?.contains("forced", ignoreCase = true) == true,
            isHearingImpaired = s.bool("hearingImpaired") == true || title?.let { it.contains("SDH") || it.contains("hearing", ignoreCase = true) } == true,
            isSelected = s.bool("selected") == true,
            external = external,
            externalPath = if (external) s.str("key") else null,
        )
    }

    fun markers(o: JsonObject): List<Marker> = o.arr("Marker")?.objects().orEmpty().mapNotNull { m ->
        val kind = when (m.str("type")?.lowercase()) {
            "intro" -> MarkerKind.INTRO
            "credits" -> MarkerKind.CREDITS
            "commercial" -> MarkerKind.COMMERCIAL
            else -> return@mapNotNull null
        }
        val start = m.long("startTimeOffset") ?: return@mapNotNull null
        val end = m.long("endTimeOffset") ?: return@mapNotNull null
        if (end <= start) return@mapNotNull null
        Marker(kind, start, end, final = m.bool("final") == true)
    }.sortedBy { it.startMs }

    fun chapters(o: JsonObject, durationMs: Long?): List<Chapter> {
        val raw = o.arr("Chapter")?.objects().orEmpty().mapNotNull { c ->
            val start = c.long("startTimeOffset") ?: return@mapNotNull null
            Chapter(c.str("tag"), start, c.long("endTimeOffset") ?: -1L, c.str("thumb"))
        }.sortedBy { it.startMs }
        return normalizeChapters(raw, durationMs)
    }
}

/** Fill missing chapter ends and drop degenerate ones (shared by both servers). */
fun normalizeChapters(raw: List<Chapter>, durationMs: Long?): List<Chapter> {
    if (raw.size < 2) return emptyList() // one chapter = no segmentation
    val out = raw.mapIndexed { i, c ->
        val next = raw.getOrNull(i + 1)?.startMs
        val end = when {
            c.endMs > c.startMs -> c.endMs
            next != null -> next
            durationMs != null -> durationMs
            else -> c.startMs
        }
        c.copy(endMs = end)
    }.filter { it.endMs > it.startMs }
    return if (out.size < 2) emptyList() else out
}

/** Token-free Plex stream URLs. */
object PlexStreams {

    /** The original file (`Part.key`), pinned to the server's host. */
    fun directPlay(baseUrl: String, source: PlaybackSource): String? {
        val server = baseUrl.trimUrl().toHttpUrlOrNull() ?: return null
        val key = source.partKey ?: return null
        val url = server.resolve(key)?.let(UrlSafety::strip) ?: return null
        if (url.host != server.host || url.port != server.port) return null
        return url.toString()
    }

    fun externalSubtitle(baseUrl: String, sub: SubtitleTrack): String? {
        val server = baseUrl.trimUrl().toHttpUrlOrNull() ?: return null
        val path = sub.externalPath ?: return null
        val url = server.resolve(path)?.let(UrlSafety::strip) ?: return null
        if (url.host != server.host || url.port != server.port) return null
        return url.toString()
    }

    fun serverPath(baseUrl: String, path: String): String? {
        val server = baseUrl.trimUrl().toHttpUrlOrNull() ?: return null
        val url = server.resolve(path)?.let(UrlSafety::strip) ?: return null
        if (url.host != server.host || url.port != server.port) return null
        return url.toString()
    }

    /**
     * Universal transcoder (HLS). [endpoint] = "start.m3u8" to stream, "decision" to ask first.
     * Stream selection goes in the query (`audioStreamID` / `subtitleStreamID`) — Plex's
     * PUT /library/parts selection would be a write, which this user's server must never get.
     */
    fun transcode(
        baseUrl: String,
        ratingKey: String,
        source: PlaybackSource,
        attempt: PlaybackAttempt,
        audio: AudioTrack?,
        sessionId: String,
        offsetMs: Long,
        isLocal: Boolean,
        endpoint: String = "start.m3u8",
    ): HttpUrl {
        val t = attempt.target
        return baseUrl.trimUrl().toHttpUrl().newBuilder()
            .addPathSegments("video/:/transcode/universal/$endpoint")
            .addQueryParameter("hasMDE", "1")
            .addQueryParameter("path", "/library/metadata/$ratingKey")
            .addQueryParameter("mediaIndex", source.index.toString())
            .addQueryParameter("partIndex", "0")
            .addQueryParameter("protocol", "hls")
            .addQueryParameter("fastSeek", "1")
            .addQueryParameter("directPlay", "0")
            .addQueryParameter("directStream", if (attempt.copyVideo) "1" else "0")
            .addQueryParameter("directStreamAudio", if (attempt.copyAudio) "1" else "0")
            .addQueryParameter("videoQuality", "100")
            .addQueryParameter("maxVideoBitrate", t.maxBitrateKbps.toString())
            .addQueryParameter("videoResolution", "${t.maxWidth}x${t.maxHeight}")
            .addQueryParameter("subtitleSize", "100")
            .addQueryParameter("audioBoost", "100")
            .addQueryParameter("location", if (isLocal) "lan" else "wan")
            .addQueryParameter("mediaBufferSize", "102400")
            .addQueryParameter("autoAdjustQuality", "0")
            .addQueryParameter("copyts", "1")
            .addQueryParameter("session", sessionId)
            .addQueryParameter("offset", (offsetMs / 1000).coerceAtLeast(0).toString())
            .apply {
                audio?.let { addQueryParameter("audioStreamID", it.id) }
                val burn = attempt.burnSubtitle
                if (burn != null) {
                    addQueryParameter("subtitles", "burn")
                    addQueryParameter("subtitleStreamID", burn.id)
                } else {
                    addQueryParameter("subtitles", "none")
                    addQueryParameter("subtitleStreamID", "0")
                }
            }
            .build()
    }

    /** `X-Plex-Client-Profile-Extra`: what the device takes back from the transcoder. */
    fun profileExtra(target: TranscodeTarget): String {
        val video = (if (target.toneMap) listOf("h264") else target.videoCodecs).joinToString(",")
        val audio = target.audioCodecs.joinToString(",")
        return "add-transcode-target(type=videoProfile&context=streaming&protocol=hls&container=mpegts" +
            "&videoCodec=$video&audioCodec=$audio&replace=true)" +
            "+add-limitation(scope=videoAudioCodec&scopeName=*&type=upperBound&name=audio.channels&value=${target.maxAudioChannels}&replace=true)"
    }
}

/** Result of the transcoder's decision call. */
data class PlexDecision(val ok: Boolean, val message: String?)

/**
 * GET-only Plex playback API: details with markers + chapters, the next episode, and the
 * transcoder decision. Never writes (no timeline / scrobble / stream selection PUTs).
 */
class PlexPlaybackApi(
    private val identity: ClientIdentity,
    private val client: PlexClient,
    private val http: OkHttpClient = Http.client,
) {
    suspend fun load(session: PlexSession, ratingKey: String): Result<PlaybackItem> = get(
        session.baseUrl.trimUrl().toHttpUrl().newBuilder()
            .addPathSegments("library/metadata/$ratingKey")
            .addQueryParameter("includeGuids", "1")
            .addQueryParameter("includeMarkers", "1")
            .addQueryParameter("includeChapters", "1")
            .build(),
        session,
    ) { PlexPlaybackParser.item(it, session.server) ?: error("metadata: not found") }

    /** Ask the transcoder whether it can stream [attempt] (GET; creates nothing persistent). */
    suspend fun decision(session: PlexSession, url: HttpUrl, extraHeaders: Map<String, String>): Result<PlexDecision> =
        get(url, session, extraHeaders) { parseDecision(it) }

    /** The episode after [ep] in its season, else the first of the next season (GETs). */
    suspend fun nextEpisode(session: PlexSession, ep: MediaItem): Result<MediaItem?> = runCatching {
        if (ep.type != MediaType.EPISODE) return@runCatching null
        val seasonId = ep.seasonId ?: return@runCatching null
        val idx = ep.episodeNumber ?: return@runCatching null
        val sameSeason = client.children(session, seasonId).getOrThrow()
            .filter { it.type == MediaType.EPISODE }
            .sortedBy { it.episodeNumber ?: Int.MAX_VALUE }
        sameSeason.firstOrNull { (it.episodeNumber ?: -1) > idx } ?: run {
            val seriesId = ep.seriesId ?: return@run null
            val season = ep.seasonNumber ?: return@run null
            val next = client.children(session, seriesId).getOrThrow()
                .filter { it.type == MediaType.SEASON && (it.seasonNumber ?: -1) > season }
                .minByOrNull { it.seasonNumber ?: Int.MAX_VALUE } ?: return@run null
            client.children(session, next.id).getOrThrow()
                .filter { it.type == MediaType.EPISODE }
                .minByOrNull { it.episodeNumber ?: Int.MAX_VALUE }
        }
    }

    private suspend fun <T> get(url: HttpUrl, session: PlexSession, extra: Map<String, String> = emptyMap(), parse: (String) -> T): Result<T> =
        withContext(Dispatchers.IO) {
            runCatching {
                check(PlexReadOnlyGuard.isAllowed("GET", url.encodedPath)) { "refusing Plex write endpoint" }
                val req = Request.Builder().url(url).get().apply {
                    identity.plexHeaders().forEach { (k, v) -> header(k, v) }
                    extra.forEach { (k, v) -> header(k, v) }
                    header("X-Plex-Token", session.token)
                }.build()
                http.newCall(req).execute().use { resp ->
                    val text = resp.limitedBody()
                    if (!resp.isSuccessful) error("GET ${url.encodedPath} failed: HTTP ${resp.code}")
                    parse(text)
                }
            }.onFailure { CoreLog.w(TAG, "GET ${url.encodedPath} failed", it) }
        }

    companion object {
        private const val TAG = "PlexPlayback"

        /** generalDecisionCode 1000/1001 = playable (direct / converted); 2000+ = refused. */
        fun parseDecision(json: String): PlexDecision {
            val mc = Js.parseObject(json).obj("MediaContainer") ?: return PlexDecision(false, "No decision")
            val general = mc.int("generalDecisionCode")
            val transcode = mc.int("transcodeDecisionCode")
            val ok = (general == null || general in 1000..1999) && (transcode == null || transcode in 1000..1999)
            val msg = if (ok) null else (mc.str("transcodeDecisionText") ?: mc.str("generalDecisionText"))
            return PlexDecision(ok, msg)
        }
    }
}
