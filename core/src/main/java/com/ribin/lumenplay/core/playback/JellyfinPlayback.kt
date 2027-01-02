package com.ribin.lumenplay.core.playback

import com.ribin.lumenplay.core.ClientIdentity
import com.ribin.lumenplay.core.jellyfin.JellyfinParser
import com.ribin.lumenplay.core.model.JellyfinSession
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.net.Http
import com.ribin.lumenplay.core.net.apiUrl
import com.ribin.lumenplay.core.jellyfinHeaders
import com.ribin.lumenplay.core.net.fetch
import com.ribin.lumenplay.core.net.runSuspendCatching
import com.ribin.lumenplay.core.net.trimUrl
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
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Pure Jellyfin JSON → playback model (MediaSources / MediaStreams, Chapters, Trickplay, segments).
 * Emby speaks the same item JSON with two differences handled here: skip markers come as chapter
 * entries (`MarkerType` IntroStart / IntroEnd / CreditsStart) instead of /MediaSegments, and seek
 * previews are a BIF index (`/Videos/{id}/index.bif`) instead of Trickplay tile sheets.
 */
object JellyfinPlaybackParser {
    private const val TICKS = JellyfinParser.TICKS_PER_MS

    fun item(json: String, server: Server, segmentsJson: String? = null): PlaybackItem? {
        val o = Js.parseObject(json)
        val item = JellyfinParser.item(o, server) ?: return null
        val emby = server.kind == ServerKind.EMBY
        val sources = o.arr("MediaSources")?.objects().orEmpty().mapIndexed { i, s -> source(s, i, item.id, o, emby) }
        return PlaybackItem(
            item = item,
            sources = sources,
            chapters = chapters(o, item.durationMs),
            markers = if (emby) embyMarkers(o, item.durationMs)
            else segmentsJson?.let { runCatching { segments(it) }.getOrNull() }.orEmpty(),
        )
    }

    fun source(s: JsonObject, index: Int, itemId: String, item: JsonObject, emby: Boolean = false): PlaybackSource {
        val streams = s.arr("MediaStreams")?.objects().orEmpty().sortedBy { it.int("Index") ?: Int.MAX_VALUE }
        val v = streams.firstOrNull { it.str("Type") == "Video" }
        var aOrd = 0
        var sOrd = 0
        val audio = mutableListOf<AudioTrack>()
        val subs = mutableListOf<SubtitleTrack>()
        for (st in streams) {
            val external = st.bool("IsExternal") == true
            when (st.str("Type")) {
                "Audio" -> if (!external) audio += audioTrack(st, aOrd++)
                "Subtitle" -> subs += subtitleTrack(st, if (external) -1 else sOrd++, external)
            }
        }
        val id = s.str("Id") ?: itemId
        return PlaybackSource(
            id = id,
            index = index,
            container = Codecs.container(s.str("Container")),
            durationMs = s.long("RunTimeTicks")?.takeIf { it > 0 }?.div(TICKS),
            bitrateKbps = s.long("Bitrate")?.takeIf { it > 0 }?.div(1000)?.toInt(),
            sizeBytes = s.long("Size")?.takeIf { it > 0 },
            video = v?.let(::video),
            audio = audio,
            subtitles = subs,
            partId = id,
            etag = s.str("ETag"),
            supportsDirectPlay = s.bool("SupportsDirectPlay") != false,
            supportsDirectStream = s.bool("SupportsDirectStream") != false,
            trickplay = if (emby) embyBif(itemId, id, v != null) else trickplay(item, itemId, id),
            name = s.str("Name"),
        )
    }

    fun video(s: JsonObject): VideoInfo {
        val range = s.str("VideoRangeType")?.uppercase().orEmpty()
        val hdr = when {
            range.startsWith("DOVI") -> HdrKind.DOLBY_VISION
            range == "HDR10PLUS" || range == "HDR10+" -> HdrKind.HDR10_PLUS
            range.startsWith("HDR10") -> HdrKind.HDR10
            range == "HLG" -> HdrKind.HLG
            s.str("VideoRange")?.uppercase() == "HDR" -> HdrKind.HDR10
            else -> HdrKind.SDR
        }
        val dvCompat = s.int("DvBlSignalCompatibilityId") ?: when (range) {
            "DOVIWITHHDR10" -> 1
            "DOVIWITHHLG" -> 4
            "DOVIWITHSDR" -> 2
            else -> null
        }
        return VideoInfo(
            codec = Codecs.video(s.str("Codec")),
            profile = s.str("Profile"),
            bitDepth = s.int("BitDepth"),
            width = s.int("Width"),
            height = s.int("Height"),
            frameRate = (s.str("RealFrameRate") ?: s.str("AverageFrameRate"))?.toFloatOrNull(),
            bitrateKbps = s.long("BitRate")?.div(1000)?.toInt(),
            hdr = hdr,
            doviProfile = if (hdr == HdrKind.DOLBY_VISION) s.int("DvProfile") else null,
            doviBlCompatId = if (hdr == HdrKind.DOLBY_VISION) dvCompat else null,
            hdr10Fallback = range == "DOVIWITHHDR10",
        )
    }

