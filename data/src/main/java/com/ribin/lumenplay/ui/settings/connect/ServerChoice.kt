package com.ribin.lumenplay.ui.settings.connect

import com.ribin.lumenplay.core.store.RecentServers
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * A server the user can pick (Plex resource or discovered / manually entered Jellyfin).
 * [recent]: one of the last servers connected to (RecentServers), listed first and forgettable.
 */
data class ServerChoice(val name: String, val url: String, val id: String?, val recent: Boolean = false) {
    /** "192.168.0.20:8096" / "jellyfin.example.com" — host (+ port unless the scheme's default) shown next to the name. */
    val address: String get() = url.toHttpUrlOrNull()?.let { if (it.port == HttpUrl.defaultPort(it.scheme)) it.host else "${it.host}:${it.port}" } ?: url
}
