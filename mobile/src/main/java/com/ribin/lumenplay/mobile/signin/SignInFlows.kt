package com.ribin.lumenplay.mobile.signin

import com.ribin.lumenplay.core.emby.EmbyAuth
import com.ribin.lumenplay.core.jellyfin.JellyfinAuth
import com.ribin.lumenplay.core.model.JellyfinSession
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerCapabilities
import com.ribin.lumenplay.core.net.trimUrl
import com.ribin.lumenplay.core.plex.PlexAuth
import com.ribin.lumenplay.core.store.EmbyConfig
import com.ribin.lumenplay.core.store.JellyfinConfig
import com.ribin.lumenplay.core.store.PlexConfig
import com.ribin.lumenplay.mobile.MobileGraph
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/*
 * Sign-in flows for the phone app, on :core's auth (the same calls the TV app's Onboarding
 * uses): Plex PIN link, Jellyfin Quick Connect, Emby user + password. One state machine per
 * pane, so every server looks the same: code → "Waiting for approval…" → signed in.
 *
 * Plex: only plex.tv (PIN, resources, account) + a library probe; the server is saved
 * READ-ONLY, nothing is ever written to it. (Later slice: move these flows into a shared
 * module so the TV app's ConnectFlows and these are one copy — see docs/mobile-app.md.)
 */

sealed interface CodeState {
    data object Idle : CodeState
    data object Loading : CodeState
    data class Code(val code: String, val expiresAtMs: Long) : CodeState
    data class PickServer(val servers: List<ServerChoice>) : CodeState
    data class Success(val server: Server, val detail: String) : CodeState
    data class Error(val message: String) : CodeState
}

data class ServerChoice(val name: String, val url: String, val id: String?) {
    val address: String get() = url.toHttpUrlOrNull()?.let { "${it.host}:${it.port}" } ?: url
}

class PlexSignIn(private val graph: MobileGraph, private val scope: CoroutineScope) {
    private val _state = MutableStateFlow<CodeState>(CodeState.Idle)
    val state: StateFlow<CodeState> = _state.asStateFlow()
    private var job: Job? = null
    private var token: String? = null

    fun start() {
        job?.cancel()
        token = null
        _state.value = CodeState.Loading
        job = scope.launch {
            try {
                val auth = PlexAuth(graph.identity())
                while (true) {
                    val pin = auth.requestPin().getOrElse {
                        _state.value = CodeState.Error("Couldn't reach plex.tv. Check the connection.")
                        return@launch
                    }
                    _state.value = CodeState.Code(pin.code, System.currentTimeMillis() + PIN_LIFETIME_MS)
                    val t = auth.pollToken(pin.id, timeoutMs = PIN_LIFETIME_MS).getOrNull()
                    if (t != null) { token = t; afterToken(auth, t); return@launch }
                    // expired: a fresh code on the same screen
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = CodeState.Error("Sign-in failed. Try again.")
            }
        }
    }

    private suspend fun afterToken(auth: PlexAuth, t: String) {
        _state.value = CodeState.Loading
        val servers = auth.discoverServers(t).getOrElse {
            _state.value = CodeState.Error("Signed in, but no Plex server answered.")
            return
        }
        when {
            servers.isEmpty() -> _state.value = CodeState.Error("Signed in, but no reachable Plex server was found.")
            servers.size == 1 -> save(auth, t, ServerChoice(servers[0].name, servers[0].baseUrl, servers[0].machineId))
            else -> _state.value = CodeState.PickServer(servers.map { ServerChoice(it.name, it.baseUrl, it.machineId) })
        }
    }

    fun pick(choice: ServerChoice) {
        val t = token ?: return
        job?.cancel()
        job = scope.launch {
            try { save(PlexAuth(graph.identity()), t, choice) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                _state.value = CodeState.Error("Couldn't save the server. Try again.")
            }
        }
    }

    private suspend fun save(auth: PlexAuth, t: String, choice: ServerChoice) {
        _state.value = CodeState.Loading
        val config = PlexConfig(
            baseUrl = choice.url,
            token = t,
            machineId = choice.id.orEmpty(),
            serverName = choice.name,
            user = auth.account(t).getOrNull(),
            capabilities = ServerCapabilities.READ_ONLY,
        )
        val libs = graph.plexClient().libraries(config.toSession()).getOrNull()?.size
        graph.serverStore.savePlex(config)
        _state.value = CodeState.Success(config.toSession().server, listOfNotNull(choice.name, libs?.let { plural(it, "library", "libraries") }, "read-only").joinToString(" · "))
    }

    fun cancel() { job?.cancel(); job = null; token = null; _state.value = CodeState.Idle }

    companion object {
        const val PIN_LIFETIME_MS = 15 * 60_000L
        const val LINK_URL = "https://plex.tv/link"
    }
}

/** Jellyfin: LAN discovery or a typed address, then a Quick Connect code to approve elsewhere. */
class JellyfinSignIn(private val graph: MobileGraph, private val scope: CoroutineScope) {
    private val _state = MutableStateFlow<CodeState>(CodeState.Idle)
    val state: StateFlow<CodeState> = _state.asStateFlow()
    private val _found = MutableStateFlow<List<ServerChoice>>(emptyList())
    val found: StateFlow<List<ServerChoice>> = _found.asStateFlow()
    private val _searching = MutableStateFlow(false)
    val searching: StateFlow<Boolean> = _searching.asStateFlow()
    private var job: Job? = null
    private var lastUrl: String? = null