    fun audioTrack(s: JsonObject, ordinal: Int): AudioTrack {
        val lang = s.str("Language")
        val profile = s.str("Profile")
        return AudioTrack(
            id = (s.int("Index") ?: ordinal).toString(),
            ordinal = ordinal,
            codec = Codecs.audio(s.str("Codec"), profile),
            channels = s.int("Channels"),
            language = Languages.normalize(lang) ?: lang,
            languageName = null,
            title = s.str("Title"),
            displayTitle = s.str("DisplayTitle"),
            isDefault = s.bool("IsDefault") == true,
            atmos = listOfNotNull(profile, s.str("DisplayTitle"), s.str("Title")).any { it.contains("atmos", ignoreCase = true) },
            serverIndex = s.int("Index"),
        )
    }

    fun subtitleTrack(s: JsonObject, ordinal: Int, external: Boolean): SubtitleTrack {
        val lang = s.str("Language")
        val title = s.str("Title")
        return SubtitleTrack(
            id = (s.int("Index") ?: ordinal).toString(),
            ordinal = ordinal,
            codec = s.str("Codec") ?: "unknown",
            language = Languages.normalize(lang) ?: lang,
            title = title,
            displayTitle = s.str("DisplayTitle"),
            isDefault = s.bool("IsDefault") == true,
            isForced = s.bool("IsForced") == true,
            isHearingImpaired = s.bool("IsHearingImpaired") == true || title?.contains("SDH") == true,
            external = external,
            serverIndex = s.int("Index"),
        )
    }

    fun chapters(o: JsonObject, durationMs: Long?): List<Chapter> {
        val id = o.str("Id")
        val raw = o.arr("Chapters")?.objects().orEmpty().mapIndexedNotNull { i, c ->
            // Emby's skip markers ride in the chapter list: they are not chapters
            if (c.str("MarkerType")?.let { it != "Chapter" } == true) return@mapIndexedNotNull null
            val start = c.long("StartPositionTicks")?.div(TICKS) ?: return@mapIndexedNotNull null
            val thumb = if (id != null && c.str("ImageTag") != null) "/Items/$id/Images/Chapter/$i" else null
            Chapter(c.str("Name"), start, -1L, thumb)
        }.sortedBy { it.startMs }
        return normalizeChapters(raw, durationMs)
    }

    /** `Trickplay: { "<mediaSourceId>": { "<width>": {…} } }` → the smallest resolution ≥ 240 px. */
    fun trickplay(item: JsonObject, itemId: String, mediaSourceId: String): TrickplayInfo? {
        val tp = item.obj("Trickplay") ?: return null
        // (another file's sheets would show another cut's pictures: only a lone file may be keyed differently)
        val lone = (item.arr("MediaSources")?.size ?: 1) < 2
        val forSource = tp.obj(mediaSourceId) ?: (if (lone) tp.values.firstOrNull() as? JsonObject else null) ?: return null
        val options = forSource.values.mapNotNull { it as? JsonObject }.mapNotNull { r ->
            val w = r.int("Width") ?: return@mapNotNull null
            TrickplayInfo.JellyfinTiles(
                itemId = itemId,
                mediaSourceId = mediaSourceId,
                width = w,
                height = r.int("Height") ?: return@mapNotNull null,
                tileWidth = r.int("TileWidth") ?: 10,
                tileHeight = r.int("TileHeight") ?: 10,
                count = r.int("ThumbnailCount") ?: return@mapNotNull null,
                intervalMs = r.long("Interval") ?: 10_000L,
            )
        // the seek previews divide by these: sizes no real sheet has mean no previews
        }.filter { it.width > 0 && it.height > 0 && it.tileWidth > 0 && it.tileHeight > 0 && it.intervalMs > 0 }
        return options.filter { it.width >= 240 }.minByOrNull { it.width } ?: options.maxByOrNull { it.width }
    }

