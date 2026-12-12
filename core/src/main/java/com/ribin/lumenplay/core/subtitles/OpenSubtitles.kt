package com.ribin.lumenplay.core.subtitles

import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.net.Http
import com.ribin.lumenplay.core.net.await
import com.ribin.lumenplay.core.net.exchange
import com.ribin.lumenplay.core.net.trimUrl
import com.ribin.lumenplay.core.prefs.Languages
import com.ribin.lumenplay.core.util.Js
import com.ribin.lumenplay.core.util.arr
import com.ribin.lumenplay.core.util.bool
import com.ribin.lumenplay.core.util.double
import com.ribin.lumenplay.core.util.int
import com.ribin.lumenplay.core.util.long
import com.ribin.lumenplay.core.util.obj
import com.ribin.lumenplay.core.util.objects
import com.ribin.lumenplay.core.util.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/**
 * On-demand subtitle search via the OpenSubtitles.com REST API (pure Kotlin + OkHttp, no UI).
 * Talks to OpenSubtitles only — never to the user's Plex / Jellyfin;
 * a downloaded file lives on this device and is loaded by the player as a sidecar.
 *
 * Needs the user's own API key; signing in is optional (more downloads per day than the
 * anonymous per-IP quota).
 */

/** The user's OpenSubtitles.com credentials (stored encrypted on the device). */
data class OpenSubtitlesAccount(
    val apiKey: String,
    val username: String? = null,
    val password: String? = null,
) {
    val configured: Boolean get() = apiKey.isNotBlank()
    val signsIn: Boolean get() = !username.isNullOrBlank() && !password.isNullOrBlank()

    override fun toString() = "OpenSubtitlesAccount(key=${apiKey.isNotBlank()}, user=${username != null})"
}

/** What to search for, built from the title being played. */
data class SubtitleQuery(
    val imdbId: Long? = null,
    val tmdbId: Long? = null,
    /** Movie title, or the series title for an episode. */
    val title: String? = null,
    val year: Int? = null,
    val season: Int? = null,
    val episode: Int? = null,
    val isEpisode: Boolean = false,
) {
    companion object {
        fun of(item: MediaItem): SubtitleQuery {
            val episode = item.type == MediaType.EPISODE
            return SubtitleQuery(
                imdbId = item.ids.imdb?.removePrefix("tt")?.toLongOrNull(),
                tmdbId = item.ids.tmdb?.toLongOrNull(),
                title = (if (episode) item.seriesTitle else item.title)?.takeIf { it.isNotBlank() },
                year = item.year.takeIf { !episode },
                season = item.seasonNumber.takeIf { episode },
                episode = item.episodeNumber.takeIf { episode },
                isEpisode = episode,
            )
        }
    }
}

/** One search result (one downloadable file). */
data class OnlineSubtitle(
    val fileId: Long,
    /** OpenSubtitles' code ("en", "pt-BR"). */
    val languageCode: String,
    /** ISO 639-2/B when known ("eng"), else null. */
    val language: String?,
    val release: String,
    val fileName: String? = null,
    val downloads: Int = 0,
    val hearingImpaired: Boolean = false,
    /** AI / machine translated (usually worse — sorted last, labelled). */
    val machineTranslated: Boolean = false,
    val trusted: Boolean = false,
    val foreignPartsOnly: Boolean = false,
    val fps: Double? = null,
    val uploader: String? = null,
    /** A result of the title's server's own search ([ServerSubtitles]): its RemoteSubtitleInfo id. Null = OpenSubtitles. */
    val serverId: String? = null,
    /** The server's subtitle provider ("Open Subtitles"), for server results. */
    val provider: String? = null,
    /** The server says it matches this exact file (hash match). */
    val hashMatch: Boolean = false,
) {
    /** Stable per result list (OpenSubtitles file id, or the server's id). */
    val key: String get() = serverId?.let { "srv:$it" } ?: "os:$fileId"
}

/** A downloaded subtitle, UTF-8 text. */
data class DownloadedSubtitle(val text: String, val fileName: String?, val remaining: Int?)

class OpenSubtitlesException(message: String, val kind: Kind) : IOException(message) {
    enum class Kind { NO_KEY, BAD_KEY, BAD_LOGIN, QUOTA, NETWORK, OTHER }
}

