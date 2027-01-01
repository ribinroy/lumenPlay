package com.ribin.lumenplay.core.playback

import com.ribin.lumenplay.core.library.label
import com.ribin.lumenplay.core.ClientIdentity
import com.ribin.lumenplay.core.kids.KidsBlockedException
import com.ribin.lumenplay.core.kids.TitleGuard
import com.ribin.lumenplay.core.model.JellyfinSession
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.PlexSession
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.model.ServerSession
import com.ribin.lumenplay.core.net.mapSuspendCatching
import com.ribin.lumenplay.core.net.Http
import com.ribin.lumenplay.core.net.isLanHost
import com.ribin.lumenplay.core.net.trimUrl
import com.ribin.lumenplay.core.plex.PlexClient
import com.ribin.lumenplay.core.plex.PlexWrites
import com.ribin.lumenplay.core.subtitles.OnlineSubtitle
import com.ribin.lumenplay.core.subtitles.ServerSubtitles
import com.ribin.lumenplay.core.subtitles.ServerSubtitlesUnavailable
import com.ribin.lumenplay.core.subtitles.SubtitleSearch
import com.ribin.lumenplay.core.subtitles.SubtitleSearchText
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient

/** A server subtitle download: the new [track] and the source's refreshed [subtitles] (it included). */
data class ServerSubtitleAdded(val track: SubtitleTrack, val subtitles: List<SubtitleTrack>)

/** "Playing from Plex · Direct Play · 4K HEVC · HDR10". */
data class TechLine(val server: String, val method: PlayMethod, val video: String?, val hdr: String?, val bestEffort: Boolean = false) {
    override fun toString() = listOfNotNull("Playing from $server", method.label, video, hdr).joinToString(" · ")
}

object TechLines {
    fun describe(kind: ServerKind, source: PlaybackSource, attempt: PlaybackAttempt, caps: DeviceCaps): TechLine {
        val v = source.video
        val server = kind.label()
        if (v == null) return TechLine(server, attempt.method, null, null, attempt.bestEffort)
        return if (attempt.copyVideo) {
            val res = MediaLabels.resolution(v.height, v.width).ifBlank { null }
            val hdr = when (v.hdr) {
                HdrKind.SDR -> null
                HdrKind.DOLBY_VISION -> {
                    val native = v.doviProfile != null && v.doviProfile in caps.dolbyVisionProfiles && HdrKind.DOLBY_VISION in caps.displayHdr
                    when {
                        native -> "Dolby Vision"
                        v.doviBlCompatId == 1 || v.hdr10Fallback -> "HDR10"
                        v.doviBlCompatId == 4 -> "HLG"
                        v.doviBlCompatId == 2 -> null
                        else -> "Dolby Vision"
                    }
                }
                else -> v.hdr.label
            }
            TechLine(server, attempt.method, listOfNotNull(res, PlaybackDecider.label(v.codec)).joinToString(" "), hdr, attempt.bestEffort)
        } else {
            val h = minOf(attempt.target.maxHeight, v.height ?: attempt.target.maxHeight)
            val codec = if (attempt.target.toneMap) "h264" else attempt.target.videoCodecs.first()
            TechLine(server, attempt.method, "${MediaLabels.resolution(h)} ${PlaybackDecider.label(codec)}".trim(), null, attempt.bestEffort)
        }
    }
}

/**
 * Playback facade over both servers: load a title's playback model, find the next episode,
 * check a server conversion before starting it, and build token-free stream URLs.
 * Progress reports go to the title's own server ([reporter]: Jellyfin / Emby sessions, Plex timeline).
 */