    /** Emby seek previews: the server's BIF index (exists when thumbnail extraction is on). */
    fun embyBif(itemId: String, mediaSourceId: String, hasVideo: Boolean): TrickplayInfo? =
        if (!hasVideo) null else TrickplayInfo.Bif("/Videos/$itemId/index.bif?width=320&MediaSourceId=$mediaSourceId")

    /**
     * Emby intro / credits markers (chapter entries with `MarkerType`): IntroStart → IntroEnd is
     * the intro; CreditsStart runs to the end (final, like Plex's last credits marker).
     */
    fun embyMarkers(o: JsonObject, durationMs: Long?): List<Marker> {
        val marks = o.arr("Chapters")?.objects().orEmpty().mapNotNull { c ->
            val type = c.str("MarkerType") ?: return@mapNotNull null
            val at = c.long("StartPositionTicks")?.div(TICKS) ?: return@mapNotNull null
            type to at
        }
        val out = mutableListOf<Marker>()
        val introStart = marks.firstOrNull { it.first == "IntroStart" }?.second
        val introEnd = marks.firstOrNull { it.first == "IntroEnd" }?.second
        if (introStart != null && introEnd != null && introEnd > introStart) out += Marker(MarkerKind.INTRO, introStart, introEnd)
        val credits = marks.firstOrNull { it.first == "CreditsStart" }?.second
        if (credits != null && durationMs != null && durationMs > credits) out += Marker(MarkerKind.CREDITS, credits, durationMs, final = true)
        return out
    }

    /** `/MediaSegments/{id}` (Jellyfin 10.10+) → markers. */
    fun segments(json: String): List<Marker> = Js.parseObject(json).arr("Items")?.objects().orEmpty().mapNotNull { s ->
        val kind = when (s.str("Type")?.lowercase()) {
            "intro" -> MarkerKind.INTRO
            "outro" -> MarkerKind.CREDITS
            "recap" -> MarkerKind.RECAP
            "preview" -> MarkerKind.PREVIEW
            "commercial" -> MarkerKind.COMMERCIAL
            else -> return@mapNotNull null
        }
        val start = s.long("StartTicks")?.div(TICKS) ?: return@mapNotNull null
        val end = s.long("EndTicks")?.div(TICKS) ?: return@mapNotNull null
        if (end <= start) null else Marker(kind, start, end)
    }.sortedBy { it.startMs }
}

/** Token-free Jellyfin stream URLs. */
object JellyfinStreams {
    fun directPlay(baseUrl: String, itemId: String, source: PlaybackSource): String =
        baseUrl.trimUrl().toHttpUrl().newBuilder()
            .addPathSegments("Videos/$itemId/stream")
            .addQueryParameter("static", "true")
            .addQueryParameter("MediaSourceId", source.id)
            .apply { source.etag?.let { addQueryParameter("Tag", it) } }
            .build().toString()

    /** HLS remux (video copied) or transcode, with the server's VOD playlist (seekable). */
    fun hls(
        baseUrl: String,
        itemId: String,
        source: PlaybackSource,
        attempt: PlaybackAttempt,
        audio: AudioTrack?,
        playSessionId: String,
        deviceId: String,
    ): String {
        val t = attempt.target
        val videoCodec = if (attempt.copyVideo) source.video?.codec ?: "h264"
            else (if (t.toneMap) listOf("h264") else t.videoCodecs).joinToString(",")
        val audioCodec = if (attempt.copyAudio) audio?.codec ?: "aac" else t.audioCodecs.joinToString(",")
        return baseUrl.trimUrl().toHttpUrl().newBuilder()
            .addPathSegments("Videos/$itemId/master.m3u8")
            .addQueryParameter("MediaSourceId", source.id)
            .addQueryParameter("PlaySessionId", playSessionId)
            .addQueryParameter("DeviceId", deviceId)
            .addQueryParameter("VideoCodec", videoCodec)
            .addQueryParameter("AudioCodec", audioCodec)
            .addQueryParameter("AllowVideoStreamCopy", attempt.copyVideo.toString())
            .addQueryParameter("AllowAudioStreamCopy", attempt.copyAudio.toString())
            .addQueryParameter("EnableAutoStreamCopy", attempt.copyVideo.toString())
            .addQueryParameter("MaxStreamingBitrate", (t.maxBitrateKbps * 1000L).toString())
            .addQueryParameter("VideoBitrate", (t.maxBitrateKbps * 1000L).toString())
            .addQueryParameter("MaxWidth", t.maxWidth.toString())
            .addQueryParameter("MaxHeight", t.maxHeight.toString())
            .addQueryParameter("TranscodingMaxAudioChannels", t.maxAudioChannels.toString())
            .addQueryParameter("SegmentContainer", "ts")
            .addQueryParameter("MinSegments", "1")
            .addQueryParameter("BreakOnNonKeyFrames", "true")
            .addQueryParameter("RequireAvc", "false")
            .apply {
                audio?.serverIndex?.let { addQueryParameter("AudioStreamIndex", it.toString()) }
                val burn = attempt.burnSubtitle
                if (burn != null) {
                    burn.serverIndex?.let { addQueryParameter("SubtitleStreamIndex", it.toString()) }
                    addQueryParameter("SubtitleMethod", "Encode")
                }
                source.etag?.let { addQueryParameter("Tag", it) }
            }
            .build().toString()
    }

