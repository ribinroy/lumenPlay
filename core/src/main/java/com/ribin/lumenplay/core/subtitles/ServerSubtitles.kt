package com.ribin.lumenplay.core.subtitles

import com.ribin.lumenplay.core.ClientIdentity
import com.ribin.lumenplay.core.jellyfinHeaders
import com.ribin.lumenplay.core.model.JellyfinSession
import com.ribin.lumenplay.core.net.Http
import com.ribin.lumenplay.core.net.exchange
import com.ribin.lumenplay.core.net.trimUrl
import com.ribin.lumenplay.core.playback.SubtitleTrack
import com.ribin.lumenplay.core.prefs.Languages
import com.ribin.lumenplay.core.util.Js
import com.ribin.lumenplay.core.util.bool
import com.ribin.lumenplay.core.util.double
import com.ribin.lumenplay.core.util.int
import com.ribin.lumenplay.core.util.objects
import com.ribin.lumenplay.core.util.str
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

/**
 * Subtitle search through the title's own server (Jellyfin / Emby "RemoteSearch"): the server's
 * subtitle provider plugin finds the file and the server keeps it next to the video, as an
 * external subtitle stream every client sees. Plex has no such API — [SubtitleSearch] falls
 * back to OpenSubtitles (a file on this device) for Plex titles and whenever this can't be used.
 *
 *  - `GET  /Items/{itemId}/RemoteSearch/Subtitles/{language}` lists (language: ISO 639-2, "eng")
 *  - `POST /Items/{itemId}/RemoteSearch/Subtitles/{subtitleId}` downloads to the server
 */
class ServerSubtitlesUnavailable(message: String, val reason: Reason) : IOException(message) {
    enum class Reason {
        /** Nothing came back: no subtitle provider plugin installed (or it found nothing). */
        NO_PROVIDER,
        /** HTTP 401 / 403: this account may not manage subtitles on the server. */
        NO_PERMISSION,
        /** Any other HTTP error or a network failure. */
        FAILED,
    }
}

object ServerSubtitlesParser {
    /** RemoteSubtitleInfo[] (Jellyfin 10.8+ and Emby field names) → results, best first. */
    fun results(json: String): List<OnlineSubtitle> {
        val arr = runCatching { Js.parseArray(json) }.getOrNull() ?: return emptyList()
        return arr.objects().mapNotNull(::result)
    }

    private fun result(o: JsonObject): OnlineSubtitle? {
        val id = o.str("Id")?.takeIf { it.isNotBlank() } ?: return null
        val code = o.str("ThreeLetterISOLanguageName") ?: o.str("Language") ?: ""
        val name = o.str("Name")?.takeIf { it.isNotBlank() }
        val format = o.str("Format")?.takeIf { it.isNotBlank() }
        return OnlineSubtitle(
            fileId = 0L,
            languageCode = code,
            language = Languages.normalize(code),
            release = name ?: listOfNotNull(o.str("ProviderName"), format).joinToString(" · ").ifBlank { id },
            fileName = name,
            downloads = o.int("DownloadCount") ?: 0,
            hearingImpaired = o.bool("HearingImpaired") == true || o.bool("IsHearingImpaired") == true,
            machineTranslated = o.bool("MachineTranslated") == true || o.bool("AiTranslated") == true,
            foreignPartsOnly = o.bool("Forced") == true || o.bool("IsForced") == true,
            fps = o.double("FrameRate")?.takeIf { it > 0 },
            uploader = o.str("Author"),
            serverId = id,
            provider = o.str("ProviderName")?.takeIf { it.isNotBlank() },
            hashMatch = o.bool("IsHashMatch") == true,
        )
    }

    /**
     * Rank within the searched [languages] order: exact file (hash) matches first, human
     * translations before machine ones, then the most downloaded.
     */
    fun rank(found: List<OnlineSubtitle>, languages: List<String>): List<OnlineSubtitle> {
        val order = languages.mapNotNull { Languages.normalize(it) }
        return found.sortedWith(
            compareBy<OnlineSubtitle>(
                { r -> order.indexOf(r.language).let { if (it < 0) order.size else it } },
                { !it.hashMatch },
                { it.machineTranslated },
                { -it.downloads },
            ),
        )
    }

    /**
     * The track a server download added: an external stream of [after] that wasn't in [before]
     * (matched on language + codec + title, as indexes may shift when a sidecar appears), the
     * one in [language] first. Null while the server hasn't listed it yet.
     */
    fun newTrack(before: List<SubtitleTrack>, after: List<SubtitleTrack>, language: String?): SubtitleTrack? {
        val remaining = before.filter { it.external && !it.isLocal }.toMutableList()
        val fresh = after.filter { it.external && !it.isLocal }.filter { t ->
            val same = remaining.firstOrNull { it.language == t.language && it.codec == t.codec && it.title == t.title }
            if (same != null) { remaining.remove(same); false } else true
        }
        val lang = Languages.normalize(language)
        return fresh.firstOrNull { lang != null && Languages.normalize(it.language) == lang } ?: fresh.firstOrNull()
    }
}