class OpenSubtitlesClient(
    private val account: OpenSubtitlesAccount,
    private val userAgent: String,
    private val http: OkHttpClient = Http.client,
    private val baseUrl: String = DEFAULT_BASE,
) {
    @Volatile private var token: String? = null
    /** Signed-in users may be sent to another host (`base_url`, e.g. VIP). */
    @Volatile private var apiBase: String = baseUrl.trimUrl()

    /**
     * Search in [languages] (ISO 639-2/B, priority order). Tries the provider ids first, then
     * a title (+ season / episode) search when the ids find nothing. Sorted best-first.
     */
    suspend fun search(query: SubtitleQuery, languages: List<String>): List<OnlineSubtitle> {
        requireKey()
        val codes = OpenSubtitlesParser.languageCodes(languages)
        for (url in OpenSubtitlesParser.searchUrls(apiBase, query, codes)) {
            val body = call(Request.Builder().url(url).get())
            val found = OpenSubtitlesParser.searchResults(body)
            if (found.isNotEmpty()) return OpenSubtitlesParser.rank(found, languages)
        }
        return emptyList()
    }

    /** Ask for the file's link (counts against the quota), then fetch it as UTF-8 text. */
    suspend fun download(fileId: Long): DownloadedSubtitle {
        requireKey()
        if (account.signsIn && token == null) login()
        val payload = buildJsonObject { put("file_id", fileId); put("sub_format", "srt") }.toString()
        val req = Request.Builder().url("$apiBase/download".toHttpUrl())
            .post(payload.toRequestBody(JSON))
        val body = try {
            call(req, auth = true)
        } catch (e: OpenSubtitlesException) {
            // an expired sign-in: once more with a fresh token
            if (e.kind != OpenSubtitlesException.Kind.BAD_KEY || token == null) throw e
            token = null
            login()
            call(req, auth = true)
        }
        val link = OpenSubtitlesParser.downloadLink(body)
        val bytes = withContext(Dispatchers.IO) {
            try {
                http.newCall(Request.Builder().url(link.url).get().header("User-Agent", userAgent).build()).await().use { r ->
                    if (!r.isSuccessful) throw OpenSubtitlesException("The subtitle file couldn't be fetched (HTTP ${r.code}).", OpenSubtitlesException.Kind.OTHER)
                    val src = r.body?.source() ?: throw OpenSubtitlesException("Empty subtitle file.", OpenSubtitlesException.Kind.OTHER)
                    if (src.request(MAX_FILE_BYTES + 1)) throw OpenSubtitlesException("The subtitle file is too large.", OpenSubtitlesException.Kind.OTHER)
                    src.buffer.readByteArray()
                }
            } catch (e: OpenSubtitlesException) {
                throw e
            } catch (e: IOException) {
                throw OpenSubtitlesException("Couldn't reach OpenSubtitles.", OpenSubtitlesException.Kind.NETWORK)
            }
        }
        return DownloadedSubtitle(OpenSubtitlesParser.toUtf8(bytes), link.fileName, link.remaining)
    }

    /** Check the key (and the sign-in, if any) — Settings' "Test" action. */
    suspend fun verify() {
        requireKey()
        if (account.signsIn) login()
        else call(Request.Builder().url("$apiBase/infos/formats".toHttpUrl()).get())
    }

    private suspend fun login() {
        val payload = buildJsonObject { put("username", account.username.orEmpty()); put("password", account.password.orEmpty()) }.toString()
        val body = try {
            call(Request.Builder().url("$baseUrl/login".toHttpUrl()).post(payload.toRequestBody(JSON)))
        } catch (e: OpenSubtitlesException) {
            if (e.kind == OpenSubtitlesException.Kind.BAD_KEY) throw OpenSubtitlesException("OpenSubtitles didn't accept the username or password.", OpenSubtitlesException.Kind.BAD_LOGIN)
            throw e
        }
        val o = runCatching { Js.parseObject(body) }.getOrNull()
        token = o?.str("token") ?: throw OpenSubtitlesException("OpenSubtitles sign-in failed.", OpenSubtitlesException.Kind.BAD_LOGIN)
        o.str("base_url")?.let { host -> if (baseUrl == DEFAULT_BASE && host.matches(HOST)) apiBase = "https://$host/api/v1" }
    }

    private fun requireKey() {
        if (!account.configured) throw OpenSubtitlesException("Add an OpenSubtitles API key in Settings → Subtitles.", OpenSubtitlesException.Kind.NO_KEY)
    }

    private suspend fun call(b: Request.Builder, auth: Boolean = false): String {
        val req = b.header("Api-Key", account.apiKey.trim())
            .header("User-Agent", userAgent)
            .header("Accept", "application/json")
            .apply { if (auth) token?.let { header("Authorization", "Bearer $it") } }
            .build()
        val r = try {
            http.exchange(req)
        } catch (e: IOException) {
            throw OpenSubtitlesException("Couldn't reach OpenSubtitles.", OpenSubtitlesException.Kind.NETWORK)
        }
        if (r.isSuccessful) return r.text
        val msg = runCatching { Js.parseObject(r.text) }.getOrNull()?.let { it.str("message") ?: it.arr("errors")?.firstOrNull()?.toString()?.trim('"') }
        throw when (r.code) {
            401, 403 -> OpenSubtitlesException("OpenSubtitles didn't accept the API key.", OpenSubtitlesException.Kind.BAD_KEY)
            406, 429 -> OpenSubtitlesException(msg ?: "OpenSubtitles download limit reached — try again later.", OpenSubtitlesException.Kind.QUOTA)
            else -> OpenSubtitlesException(msg ?: "OpenSubtitles returned an error (HTTP ${r.code}).", OpenSubtitlesException.Kind.OTHER)
        }
    }

    companion object {
        const val DEFAULT_BASE = "https://api.opensubtitles.com/api/v1"
        private const val MAX_FILE_BYTES = 4L * 1024 * 1024
        private val JSON = "application/json".toMediaType()
        private val HOST = Regex("^[a-z0-9.-]+\\.opensubtitles\\.(com|org)$")
    }
}

