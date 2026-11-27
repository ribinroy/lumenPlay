package com.ribin.lumenplay.core.jellyfin

import com.ribin.lumenplay.core.ClientIdentity
import com.ribin.lumenplay.core.model.JellyfinSession
import com.ribin.lumenplay.core.model.Library
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.Page
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.SignedInUser
import com.ribin.lumenplay.core.net.Http
import com.ribin.lumenplay.core.net.limitedBody
import com.ribin.lumenplay.core.net.trimUrl
import com.ribin.lumenplay.core.util.CoreLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Jellyfin browse client (GETs only). The token travels in the `X-Emby-Authorization`
 * header (plus `X-Emby-Token` for older servers) — never in the URL.
 */
class JellyfinClient(
    private val identity: ClientIdentity,
    private val http: OkHttpClient = Http.client,
) {
    /** GET /System/Info/Public → server id + name (no auth needed; validates the URL). */
    suspend fun publicInfo(baseUrl: String): Result<Server> =
        get(baseUrl.trimUrl().toHttpUrl().newBuilder().addPathSegments("System/Info/Public").build(), null) {
            JellyfinParser.publicInfo(it) ?: error("publicInfo: no Id")
        }

    /** GET /Users/Me → the signed-in user (name + avatar). */
    suspend fun me(session: JellyfinSession): Result<SignedInUser> =
        get(url(session, "Users/Me"), session.token) { JellyfinParser.user(it) ?: error("Users/Me: no Name") }

    /** GET /Users/{uid}/Views → libraries. */
    suspend fun libraries(session: JellyfinSession): Result<List<Library>> =
        get(url(session, "Users/${session.userId}/Views"), session.token) { JellyfinParser.views(it, session.server) }

    /** Movies + series in a library, paged, with provider ids + overview. */
    suspend fun libraryItems(
        session: JellyfinSession,
        parentId: String,
        start: Int = 0,
        limit: Int = 50,
    ): Result<Page<MediaItem>> = get(
        url(session, "Users/${session.userId}/Items") {
            addQueryParameter("ParentId", parentId)
            addQueryParameter("Recursive", "true")
            addQueryParameter("IncludeItemTypes", "Movie,Series")
            addQueryParameter("Fields", FIELDS)
            addQueryParameter("SortBy", "SortName")
            addQueryParameter("SortOrder", "Ascending")
            addQueryParameter("StartIndex", start.coerceAtLeast(0).toString())
            addQueryParameter("Limit", limit.coerceIn(1, 500).toString())
        },
        session.token,
    ) { JellyfinParser.items(it, session.server, start) }

    /** GET /Users/{uid}/Items/Resume → Continue Watching. */
    suspend fun resume(session: JellyfinSession, limit: Int = 24): Result<List<MediaItem>> = get(
        url(session, "Users/${session.userId}/Items/Resume") {
            addQueryParameter("Limit", limit.toString())
            addQueryParameter("MediaTypes", "Video")
            addQueryParameter("Fields", FIELDS)
        },
        session.token,
    ) { JellyfinParser.items(it, session.server).items }

    /** GET /Users/{uid}/Items/{id} → item details. */
    suspend fun item(session: JellyfinSession, itemId: String): Result<MediaItem> = get(
        url(session, "Users/${session.userId}/Items/$itemId"),
        session.token,
    ) { JellyfinParser.itemDetails(it, session.server) ?: error("item: not found") }

    private fun url(session: JellyfinSession, path: String, extra: HttpUrl.Builder.() -> Unit = {}): HttpUrl =
        session.baseUrl.trimUrl().toHttpUrl().newBuilder().addPathSegments(path).apply(extra).build()

    private suspend fun <T> get(url: HttpUrl, token: String?, parse: (String) -> T): Result<T> =
        withContext(Dispatchers.IO) {
            runCatching {
                val req = Request.Builder().url(url).get()
                    .header("Accept", "application/json")
                    .header("X-Emby-Authorization", identity.jellyfinAuthorization(token))
                    .apply { if (token != null) header("X-Emby-Token", token) }
                    .build()
                http.newCall(req).execute().use { resp ->
                    val text = resp.limitedBody()
                    if (!resp.isSuccessful) error("GET ${url.encodedPath} failed: HTTP ${resp.code}")
                    parse(text)
                }
            }.onFailure { CoreLog.w(TAG, "GET ${url.encodedPath} failed", it) }
        }

    private companion object {
        const val TAG = "JellyfinClient"
        const val FIELDS = "ProviderIds,Overview,ProductionYear,ParentBackdropItemId,ParentBackdropImageTags"
    }
}