class PlaybackRepository(
    private val identity: ClientIdentity,
    plexClient: PlexClient,
    http: OkHttpClient = Http.client,
    /** The Kids profile's last word on what may play (null = no restriction right now). */
    private val guard: suspend () -> TitleGuard? = { null },
) {
    /** What Jellyfin / Emby know this device's conversions by. */
    val deviceId: String get() = identity.deviceId

    private val plex = PlexPlaybackApi(identity, plexClient, http)
    private val jellyfin = JellyfinPlaybackApi(identity, http)
    private val serverSubtitles = ServerSubtitles(identity, http)

    suspend fun load(session: ServerSession, id: String): Result<PlaybackItem> = when (session) {
        is PlexSession -> plex.load(session, id)
        is JellyfinSession -> jellyfin.load(session, id)
    }.mapSuspendCatching { loaded ->
        val g = guard()
        if (g != null && g.allowed(session, listOf(loaded.item)).isEmpty()) throw KidsBlockedException()
        loaded
    }

    /**
     * [item] with the chapters and skip markers of [source], the file that plays. The servers give
     * those of the item's own file (Jellyfin / Emby: the source with the item's id, which isn't
     * always listed first; Plex: the first): another file brings its own, or keeps those only when
     * it is the same cut.
     */
    suspend fun forSource(session: ServerSession, item: PlaybackItem, source: PlaybackSource): PlaybackItem {
        val first = (if (session is JellyfinSession) item.sources.firstOrNull { it.id.substringAfter("mediasource_") == item.item.id } else null)
            ?: item.sources.firstOrNull() ?: return item
        if (item.sources.size < 2) return item
        val file = PlayableFiles.choose(item.item, source.id).let { if (it.durationMs == null) it.copy(durationMs = source.durationMs) else it }
        if (source.id == first.id) return item.copy(item = file)
        val own = (session as? JellyfinSession)?.let { jellyfin.fileExtras(it, source).getOrNull() }
        return when {
            own != null -> item.copy(item = file, chapters = own.chapters, markers = own.markers)
            PlayableFiles.sameCut(first.durationMs, source.durationMs) -> item.copy(item = file)
            else -> item.copy(item = file, chapters = emptyList(), markers = emptyList())
        }
    }

    /** What [item]'s server lists after it in its show copy ([PlayableFiles.next] picks the next episode from it). */
    suspend fun following(session: ServerSession, item: MediaItem): Result<List<MediaItem>> = when (session) {
        is PlexSession -> plex.nextEpisode(session, item).map(::listOfNotNull)
        is JellyfinSession -> jellyfin.following(session, item)
    }.mapSuspendCatching { eps -> guard()?.allowed(session, eps) ?: eps }

    suspend fun nextEpisode(session: ServerSession, item: MediaItem): Result<MediaItem?> = when (session) {
        is PlexSession -> plex.nextEpisode(session, item)
        is JellyfinSession -> jellyfin.nextEpisode(session, item)
    }.mapSuspendCatching { next ->
        val g = guard()
        if (g == null || next == null) next else g.allowed(session, listOf(next)).firstOrNull()
    }

    /** The episodes for [item]'s episode shelf (unordered: [EpisodeShelf.order] picks and orders). */
    suspend fun episodes(session: ServerSession, item: MediaItem): Result<List<MediaItem>> = when (session) {
        is PlexSession -> plex.episodes(session, item)
        is JellyfinSession -> jellyfin.episodes(session, item)
    }.mapSuspendCatching { eps -> guard()?.allowed(session, eps) ?: eps }

    /**
     * Before a Plex stream/transcode: ask the transcoder (GET …/decision) so a server that can't
     * convert fails fast with its own reason instead of a broken playlist. Direct play and
     * Jellyfin need no preflight.
     */
    suspend fun preflight(session: ServerSession, req: StreamRequest): Result<Unit> {
        if (session !is PlexSession || req.attempt.method == PlayMethod.DIRECT_PLAY) return Result.success(Unit)
        val url = PlexStreams.transcode(
            session.baseUrl, req.item.item.id, req.source, req.attempt, req.audio,
            req.sessionId, req.startMs, isLocal(session), endpoint = "decision",
        )
        val headers = mapOf(
            "X-Plex-Session-Identifier" to req.sessionId,
            "X-Plex-Client-Profile-Extra" to PlexStreams.profileExtra(req.attempt.target),
        )
        return plex.decision(session, url, headers).mapCatching { d ->
            if (!d.ok) throw ServerRefusedException(d.message ?: "The server can't convert this video")
        }
    }

    fun stream(session: ServerSession, req: StreamRequest): StreamSpec = StreamPlanner.build(session, req, identity.deviceId)

    /** Extra request headers for a stream (beyond auth): Plex transcode profile. */
    fun streamHeaders(session: ServerSession, req: StreamRequest): Map<String, String> =
        if (session is PlexSession && req.attempt.method != PlayMethod.DIRECT_PLAY) {
            mapOf("X-Plex-Client-Profile-Extra" to PlexStreams.profileExtra(req.attempt.target))
        } else emptyMap()

    /**
     * Subtitles → "Search online…" for [source] of [item]: the search of [session], the server
     * that owns the playing version (Jellyfin / Emby RemoteSearch, Plex on-demand subtitles).
     */
    fun subtitleSearch(session: ServerSession, item: MediaItem, source: PlaybackSource): SubtitleSearch =
        SubtitleSearch(session.server.kind) { langs -> serverSubtitles.search(session, fileEntry(item, source), source.id, langs) }

    /** The library entry of the file that plays: a further Jellyfin file is one of its own (the server keeps a subtitle beside that one's file). */
    private fun fileEntry(item: MediaItem, source: PlaybackSource): String =
        if (item.server.kind == ServerKind.JELLYFIN && item.fileId != null) source.id ?: item.id else item.id

    /**
     * Have the server download [r] (a result of [subtitleSearch]) for [source], then wait for
     * the item to list it: the new external stream, ready to select.
     */
    suspend fun downloadServerSubtitle(session: ServerSession, item: MediaItem, source: PlaybackSource, r: OnlineSubtitle): ServerSubtitleAdded {
        serverSubtitles.download(session, fileEntry(item, source), source.id, r.id)
        var latest = source.subtitles
        val added = ServerSubtitles.awaitNewTrack(source.subtitles, r.language ?: r.languageCode) {
            val loaded = load(session, item.id).getOrThrow()
            (loaded.sources.firstOrNull { it.id == source.id } ?: loaded.sources.firstOrNull())?.subtitles.orEmpty().also { latest = it }
        }
        // the refreshed list (a new sidecar may shift other external streams' indexes) + files on this device
        if (added != null) return ServerSubtitleAdded(added, latest + source.subtitles.filter { it.isLocal })
        throw ServerSubtitlesUnavailable(SubtitleSearchText.notListedYet(session.server.name), ServerSubtitlesUnavailable.Reason.FAILED)
    }

    /** The reports for [session] while it plays; null when [enabled] is false (sync off / no write access). */
    fun reporter(session: ServerSession, enabled: Boolean, http: OkHttpClient = Http.client): PlaybackReporter? = when {
        !enabled -> null
        session is JellyfinSession -> JellyfinReporter(identity, session, http)
        session is PlexSession -> PlexReporter(PlexWrites(identity, http), session)
        else -> null
    }

    companion object {
        /** LAN server (incl. Plex's `<private-ip>.<hash>.plex.direct` https names): no remote caps. */
        fun isLocal(session: ServerSession): Boolean =
            session.baseUrl.trimUrl().toHttpUrlOrNull()?.host?.let(::isLanHost) ?: false
    }
}