    /** Text subtitle (embedded or external) as a sidecar file the player loads itself. */
    fun subtitle(baseUrl: String, itemId: String, source: PlaybackSource, sub: SubtitleTrack): SidecarSubtitle? {
        val idx = sub.serverIndex ?: return null
        if (sub.format.isImage) return null
        val (ext, mime) = when (sub.format) {
            SubtitleFormat.ASS, SubtitleFormat.SSA -> "ass" to "text/x-ssa"
            SubtitleFormat.VTT -> "vtt" to "text/vtt"
            else -> "srt" to "application/x-subrip"
        }
        val url = baseUrl.trimUrl().toHttpUrl().newBuilder()
            .addPathSegments("Videos/$itemId/${source.id}/Subtitles/$idx/0/Stream.$ext")
            .build().toString()
        return SidecarSubtitle(sub.id, url, mime, sub.language, sub.displayTitle ?: sub.title, sub.isForced)
    }
}

/**
 * Jellyfin playback API: item + media sources (GET), media segments (GET), next episode (GET).
 * Progress reporting lives in [JellyfinReporter] and only runs when Settings allow it.
 */
class JellyfinPlaybackApi(
    private val identity: ClientIdentity,
    private val http: OkHttpClient = Http.client,
) {
    suspend fun load(session: JellyfinSession, itemId: String): Result<PlaybackItem> = runSuspendCatching {
        val itemJson = get(url(session, "Users/${session.userId}/Items/$itemId") {
            addQueryParameter("Fields", FIELDS)
        }, session)
        // Emby has no /MediaSegments (its markers come with the item's chapters); segments are
        // optional, so their failure (not a cancellation) just means "no skip markers"
        val segments = if (session.server.kind == ServerKind.EMBY) null
        else runSuspendCatching { get(url(session, "MediaSegments/$itemId"), session) }.getOrNull()
        withContext(Dispatchers.Default) { JellyfinPlaybackParser.item(itemJson, session.server, segments) } ?: error("item: not found")
    }.onFailure { CoreLog.w(TAG, "load failed", it) }

    /**
     * Chapters and skip markers of [source], a file other than the title's first: the server keeps
     * them on that file's own entry (Jellyfin: the source's id; Emby: the number in
     * "mediasource_123"). Null = it has none of its own.
     */
    suspend fun fileExtras(session: JellyfinSession, source: PlaybackSource): Result<PlaybackItem?> =
        load(session, source.id.substringAfter("mediasource_")).map { it.takeIf { f -> f.chapters.isNotEmpty() || f.markers.isNotEmpty() } }

    /** What the server lists after [ep] in its show, a few: the next one may be [ep]'s other file ([PlayableFiles.next]). */
    suspend fun following(session: JellyfinSession, ep: MediaItem): Result<List<MediaItem>> = runSuspendCatching {
        if (ep.type != MediaType.EPISODE) return@runSuspendCatching emptyList()
        val seriesId = ep.seriesId ?: return@runSuspendCatching emptyList()
        val json = get(url(session, "Shows/$seriesId/Episodes") {
            addQueryParameter("UserId", session.userId)
            addQueryParameter("StartItemId", ep.id)
            addQueryParameter("IsMissing", "false") // (the user may display missing episodes)
            addQueryParameter("Limit", FOLLOWING.toString())
            addQueryParameter("Fields", "Overview,PrimaryImageAspectRatio,MediaSourceCount")
        }, session)
        JellyfinParser.items(json, session.server).items.filter { it.id != ep.id }
    }.onFailure { CoreLog.w(TAG, "following failed", it) }

    suspend fun nextEpisode(session: JellyfinSession, ep: MediaItem): Result<MediaItem?> =
        following(session, ep).map { PlayableFiles.next(ep, it, emptyList()).firstOrNull() }

    /**
     * The episodes around [ep] for the episode shelf ([EpisodeShelf] orders and windows them),
     * from GET Shows/{seriesId}/Episodes: a page of its season from [EpisodeShelf.seasonStart],
     * plus — when the season ends before the row is full — the show's episodes from [ep] on
     * (StartItemId: across the season boundary). Never the whole show — a long-running one
     * (700+ episodes) listed at once is over the body cap and left the shelf empty.
     */
    suspend fun episodes(session: JellyfinSession, ep: MediaItem): Result<List<MediaItem>> = runSuspendCatching {
        val seriesId = ep.seriesId ?: return@runSuspendCatching emptyList()
        fun page(extra: HttpUrl.Builder.() -> Unit) = url(session, "Shows/$seriesId/Episodes") {
            addQueryParameter("UserId", session.userId)
            addQueryParameter("Fields", "PrimaryImageAspectRatio")
            addQueryParameter("IsMissing", "false")
            extra()
        }
        val fromHere = page {
            addQueryParameter("StartItemId", ep.id)
            addQueryParameter("Limit", EpisodeShelf.MAX_CARDS.toString())
        }
        val seasonId = ep.seasonId
            ?: return@runSuspendCatching JellyfinParser.items(get(fromHere, session), session.server).items
        val season = JellyfinParser.items(get(page {
            addQueryParameter("SeasonId", seasonId)
            addQueryParameter("StartIndex", EpisodeShelf.seasonStart(ep).toString())
            addQueryParameter("Limit", EpisodeShelf.SEASON_PAGE.toString())
        }, session), session.server).items
        if (EpisodeShelf.nextSeasonNeed(season, ep) == 0) return@runSuspendCatching season
        // a failure here keeps the season
        season + runSuspendCatching { JellyfinParser.items(get(fromHere, session), session.server).items }.getOrDefault(emptyList())
    }.onFailure { CoreLog.w(TAG, "episodes failed", it) }

    private fun url(session: JellyfinSession, path: String, extra: HttpUrl.Builder.() -> Unit = {}): HttpUrl =
        session.baseUrl.apiUrl(path, extra)

    private suspend fun get(url: HttpUrl, session: JellyfinSession): String =
        http.fetch(Request.Builder().url(url).get().jellyfinHeaders(identity, session.token, session.server.kind).build()) { it }

    private companion object {
        /** Enough to step over a few files of the same episode. */
        private const val FOLLOWING = 6
        const val TAG = "JellyfinPlayback"
        const val FIELDS = "MediaSources,MediaStreams,Chapters,Trickplay,ProviderIds,Overview,Genres,OfficialRating," +
            "ParentBackdropItemId,ParentBackdropImageTags,PremiereDate,DateCreated"
    }
}

