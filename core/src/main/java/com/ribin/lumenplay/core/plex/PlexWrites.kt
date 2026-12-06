package com.ribin.lumenplay.core.plex

import com.ribin.lumenplay.core.ClientIdentity
import com.ribin.lumenplay.core.model.PlexSession
import com.ribin.lumenplay.core.net.Http
import com.ribin.lumenplay.core.net.fetch
import com.ribin.lumenplay.core.net.runSuspendCatching
import com.ribin.lumenplay.core.net.trimUrl
import com.ribin.lumenplay.core.plexHeaders
import com.ribin.lumenplay.core.playback.PlexTimelineState
import com.ribin.lumenplay.core.util.CoreLog
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Plex progress / watched writes (the Plex side of Settings → Servers "Sync progress & watched"):
 *
 *  - `GET /:/timeline?ratingKey=&key=/library/metadata/<ratingKey>&state=&time=&duration=` —
 *    where playback is (Plex keeps the resume point, "now playing" and, past its own threshold,
 *    the watched mark from these);
 *  - `GET /:/scrobble` / `GET /:/unscrobble?key=<ratingKey>&identifier=com.plexapp.plugins.library`
 *    — watched / unwatched (a show's ratingKey covers all of its episodes).
 *
 * The X-Plex-* headers (client identifier, product, device) and the token travel in headers as
 * for every Plex call. Callers decide whether to write at all (the sync setting, the server's
 * capabilities); a failure is returned and logged, never thrown — playback never depends on it.
 */
class PlexWrites(
    private val identity: ClientIdentity,
    private val http: OkHttpClient = Http.client,
) {
    /** GET /:/timeline: [ratingKey] is at [timeMs] of [durationMs] in [state]. */
    suspend fun timeline(
        session: PlexSession,
        ratingKey: String,
        state: PlexTimelineState,
        timeMs: Long,
        durationMs: Long?,
    ): Result<Unit> = send(session, "timeline") {
        addPathSegments(":/timeline")
        addQueryParameter("ratingKey", ratingKey)
        addQueryParameter("key", "/library/metadata/$ratingKey")
        addQueryParameter("state", state.wire)
        addQueryParameter("time", timeMs.coerceAtLeast(0).toString())
        if (durationMs != null && durationMs > 0) addQueryParameter("duration", durationMs.toString())
    }

    /** GET /:/scrobble (watched) or /:/unscrobble (unwatched) for [ratingKey]. */
    suspend fun setPlayed(session: PlexSession, ratingKey: String, played: Boolean): Result<Unit> {
        val path = if (played) "scrobble" else "unscrobble"
        return send(session, path) {
            addPathSegments(":/$path")
            addQueryParameter("key", ratingKey)
            addQueryParameter("identifier", LIBRARY_IDENTIFIER)
        }
    }

    private suspend fun send(session: PlexSession, what: String, build: HttpUrl.Builder.() -> Unit): Result<Unit> =
        runSuspendCatching {
            val url = session.baseUrl.trimUrl().toHttpUrl().newBuilder().apply(build).build()
            http.fetch(Request.Builder().url(url).get().plexHeaders(identity, session.token).build()) { }
        }.onFailure { CoreLog.w(TAG, "$what failed", it) }

    companion object {
        private const val TAG = "PlexWrites"
        const val LIBRARY_IDENTIFIER = "com.plexapp.plugins.library"
    }
}
