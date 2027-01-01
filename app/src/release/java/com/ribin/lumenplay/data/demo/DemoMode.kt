package com.ribin.lumenplay.data.demo

import android.content.Context
import android.content.Intent
import coil3.Uri
import coil3.fetch.Fetcher
import com.ribin.lumenplay.cast.CastTarget
import com.ribin.lumenplay.core.delete.DeleteService
import com.ribin.lumenplay.core.identify.MatchService
import com.ribin.lumenplay.core.library.LibrarySource
import com.ribin.lumenplay.core.livetv.LiveChannel
import com.ribin.lumenplay.core.livetv.LiveProgram
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.music.HeartBook
import com.ribin.lumenplay.core.music.MusicSource
import com.ribin.lumenplay.core.store.RecentServer
import com.ribin.lumenplay.core.store.StoredServers
import com.ribin.lumenplay.core.watch.GroupClient
import com.ribin.lumenplay.data.AppGraph
import com.ribin.lumenplay.ui.settings.connect.ServerChoice
import com.ribin.lumenplay.update.Updater
import kotlinx.coroutines.CoroutineScope
import okhttp3.OkHttpClient

/**
 * Release builds have no demo mode: the members of the debug source set's DemoMode, without its titles,
 * art and words. [active] is the constant false, so the compiler drops every `if (DemoMode.active)`.
 */
@Suppress("UNUSED_PARAMETER", "FunctionOnlyReturningConstant")
object DemoMode {
    const val active = false
    val screensaverMs: Long? get() = null
    val update: Updater.Release? get() = null
    suspend fun playUpdate(release: Updater.Release, say: (Updater.State) -> Unit) = Unit

    fun startIfRequested(graph: AppGraph, intent: Intent?) = Unit
    fun sources(servers: StoredServers): List<LibrarySource> = none()
    fun libraryCount(kind: ServerKind): Int = none()
    fun imageFetcher(context: Context): Fetcher.Factory<Uri>? = null
    fun deleteService(server: Server): DeleteService = none()
    fun matchService(server: Server): MatchService = none()
    fun musicSource(server: Server, book: HeartBook): MusicSource? = null
    val musicClient: OkHttpClient? get() = null
    fun groupClient(scope: CoroutineScope): GroupClient = none()
    fun groupItem(id: String): MediaItem? = null
    fun liveOn(server: Server): Boolean = false
    fun liveChannels(server: Server): List<LiveChannel> = emptyList()
    fun livePrograms(channelId: String, fromMs: Long, toMs: Long): List<LiveProgram> = emptyList()
    val castDevices: List<CastTarget> get() = emptyList()
    fun castItem(): MediaItem? = null
    const val PLEX_CODE = ""
    const val JELLYFIN_CODE = ""
    val foundServer: ServerChoice get() = none()
    val recentServers: List<RecentServer> get() = emptyList()

    /** Never reached: callers ask [active] first. */
    private fun none(): Nothing = error("not in this build")
}