/**
 * Jellyfin "now playing" reports (POST /Sessions/Playing, /Progress, /Stopped). Only created
 * when Settings → Servers "Sync progress & watched" is on AND the server allows writes; failures are swallowed
 * (playback never depends on them). Plex has its own: [PlexReporter].
 */
class JellyfinReporter(
    private val identity: ClientIdentity,
    private val session: JellyfinSession,
    private val http: OkHttpClient = Http.client,
) : PlaybackReporter {
    override suspend fun started(s: ReportState) = post("Sessions/Playing", s)
    override suspend fun progress(s: ReportState) = post("Sessions/Playing/Progress", s)
    override suspend fun stopped(s: ReportState) = post("Sessions/Playing/Stopped", s)

    private suspend fun post(path: String, s: ReportState): Result<Unit> = runSuspendCatching {
        val body = body(s).toString().toRequestBody("application/json".toMediaType())
        val req = Request.Builder()
            .url(session.baseUrl.apiUrl(path))
            .post(body)
            .jellyfinHeaders(identity, session.token, session.server.kind)
            .build()
        http.fetch(req) { }
    }.onFailure { CoreLog.w("JellyfinReporter", "POST $path failed", it) }

    companion object {
        fun body(s: ReportState): JsonObject = buildJsonObject {
            put("ItemId", s.itemId)
            put("MediaSourceId", s.mediaSourceId)
            put("PlaySessionId", s.playSessionId)
            put("PositionTicks", s.positionMs.coerceAtLeast(0) * JellyfinParser.TICKS_PER_MS)
            put("IsPaused", s.paused)
            put("CanSeek", true)
            put("PlayMethod", when (s.method) {
                PlayMethod.DIRECT_PLAY -> "DirectPlay"
                PlayMethod.DIRECT_STREAM -> "DirectStream"
                PlayMethod.TRANSCODE -> "Transcode"
            })
            s.audioIndex?.let { put("AudioStreamIndex", it) }
            put("SubtitleStreamIndex", s.subtitleIndex ?: -1)
        }
    }
}