class ServerRefusedException(message: String) : Exception(message)

/** Inputs for one stream. */
data class StreamRequest(
    val item: PlaybackItem,
    val source: PlaybackSource,
    val attempt: PlaybackAttempt,
    val audio: AudioTrack?,
    val subtitle: SubtitleTrack?,
    val startMs: Long,
    /** Unique per stream (Plex transcode session / Jellyfin PlaySessionId). */
    val sessionId: String,
    val isLocal: Boolean,
)

/** Builds the [StreamSpec] for a request (pure). */
object StreamPlanner {
    fun build(session: ServerSession, req: StreamRequest, deviceId: String): StreamSpec {
        val base = session.baseUrl
        val a = req.attempt
        return when (session) {
            is PlexSession -> when (a.method) {
                PlayMethod.DIRECT_PLAY -> StreamSpec(
                    url = PlexStreams.directPlay(base, req.source) ?: error("No playable file for this version"),
                    method = a.method,
                    isHls = false,
                    sidecars = listOfNotNull(req.subtitle?.let { localSidecar(it) ?: plexSidecar(base, it) }),
                )
                else -> {
                    val offset = (req.startMs / 1000) * 1000
                    StreamSpec(
                        url = PlexStreams.transcode(base, req.item.item.id, req.source, a, req.audio, req.sessionId, offset, req.isLocal).toString(),
                        method = a.method,
                        isHls = true,
                        sidecars = listOfNotNull(req.subtitle?.let(::localSidecar)),
                        startOffsetMs = offset,
                        seekByRestart = true,
                        sessionId = req.sessionId,
                    )
                }
            }
            is JellyfinSession -> when (a.method) {
                PlayMethod.DIRECT_PLAY -> StreamSpec(
                    url = JellyfinStreams.directPlay(base, req.item.item.id, req.source),
                    method = a.method,
                    isHls = false,
                    sidecars = listOfNotNull(req.subtitle?.takeIf { it.external }?.let { localSidecar(it) ?: JellyfinStreams.subtitle(base, req.item.item.id, req.source, it) }),
                )
                else -> StreamSpec(
                    url = JellyfinStreams.hls(base, req.item.item.id, req.source, a, req.audio, req.sessionId, deviceId),
                    method = a.method,
                    isHls = true,
                    sidecars = listOfNotNull(
                        req.subtitle?.takeIf { a.burnSubtitle == null }?.let { localSidecar(it) ?: JellyfinStreams.subtitle(base, req.item.item.id, req.source, it) },
                    ),
                    sessionId = req.sessionId,
                )
            }
        }
    }

