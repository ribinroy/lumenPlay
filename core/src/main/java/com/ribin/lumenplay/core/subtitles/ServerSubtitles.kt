package com.ribin.lumenplay.core.subtitles

import com.ribin.lumenplay.core.ClientIdentity
import com.ribin.lumenplay.core.jellyfinHeaders
import com.ribin.lumenplay.core.library.label
import com.ribin.lumenplay.core.model.JellyfinSession
import com.ribin.lumenplay.core.model.PlexSession
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.model.ServerSession
import com.ribin.lumenplay.core.net.Http
import com.ribin.lumenplay.core.net.apiUrl
import com.ribin.lumenplay.core.net.exchange
import com.ribin.lumenplay.core.playback.SubtitleTrack
import com.ribin.lumenplay.core.plexHeaders
import com.ribin.lumenplay.core.prefs.Languages
import com.ribin.lumenplay.core.util.Js
import com.ribin.lumenplay.core.util.bool
import com.ribin.lumenplay.core.util.double
import com.ribin.lumenplay.core.util.int
import com.ribin.lumenplay.core.util.obj
import com.ribin.lumenplay.core.util.objects
import com.ribin.lumenplay.core.util.str
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import com.ribin.lumenplay.core.net.runSuspendCatching

/**
 * Subtitle search through the title's own server: the server finds the file (Jellyfin / Emby: its
 * subtitle provider plugin, e.g. OpenSubtitles; Plex: its built-in on-demand subtitles) and keeps
 * it next to the video, as an external subtitle stream every client sees. The app never talks to
 * a subtitle site itself.
 *
 * Jellyfin / Emby:
 *  - `GET  /Items/{itemId}/RemoteSearch/Subtitles/{language}` lists (language: ISO 639-2, "eng")
 *  - `POST /Items/{itemId}/RemoteSearch/Subtitles/{subtitleId}` downloads to the server
 *
 * Plex (as Plex Web and python-plexapi `Video.searchSubtitles` / `downloadSubtitles`):
 *  - `GET  /library/metadata/{ratingKey}/subtitles?language=en&hearingImpaired=0&forced=0` lists
 *    (language: ISO 639-1) — `Stream` entries whose `key` identifies the result
 *  - `PUT  /library/metadata/{ratingKey}/subtitles?key={that key}` downloads (asynchronously)
 */
class ServerSubtitlesUnavailable(message: String, val reason: Reason) : IOException(message) {
    enum class Reason {
        /** Nothing came back: no subtitle provider (Jellyfin / Emby plugin) or nothing found. */
        NO_PROVIDER,
        /** HTTP 401 / 403: this account may not manage subtitles on the server. */
        NO_PERMISSION,
        /** Any other HTTP error or a network failure. */
        FAILED,
    }
}

/** One subtitle a server's search found. */
data class OnlineSubtitle(
    /** The server's id for it: Jellyfin / Emby RemoteSubtitleInfo `Id`, Plex the result's `key`. */
    val id: String,
    /** The language code as the server gave it ("eng", "en"). */
    val languageCode: String,
    /** ISO 639-2/B when known ("eng"), else null. */
    val language: String?,
    val release: String,
    val fileName: String? = null,
    val downloads: Int = 0,
    val hearingImpaired: Boolean = false,
    /** AI / machine translated (usually worse — sorted last, labelled). */
    val machineTranslated: Boolean = false,
    val foreignPartsOnly: Boolean = false,
    val fps: Double? = null,
    val uploader: String? = null,
    /** The server's subtitle provider ("Open Subtitles"). */
    val provider: String? = null,
    /** The server says it matches this exact file (Jellyfin hash match, Plex perfect match). */
    val hashMatch: Boolean = false,
    /** Plex's match score (higher is better); 0 elsewhere. */
    val score: Int = 0,
) {
    /** Stable per result list. */
    val key: String get() = "srv:$id"
}

/** The sheet's words for what a server's search said (TV, phone, web: spec/cases/subtitle-search.json). */
object SubtitleSearchText {
    fun nothingFound(kind: ServerKind, serverName: String, languages: String): String = when (kind) {
        ServerKind.PLEX -> "Nothing found on $serverName in $languages."
        else -> "Nothing found on $serverName in $languages. If no title ever finds any, check that the OpenSubtitles plugin is installed and signed in on the server."
    }

    fun noPermission(kind: ServerKind, serverName: String): String = when (kind) {
        ServerKind.PLEX -> "Your account on $serverName isn't allowed to add subtitles. The server's owner can."
        else -> "Your account on $serverName isn't allowed to manage subtitles. An administrator can allow it in the server's user settings."
    }

    fun unreachable(serverName: String): String = "Couldn't reach $serverName."

    fun failed(serverName: String, code: Int): String = "$serverName couldn't search for subtitles (HTTP $code)."

    fun notListedYet(serverName: String): String = "$serverName saved the subtitle but doesn't list it yet. Play the title again in a moment."

