package com.ribin.lumenplay.core.plex

import com.ribin.lumenplay.core.ClientIdentity
import com.ribin.lumenplay.core.model.PlexSession
import com.ribin.lumenplay.core.model.ServerCapabilities
import com.ribin.lumenplay.core.model.WriteDisabledException
import com.ribin.lumenplay.core.net.Http
import com.ribin.lumenplay.core.net.trimUrl
import com.ribin.lumenplay.core.util.CoreLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * ⚠ PLEX WRITE OPERATIONS — OFF BY DEFAULT. ⚠
 *
 * The user's Plex access is READ-ONLY: nothing here may reach the server unless
 * [capabilities].canWrite was explicitly enabled after verifying write access. With the
 * default [ServerCapabilities.READ_ONLY] every call returns a [WriteDisabledException]
 * failure without any network I/O.
 *
 * Callers must treat a failure as non-fatal (playback continues). After the first failed
 * write this instance disables itself for the rest of its lifetime (no retry storms), and
 * timeline reports are throttled to one per [minTimelineIntervalMs].
 */
class PlexWrites(
    private val identity: ClientIdentity,
    private val session: PlexSession,
    private val capabilities: ServerCapabilities = ServerCapabilities.READ_ONLY,
    private val http: OkHttpClient = Http.client,
    private val minTimelineIntervalMs: Long = 10_000,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    enum class PlaybackState(val wire: String) { PLAYING("playing"), PAUSED("paused"), STOPPED("stopped") }

    @Volatile private var tripped = false
    @Volatile private var lastTimelineAt = Long.MIN_VALUE / 2

    val enabled: Boolean get() = capabilities.canWrite && !tripped

    /** GET /:/timeline (a state-changing report). Throttled; STOPPED is always sent. */
    suspend fun reportTimeline(ratingKey: String, state: PlaybackState, timeMs: Long, durationMs: Long): Result<Unit> {
        val now = clock()
        if (state != PlaybackState.STOPPED && now - lastTimelineAt < minTimelineIntervalMs) return Result.success(Unit)
        return send("timeline") {
            addPathSegments(":/timeline")
            addQueryParameter("ratingKey", ratingKey)
            addQueryParameter("key", "/library/metadata/$ratingKey")
            addQueryParameter("state", state.wire)
            addQueryParameter("time", timeMs.coerceAtLeast(0).toString())
            addQueryParameter("duration", durationMs.coerceAtLeast(0).toString())
        }.onSuccess { lastTimelineAt = now }
    }

    /** GET /:/scrobble — mark as watched. */
    suspend fun markWatched(ratingKey: String): Result<Unit> = send("scrobble") {
        addPathSegments(":/scrobble")
        addQueryParameter("identifier", "com.plexapp.plugins.library")
        addQueryParameter("key", ratingKey)
    }

    private suspend fun send(what: String, build: okhttp3.HttpUrl.Builder.() -> Unit): Result<Unit> {
        if (!capabilities.canWrite) return Result.failure(WriteDisabledException("Plex writes are disabled (read-only server)"))
        if (tripped) return Result.failure(WriteDisabledException("Plex writes stopped after an earlier failure"))
        return withContext(Dispatchers.IO) {
            runCatching {
                val url = session.baseUrl.trimUrl().toHttpUrl().newBuilder().apply(build).build()
                val req = Request.Builder().url(url).get().apply {
                    identity.plexHeaders().forEach { (k, v) -> header(k, v) }
                    header("X-Plex-Token", session.token)
                }.build()
                http.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) error("$what failed: HTTP ${resp.code}")
                }
            }.onFailure {
                tripped = true
                CoreLog.w(TAG, "$what failed; disabling Plex writes for this session", it)
            }
        }
    }

    private companion object {
        const val TAG = "PlexWrites"
    }
}