    /** A new code on the last server tried. */
    fun retry() { lastUrl?.let(::start) }

    fun discover() {
        if (_searching.value) return
        _searching.value = true
        scope.launch {
            val list = runCatching { JellyfinAuth(graph.identity()).discoverServers() }.getOrDefault(emptyList())
                .map { ServerChoice(it.name, it.url.trimUrl(), it.id) }
            _found.value = (_found.value + list).distinctBy { it.url }
            _searching.value = false
        }
    }

    /** Quick Connect on [raw] (a typed address or a discovered server's URL). */
    fun start(raw: String) {
        val url = Addresses.normalize(raw) ?: run { _state.value = CodeState.Error("That doesn't look like a server address."); return }
        lastUrl = url
        job?.cancel()
        _state.value = CodeState.Loading
        job = scope.launch {
            try {
                val auth = JellyfinAuth(graph.identity())
                val info = graph.jellyfinClient().publicInfo(url).getOrElse {
                    _state.value = CodeState.Error("No Jellyfin server answered at $url.")
                    return@launch
                }
                if (!auth.quickConnectEnabled(url)) {
                    _state.value = CodeState.Error("Quick Connect is off on this server. Turn it on in Dashboard → General.")
                    return@launch
                }
                while (true) {
                    val qc = auth.initiate(url).getOrElse {
                        _state.value = CodeState.Error("Couldn't get a code from the server.")
                        return@launch
                    }
                    _state.value = CodeState.Code(qc.code, System.currentTimeMillis() + CODE_LIFETIME_MS)
                    val s = auth.poll(url, qc.secret, timeoutMs = CODE_LIFETIME_MS).getOrNull()
                    if (s != null) { save(url, info, s); return@launch }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = CodeState.Error("Sign-in failed. Try again.")
            }
        }
    }

    private suspend fun save(url: String, info: Server, s: JellyfinAuth.Session) {
        _state.value = CodeState.Loading
        val session = JellyfinSession(info, url, s.token, s.userId)
        val client = graph.jellyfinClient()
        val me = client.me(session).getOrNull()
        val libs = client.libraries(session).getOrNull()?.size
        graph.serverStore.saveJellyfin(
            JellyfinConfig(
                baseUrl = url, token = s.token, userId = s.userId, userName = me?.name ?: s.userName,
                serverId = info.id, serverName = info.name, avatarTag = me?.avatar?.tag,
            ),
        )
        _state.value = CodeState.Success(info, listOfNotNull(info.name, libs?.let { plural(it, "library", "libraries") }, "progress syncs").joinToString(" · "))
    }

    fun cancel() { job?.cancel(); job = null; _state.value = CodeState.Idle }

    companion object {
        const val CODE_LIFETIME_MS = 10 * 60_000L
    }
}

/** Emby has no link code: address + user + password (used once for a token, never stored). */
class EmbySignIn(private val graph: MobileGraph, private val scope: CoroutineScope) {
    private val _state = MutableStateFlow<CodeState>(CodeState.Idle)
    val state: StateFlow<CodeState> = _state.asStateFlow()

    fun signIn(address: String, user: String, password: String) {
        val url = Addresses.normalize(address) ?: run { _state.value = CodeState.Error("Enter the server address, e.g. 192.168.0.20:8096."); return }
        if (user.isBlank()) { _state.value = CodeState.Error("Enter your Emby user name."); return }
        _state.value = CodeState.Loading
        scope.launch {
            try {
                val auth = EmbyAuth(graph.identity())
                val server = auth.publicInfo(url).getOrElse { _state.value = CodeState.Error("No Emby server answered at $url."); return@launch }
                val s = auth.signIn(url, user.trim(), password).getOrElse { _state.value = CodeState.Error(it.message ?: "Emby sign-in failed."); return@launch }
                val cfg = EmbyConfig(
                    baseUrl = url, token = s.token, userId = s.userId, userName = s.userName,
                    serverId = s.serverId ?: server.id, serverName = server.name, avatarTag = s.avatarTag,
                )
                graph.serverStore.save(cfg)
                _state.value = CodeState.Success(cfg.toSession().server, listOf(server.name, s.userName, "progress syncs").joinToString(" · "))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = CodeState.Error("Emby sign-in failed. Try again.")
            }
        }
    }

    fun reset() { _state.value = CodeState.Idle }
}

fun plural(n: Int, one: String, many: String) = "$n ${if (n == 1) one else many}"