    /** "English · German". */
    fun languages(codes: List<String>): String = codes.joinToString(" · ") { Languages.name(it) }
}

object ServerSubtitlesParser {
    /** Jellyfin / Emby RemoteSubtitleInfo[] (Jellyfin 10.8+ and Emby field names) → results (answer order). */
    fun jellyfin(json: String): List<OnlineSubtitle> {
        val arr = runCatching { Js.parseArray(json) }.getOrNull() ?: return emptyList()
        return arr.objects().mapNotNull(::jellyfinResult)
    }

    private fun jellyfinResult(o: JsonObject): OnlineSubtitle? {
        val id = o.str("Id")?.takeIf { it.isNotBlank() } ?: return null
        val code = o.str("ThreeLetterISOLanguageName") ?: o.str("Language") ?: ""
        val name = o.str("Name")?.takeIf { it.isNotBlank() }
        val format = o.str("Format")?.takeIf { it.isNotBlank() }
        return OnlineSubtitle(
            id = id,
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
            provider = o.str("ProviderName")?.takeIf { it.isNotBlank() },
            hashMatch = o.bool("IsHashMatch") == true,
        )
    }

    /** Plex `MediaContainer.Stream[]` of `/library/metadata/{id}/subtitles` → results (answer order). */
    fun plex(json: String): List<OnlineSubtitle> {
        val mc = runCatching { Js.parseObject(json) }.getOrNull()?.obj("MediaContainer") ?: return emptyList()
        return ((mc["Stream"] as? JsonArray) ?: return emptyList()).objects().mapNotNull(::plexResult)
    }

    private fun plexResult(o: JsonObject): OnlineSubtitle? {
        val key = o.str("key") ?: return null
        val code = o.str("languageCode") ?: o.str("language") ?: ""
        val provider = o.str("providerTitle")
        val format = (o.str("format") ?: o.str("codec"))?.uppercase()
        return OnlineSubtitle(
            id = key,
            languageCode = code,
            language = Languages.normalize(code) ?: Languages.normalize(o.str("language")),
            release = o.str("title") ?: o.str("displayTitle") ?: listOfNotNull(provider, format).joinToString(" · ").ifBlank { key },
            hearingImpaired = o.bool("hearingImpaired") == true,
            foreignPartsOnly = o.bool("forced") == true,
            provider = provider,
            hashMatch = o.bool("perfectMatch") == true,
            score = o.int("score") ?: 0,
        )
    }

    /**
     * Rank within the searched [languages] order: exact file matches first, human translations
     * before machine ones, then the most downloaded / best scored.
     */
    fun rank(found: List<OnlineSubtitle>, languages: List<String>): List<OnlineSubtitle> {
        val order = languages.mapNotNull { Languages.normalize(it) }
        return found.sortedWith(
            compareBy<OnlineSubtitle>(
                { r -> order.indexOf(r.language).let { if (it < 0) order.size else it } },
                { !it.hashMatch },
                { it.machineTranslated },
                { -it.downloads },
                { -it.score },
            ),
        )
    }

    /** The languages to ask Jellyfin / Emby for: ISO 639-2 codes, each once. */
    fun jellyfinLanguages(languages: List<String>): List<String> =
        languages.mapNotNull { Languages.normalize(it) ?: it.trim().takeIf(String::isNotEmpty) }.distinct()