/** Pure request / response helpers (JVM-tested). */
object OpenSubtitlesParser {

    /** ISO 639-1 codes OpenSubtitles wants ("en,de"), from 639-2 prefs; unknown codes dropped. */
    fun languageCodes(languages: List<String>): List<String> =
        languages.mapNotNull { l -> Languages.ALL.firstOrNull { it.code == Languages.normalize(l) }?.iso1 }
            .flatMap { if (it == "pt") listOf("pt-pt", "pt-br") else listOf(it) }
            .distinct()

    /**
     * Search URLs in the order to try. Parameters sorted and lower-cased as the API asks
     * (otherwise it answers with a redirect).
     */
    fun searchUrls(base: String, q: SubtitleQuery, languages: List<String>): List<HttpUrl> {
        val out = mutableListOf<Map<String, String>>()
        val type = if (q.isEpisode) "episode" else "movie"
        q.imdbId?.let { out += mapOf("imdb_id" to it.toString(), "type" to type) }
        // TMDb ids on an episode are the episode's own and not reliably indexed: movies only
        if (!q.isEpisode) q.tmdbId?.let { out += mapOf("tmdb_id" to it.toString(), "type" to type) }
        q.title?.let { t ->
            out += buildMap {
                put("query", t.lowercase())
                put("type", type)
                if (q.isEpisode) {
                    q.season?.let { put("season_number", it.toString()) }
                    q.episode?.let { put("episode_number", it.toString()) }
                } else q.year?.let { put("year", it.toString()) }
            }
        }
        return out.map { params ->
            val all = if (languages.isEmpty()) params else params + ("languages" to languages.sorted().joinToString(","))
            base.trimUrl().toHttpUrl().newBuilder().addPathSegment("subtitles").apply {
                all.toSortedMap().forEach { (k, v) -> addQueryParameter(k, v) }
            }.build()
        }
    }

    fun searchResults(body: String): List<OnlineSubtitle> {
        val root = runCatching { Js.parseObject(body) }.getOrNull() ?: return emptyList()
        return root.arr("data")?.objects().orEmpty().mapNotNull { d ->
            val a = d.obj("attributes") ?: return@mapNotNull null
            val file = a.arr("files")?.objects()?.firstOrNull() ?: return@mapNotNull null
            val fileId = file.long("file_id") ?: return@mapNotNull null
            val code = a.str("language") ?: return@mapNotNull null
            OnlineSubtitle(
                fileId = fileId,
                languageCode = code,
                language = Languages.normalize(code),
                release = a.str("release") ?: file.str("file_name") ?: a.obj("feature_details")?.str("title") ?: "Subtitles",
                fileName = file.str("file_name"),
                downloads = a.int("download_count") ?: 0,
                hearingImpaired = a.bool("hearing_impaired") == true,
                machineTranslated = a.bool("ai_translated") == true || a.bool("machine_translated") == true,
                trusted = a.bool("from_trusted") == true,
                foreignPartsOnly = a.bool("foreign_parts_only") == true,
                fps = a.double("fps")?.takeIf { it > 0 },
                uploader = a.obj("uploader")?.str("name"),
            )
        }.distinctBy { it.fileId }
    }

    /** Preferred language first, then human-made, regular before SDH, trusted, most downloaded. */
    fun rank(results: List<OnlineSubtitle>, languages: List<String>): List<OnlineSubtitle> {
        val order = languages.mapNotNull { Languages.normalize(it) }
        return results.sortedWith(
            compareBy<OnlineSubtitle>(
                { s -> order.indexOf(s.language).let { if (it < 0) Int.MAX_VALUE else it } },
                { it.machineTranslated },
                { it.foreignPartsOnly },
                { it.hearingImpaired },
                { !it.trusted },
                { -it.downloads },
            ),
        )
    }

    data class Link(val url: HttpUrl, val fileName: String?, val remaining: Int?)

    fun downloadLink(body: String): Link {
        val o = runCatching { Js.parseObject(body) }.getOrNull()
        val url = o?.str("link")?.let { runCatching { it.toHttpUrl() }.getOrNull() }
            ?: throw OpenSubtitlesException(o?.str("message") ?: "OpenSubtitles didn't return a download link.", OpenSubtitlesException.Kind.OTHER)
        return Link(url, o.str("file_name"), o.int("remaining"))
    }

    /** Subtitle bytes → UTF-8 text: a BOM or valid UTF-8 as-is, else Windows-1252 (the usual legacy encoding). */
    fun toUtf8(bytes: ByteArray): String {
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        val start = if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) 3 else 0
        return try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes, start, bytes.size - start)).toString()
        } catch (e: CharacterCodingException) {
            String(bytes, Charset.forName("windows-1252"))
        }
    }
}
