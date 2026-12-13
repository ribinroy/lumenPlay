package com.ribin.lumenplay.data

import android.util.Log
import com.ribin.lumenplay.BuildConfig
import com.ribin.lumenplay.core.net.runSuspendCatching
import com.ribin.lumenplay.core.plex.PlexAuth
import com.ribin.lumenplay.core.store.PlexConfig
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * DEBUG builds only (this source set): configures a Plex test server from a seed file that
 * `scripts/push-dev-seed.sh` pushes over adb (from the untracked dev.properties), when no Plex
 * server is configured yet. Nothing is compiled into the APK any more: the seed lives in the
 * app's own external files dir (`/sdcard/Android/data/com.ribin.lumenplay/files/`), which adb
 * can write and this app reads without any permission; other apps can't reach it on
 * Android 11+. The file is deleted as soon as it is read, whatever happens next, so the token
 * doesn't stay on shared storage (the token itself is stored through SecretBox like any
 * sign-in). Only GETs are sent (/identity on the server, /api/v2/user on plex.tv for the
 * display name). Never logs the token.
 */
object DevSeed {
    private const val TAG = "LumenDevSeed"
    const val FILE_NAME = "lumenplay-dev.json"

    /** `{"plexUrl": "...", "plexToken": "..."}` → (url, token); null when incomplete. */
    internal fun parse(json: String): Pair<String, String>? = runCatching {
        val o = JSONObject(json)
        val url = o.optString("plexUrl").trim()
        val token = o.optString("plexToken").trim()
        if (url.isBlank() || token.isBlank()) null else url to token
    }.getOrNull()

    suspend fun seedIfNeeded(graph: AppGraph) {
        val seed = withContext(Dispatchers.IO) {
            val f = graph.appContext.getExternalFilesDir(null)?.let { File(it, FILE_NAME) } ?: return@withContext null
            if (!f.isFile) return@withContext null
            val text = runCatching { f.readText() }.getOrNull()
            f.delete()
            text?.let(::parse)
        } ?: return
        val (url, token) = seed
        runSuspendCatching {
            if (graph.serverStore.read().plex != null) return
            val server = graph.plexClient().identify(url, token, "Plex").getOrThrow()
            val user = PlexAuth(graph.identity()).account(token).getOrNull()
            graph.serverStore.savePlex(
                PlexConfig(
                    baseUrl = url,
                    token = token,
                    machineId = server.id,
                    serverName = server.name,
                    user = user,
                ),
            )
            if (BuildConfig.DEV_LOGS) Log.i(TAG, "seeded dev Plex server ${server.id} (user=${user?.name != null})")
        }.onFailure { if (BuildConfig.DEV_LOGS) Log.w(TAG, "dev seed failed: ${it.javaClass.simpleName}") }
    }
}
