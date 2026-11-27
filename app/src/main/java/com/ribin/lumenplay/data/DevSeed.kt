package com.ribin.lumenplay.data

import android.util.Log
import com.ribin.lumenplay.BuildConfig
import com.ribin.lumenplay.core.model.ServerCapabilities
import com.ribin.lumenplay.core.plex.PlexAuth
import com.ribin.lumenplay.core.store.PlexConfig

/**
 * DEBUG builds only: if the gitignored dev.properties provided a Plex test server and no
 * Plex server is configured yet, configure it (token stored through SecretBox like any
 * sign-in). Release builds compile empty values, so this is a no-op there. Only GETs are
 * sent (/identity on the server, /api/v2/user on plex.tv for the display name). The server
 * stays READ-ONLY. Never logs the token.
 */
object DevSeed {
    private const val TAG = "LumenDevSeed"

    suspend fun seedIfNeeded(graph: AppGraph) {
        val url = BuildConfig.DEV_PLEX_URL
        val token = BuildConfig.DEV_PLEX_TOKEN
        if (url.isBlank() || token.isBlank()) return
        runCatching {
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
                    capabilities = ServerCapabilities.READ_ONLY,
                ),
            )
            if (BuildConfig.DEV_LOGS) Log.i(TAG, "seeded dev Plex server ${server.id} (user=${user?.name != null})")
        }.onFailure { if (BuildConfig.DEV_LOGS) Log.w(TAG, "dev seed failed: ${it.javaClass.simpleName}") }
    }
}