    /** The languages to ask Plex for: ISO 639-1 codes ("en") where known, each once. */
    fun plexLanguages(languages: List<String>): List<String> =
        languages.mapNotNull { l ->
            val n = Languages.normalize(l)
            Languages.ALL.firstOrNull { it.code == n }?.iso1 ?: l.trim().takeIf(String::isNotEmpty)
        }.distinct()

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

/** The server side of "Search online…" for Jellyfin / Emby and Plex servers. */
class ServerSubtitles(
    private val identity: ClientIdentity,
    private val http: OkHttpClient = Http.client,
) {
    /**
     * Search [languages] (ISO 639-2/B, priority order) for [itemId] ([mediaSourceId]: the playing
     * version, Emby). Best first. Throws [ServerSubtitlesUnavailable] (also when nothing is found).
     */
    suspend fun search(session: ServerSession, itemId: String, mediaSourceId: String?, languages: List<String>): List<OnlineSubtitle> {
        val found = ArrayList<OnlineSubtitle>()
        var failure: ServerSubtitlesUnavailable? = null
        val codes = when (session) {
            is JellyfinSession -> ServerSubtitlesParser.jellyfinLanguages(languages)
            is PlexSession -> ServerSubtitlesParser.plexLanguages(languages)
        }
        for (lang in codes) {
            try {
                found += when (session) {
                    is JellyfinSession -> ServerSubtitlesParser.jellyfin(send(jellyfinRequest(session, itemId, lang, mediaSourceId, search = true).get(), session))
                    is PlexSession -> ServerSubtitlesParser.plex(send(plexRequest(session, itemId) {
                        addQueryParameter("language", lang)
                        addQueryParameter("hearingImpaired", "0")
                        addQueryParameter("forced", "0")
                    }.get(), session))
                }
            } catch (e: ServerSubtitlesUnavailable) {
                if (e.reason == ServerSubtitlesUnavailable.Reason.NO_PERMISSION) throw e // the other languages would be refused too
                failure = failure ?: e
            }
        }
        if (found.isEmpty()) {
            throw failure ?: ServerSubtitlesUnavailable(
                SubtitleSearchText.nothingFound(session.server.kind, session.server.name, SubtitleSearchText.languages(languages)),
                ServerSubtitlesUnavailable.Reason.NO_PROVIDER,
            )
        }
        return ServerSubtitlesParser.rank(found.distinctBy { it.id }, languages)
    }

    /** Have the server download [subtitleId] (an [OnlineSubtitle.id]) for the item: it becomes an external stream. */
    suspend fun download(session: ServerSession, itemId: String, mediaSourceId: String?, subtitleId: String) {
        val b = when (session) {
            is JellyfinSession -> jellyfinRequest(session, itemId, subtitleId, mediaSourceId, search = false).post(ByteArray(0).toRequestBody(null))
            is PlexSession -> plexRequest(session, itemId) { addQueryParameter("key", subtitleId) }.put(ByteArray(0).toRequestBody(null))
        }
        send(b, session)
    }

    private fun jellyfinRequest(session: JellyfinSession, itemId: String, last: String, mediaSourceId: String?, search: Boolean): Request.Builder =
        Request.Builder().url(session.baseUrl.apiUrl("Items/$itemId/RemoteSearch/Subtitles") {
            addPathSegment(last)
            if (search) addQueryParameter("IsPerfectMatch", "false")
            mediaSourceId?.let { addQueryParameter("MediaSourceId", it) } // Emby; Jellyfin ignores it
        }).jellyfinHeaders(identity, session.token, session.server.kind)

    private fun plexRequest(session: PlexSession, ratingKey: String, query: okhttp3.HttpUrl.Builder.() -> Unit): Request.Builder =
        Request.Builder().url(session.baseUrl.apiUrl("library/metadata") {
            addPathSegment(ratingKey)
            addPathSegment("subtitles")
            query()
        }).plexHeaders(identity, session.token)

    private suspend fun send(b: Request.Builder, session: ServerSession): String {
        val name = session.server.name
        val r = try {
            http.exchange(b.build())
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            throw ServerSubtitlesUnavailable(SubtitleSearchText.unreachable(name), ServerSubtitlesUnavailable.Reason.FAILED)
        }
        return when {
            r.isSuccessful -> r.text
            r.code == 401 || r.code == 403 -> throw ServerSubtitlesUnavailable(
                SubtitleSearchText.noPermission(session.server.kind, name), ServerSubtitlesUnavailable.Reason.NO_PERMISSION,
            )
            else -> throw ServerSubtitlesUnavailable(SubtitleSearchText.failed(name, r.code), ServerSubtitlesUnavailable.Reason.FAILED)
        }
    }

    companion object {
        /**
         * Poll [load] (the item's subtitle streams) until the downloaded track shows up: the
         * server lists it once its metadata refresh ran, usually within a second or two (Plex
         * downloads in the background: a few seconds).
         */
        suspend fun awaitNewTrack(
            before: List<SubtitleTrack>,
            language: String?,
            delaysMs: List<Long> = listOf(500, 1000, 1500, 2000, 3000, 4000, 5000),
            load: suspend () -> List<SubtitleTrack>,
        ): SubtitleTrack? {
            for (d in listOf(0L) + delaysMs) {
                if (d > 0) delay(d)
                val after = runSuspendCatching { load() }.getOrNull() ?: continue
                ServerSubtitlesParser.newTrack(before, after, language)?.let { return it }
            }
            return null
        }
    }
}

/** One search: [results] from the server named [label] ("Jellyfin", "Plex", "Emby"). */
data class SubtitleSearchResult(val label: String, val results: List<OnlineSubtitle>)

/**
 * "Search online…" for the version that is playing: always its own server (the one that owns that
 * version — Plex, Jellyfin or Emby), never another server that has the same title, as the
 * subtitle is kept next to that version's file. Pure orchestration ([server] is passed in; tests
 * use fakes): errors ([ServerSubtitlesUnavailable]) reach the caller.
 */
class SubtitleSearch(
    val kind: ServerKind,
    private val server: suspend (List<String>) -> List<OnlineSubtitle>,
) {
    /** The sheet's source name and the "Search online…" row's tag. */
    val label: String get() = via(kind)

    suspend fun search(languages: List<String>): SubtitleSearchResult = SubtitleSearchResult(label, server(languages))

    companion object {
        /** Who "Search online…" asks for a version of [kind]: its own server ("Plex", "Jellyfin", "Emby"). */
        fun via(kind: ServerKind): String = kind.label()
    }
}
