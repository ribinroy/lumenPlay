package com.ribin.lumenplay.music

import android.util.AtomicFile
import com.ribin.lumenplay.core.ClientIdentity
import com.ribin.lumenplay.core.model.JellyfinSession
import com.ribin.lumenplay.core.model.PlexSession
import com.ribin.lumenplay.core.model.ServerSession
import com.ribin.lumenplay.core.music.JellyfinMusic
import com.ribin.lumenplay.core.music.MusicSource
import com.ribin.lumenplay.core.music.PlexMusic
import com.ribin.lumenplay.core.music.QueueMemory
import com.ribin.lumenplay.core.net.Http
import com.ribin.lumenplay.core.playback.StreamHttp
import com.ribin.lumenplay.data.AppGraph
import com.ribin.lumenplay.data.demo.DemoMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import okhttp3.Call
import okhttp3.OkHttpClient
import java.io.File

/** [Music] with the app's own servers, sound, files and [MusicService]. */
internal fun musicOf(graph: AppGraph): Music {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    var http: OkHttpClient = Http.client
    val music = Music(
        scope = scope,
        servers = graph.serverStore.servers,
        away = graph.serverHealth.unavailable,
        allowed = musicAllowed(scope, graph.kids.music, graph.profiles.ready, graph.profiles.launchGate),
        settings = { graph.settingsStore.state.value },
        sourcesOf = { s, book ->
            if (DemoMode.active) {
                DemoMode.musicClient?.let { http = it }
                s.sessions.mapNotNull { DemoMode.musicSource(it.server, book) }
            } else {
                val id = graph.identity()
                http = streamClient(s.sessions, id)
                s.sessions.mapNotNull<ServerSession, MusicSource> {
                    when (it) {
                        is PlexSession -> PlexMusic(it, id)
                        is JellyfinSession -> JellyfinMusic(it, id, book)
                    }
                }
            }
        },
        output = ExoMusicOutput(graph.appContext) { Call.Factory { http.newCall(it) } },
        memory = QueueFiles(graph.appContext.noBackupFilesDir) { !DemoMode.active },
        themes = object : Music.ThemeHold {
            override fun hold() = graph.themeMusic.stopForPlayback(block = true)
            override fun free() = graph.themeMusic.unblock()
        },
    )
    scope.launch { music.player.state.collect { if (music.player.on) MusicService.start(graph.appContext) } }
    return music
}

/**
 * Music only for someone who is there: not in Kids, and not before the launch's "Who's watching?" was
 * answered. Until then the owner's sign-ins are the active ones, whoever holds the remote.
 */
internal fun musicAllowed(scope: CoroutineScope, kids: StateFlow<Boolean>, ready: StateFlow<Boolean>, gate: StateFlow<Boolean>): StateFlow<Boolean> {
    fun now() = kids.value && ready.value && !gate.value // (read together: a change of several is one step)
    return combine(kids, ready, gate) { _, _, _ -> now() }.stateIn(scope, SharingStarted.Eagerly, now())
}

/** One client for the queue's mixed addresses: every server's sign-in goes to that server alone. */
internal fun streamClient(sessions: List<ServerSession>, id: ClientIdentity): OkHttpClient =
    sessions.fold(Http.client) { c, s -> StreamHttp.client(s, id, base = c) }

/** The saved queue: small files, whole or not at all. No addresses, no sign-ins ([com.ribin.lumenplay.core.music.SavedQueue]). */
internal class QueueFiles(private val dir: File, private val enabled: () -> Boolean = { true }) : QueueMemory {
    private fun file(p: QueueMemory.Part) = AtomicFile(File(dir, when (p) { QueueMemory.Part.QUEUE -> "music_queue.json"; QueueMemory.Part.PLACE -> "music_place.json"; QueueMemory.Part.MIX -> "music_mix.json" }))

    override suspend fun read(part: QueueMemory.Part): String? =
        if (!enabled()) null else file(part).run { if (baseFile.exists() || File(baseFile.path + ".new").exists() || File(baseFile.path + ".bak").exists()) readFully().decodeToString() else null }

    override suspend fun write(part: QueueMemory.Part, text: String?) {
        if (!enabled()) return
        val f = file(part)
        if (text == null) return f.delete()
        val out = f.startWrite()
        try { out.write(text.encodeToByteArray()); f.finishWrite(out) } catch (e: java.io.IOException) { f.failWrite(out); throw e }
    }
}