/** The server side of [SubtitleSearch] for one Jellyfin / Emby server. */
class ServerSubtitles(
    private val identity: ClientIdentity,
    private val http: OkHttpClient = Http.client,
) {
    /** Search [languages] (ISO 639-2/B, priority order). Throws [ServerSubtitlesUnavailable]. */
    suspend fun search(session: JellyfinSession, itemId: String, mediaSourceId: String?, languages: List<String>): List<OnlineSubtitle> {
        val found = ArrayList<OnlineSubtitle>()
        var failure: ServerSubtitlesUnavailable? = null
        for (lang in languages.mapNotNull { Languages.normalize(it) ?: it.takeIf(String::isNotBlank) }.distinct()) {
            val url = url(session, "Items/$itemId/RemoteSearch/Subtitles") {
                addPathSegment(lang)
                addQueryParameter("IsPerfectMatch", "false")
                mediaSourceId?.let { addQueryParameter("MediaSourceId", it) } // Emby; Jellyfin ignores it
            }
            try {
                found += ServerSubtitlesParser.results(send(Request.Builder().url(url).get(), session))
            } catch (e: ServerSubtitlesUnavailable) {
                if (e.reason == ServerSubtitlesUnavailable.Reason.NO_PERMISSION) throw e
                failure = failure ?: e
            }
        }
        if (found.isEmpty()) throw failure ?: ServerSubtitlesUnavailable("${session.server.name} found no subtitles.", ServerSubtitlesUnavailable.Reason.NO_PROVIDER)
        return ServerSubtitlesParser.rank(found.distinctBy { it.serverId }, languages)
    }

    /** Have the server download [subtitleId] for the item (it becomes an external stream). */
    suspend fun download(session: JellyfinSession, itemId: String, mediaSourceId: String?, subtitleId: String) {
        val url = url(session, "Items/$itemId/RemoteSearch/Subtitles") {
            addPathSegment(subtitleId)
            mediaSourceId?.let { addQueryParameter("MediaSourceId", it) }
        }
        send(Request.Builder().url(url).post(ByteArray(0).toRequestBody(null)), session)
    }

    private fun url(session: JellyfinSession, path: String, extra: HttpUrl.Builder.() -> Unit): HttpUrl =
        session.baseUrl.trimUrl().toHttpUrl().newBuilder().addPathSegments(path).apply(extra).build()

    private suspend fun send(b: Request.Builder, session: JellyfinSession): String {
        val r = try {
            http.exchange(b.jellyfinHeaders(identity, session.token).build())
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            throw ServerSubtitlesUnavailable("Couldn't reach ${session.server.name}.", ServerSubtitlesUnavailable.Reason.FAILED)
        }
        return when {
            r.isSuccessful -> r.text
            r.code == 401 || r.code == 403 -> throw ServerSubtitlesUnavailable(
                "Your account on ${session.server.name} isn't allowed to manage subtitles.", ServerSubtitlesUnavailable.Reason.NO_PERMISSION,
            )
            else -> throw ServerSubtitlesUnavailable("${session.server.name} couldn't search for subtitles (HTTP ${r.code}).", ServerSubtitlesUnavailable.Reason.FAILED)
        }
    }

    companion object {
        /**
         * Poll [load] (the item's subtitle streams) until the downloaded track shows up: the
         * server lists it once its metadata refresh ran, usually within a second or two.
         */
        suspend fun awaitNewTrack(
            before: List<SubtitleTrack>,
            language: String?,
            delaysMs: List<Long> = listOf(500, 1000, 1500, 2000, 3000, 4000),
            load: suspend () -> List<SubtitleTrack>,
        ): SubtitleTrack? {
            for (d in listOf(0L) + delaysMs) {
                if (d > 0) delay(d)
                val after = runCatching { load() }.getOrElse { if (it is CancellationException) throw it; null } ?: continue
                ServerSubtitlesParser.newTrack(before, after, language)?.let { return it }
            }
            return null
        }
    }
}

/** Where a subtitle search ran. */
enum class SubtitleSource { SERVER, OPENSUBTITLES }

/** One search: [results] from [source] ([label]: "Jellyfin", "OpenSubtitles"). */
data class SubtitleSearchResult(val source: SubtitleSource, val label: String, val results: List<OnlineSubtitle>)

/**
 * "Search online…": the title's server first when it has a subtitle search (Jellyfin / Emby:
 * [server] non-null), OpenSubtitles when it hasn't (Plex), finds nothing, fails or refuses
 * this account (401 / 403). Pure orchestration — both searches are passed in (tests use fakes).
 */
class SubtitleSearch(
    private val serverLabel: String,
    private val server: (suspend (List<String>) -> List<OnlineSubtitle>)?,
    private val openSubtitles: suspend (List<String>) -> List<OnlineSubtitle>,
) {
    /** Why the server wasn't used (null: it was, or there is none) — for logs. */
    var serverSkipped: ServerSubtitlesUnavailable? = null
        private set

    suspend fun search(languages: List<String>): SubtitleSearchResult {
        if (server != null) {
            try {
                return SubtitleSearchResult(SubtitleSource.SERVER, serverLabel, server.invoke(languages))
            } catch (e: ServerSubtitlesUnavailable) {
                serverSkipped = e
            }
        }
        return SubtitleSearchResult(SubtitleSource.OPENSUBTITLES, OPENSUBTITLES, openSubtitles(languages))
    }

    companion object {
        const val OPENSUBTITLES = "OpenSubtitles"
    }
}