    /** A subtitle file on this device (downloaded on demand): loaded as-is next to any stream. */
    private fun localSidecar(sub: SubtitleTrack): SidecarSubtitle? {
        val uri = sub.localUri ?: return null
        return SidecarSubtitle(sub.id, uri, sidecarMime(sub.format), sub.language, sub.displayTitle ?: sub.title, sub.isForced)
    }

    private fun sidecarMime(f: SubtitleFormat) = when (f) {
        SubtitleFormat.ASS, SubtitleFormat.SSA -> "text/x-ssa"
        SubtitleFormat.VTT -> "text/vtt"
        SubtitleFormat.TTML -> "application/ttml+xml"
        else -> "application/x-subrip"
    }

    private fun plexSidecar(base: String, sub: SubtitleTrack): SidecarSubtitle? {
        if (!sub.external || sub.format.isImage) return null
        val url = PlexStreams.externalSubtitle(base, sub) ?: return null
        return SidecarSubtitle(sub.id, url, sidecarMime(sub.format), sub.language, sub.displayTitle ?: sub.title, sub.isForced)
    }
}

/** Roku BIF trick-play index (Plex `indexes/sd`). Pure parsing; bytes are fetched by range. */
object Bif {
    const val HEADER_SIZE = 64
    private val MAGIC = byteArrayOf(0x89.toByte(), 0x42, 0x49, 0x46, 0x0d, 0x0a, 0x1a, 0x0a)

    data class Header(val count: Int, val intervalMs: Long)

    /** Frame [i] lives at bytes [offsets[i], offsets[i+1]). */
    class Index(val intervalMs: Long, val timestampsMs: LongArray, val offsets: LongArray) {
        val count: Int get() = timestampsMs.size

        /** The frame shown at [positionMs] (last frame whose time ≤ position). */
        fun frameAt(positionMs: Long): Int {
            if (count == 0) return -1
            var lo = 0
            var hi = count - 1
            while (lo < hi) {
                val mid = (lo + hi + 1) ushr 1
                if (timestampsMs[mid] <= positionMs) lo = mid else hi = mid - 1
            }
            return lo
        }

        fun range(frame: Int): LongRange? {
            if (frame !in 0 until count) return null
            val start = offsets[frame]
            val end = offsets[frame + 1] - 1
            return if (end >= start) start..end else null
        }
    }

    fun header(b: ByteArray): Header? {
        if (b.size < HEADER_SIZE) return null
        for (i in MAGIC.indices) if (b[i] != MAGIC[i]) return null
        val count = u32(b, 12).toInt()
        val interval = u32(b, 16).let { if (it == 0L) 1000L else it }
        if (count <= 0 || count > 200_000) return null
        return Header(count, interval)
    }

    /** Bytes needed for the header + index table (count + 1 entries, 8 bytes each). */
    fun indexBytes(h: Header): Int = HEADER_SIZE + (h.count + 1) * 8

    /** [b] = the file's first [indexBytes] bytes. */
    fun index(b: ByteArray, h: Header): Index? {
        if (b.size < indexBytes(h)) return null
        val ts = LongArray(h.count)
        val off = LongArray(h.count + 1)
        for (i in 0..h.count) {
            val p = HEADER_SIZE + i * 8
            val t = u32(b, p)
            off[i] = u32(b, p + 4)
            if (i < h.count) ts[i] = if (t == 0xFFFFFFFFL) Long.MAX_VALUE else t * h.intervalMs
        }
        return Index(h.intervalMs, ts, off)
    }

    private fun u32(b: ByteArray, p: Int): Long =
        (b[p].toLong() and 0xFF) or ((b[p + 1].toLong() and 0xFF) shl 8) or
            ((b[p + 2].toLong() and 0xFF) shl 16) or ((b[p + 3].toLong() and 0xFF) shl 24)
}
