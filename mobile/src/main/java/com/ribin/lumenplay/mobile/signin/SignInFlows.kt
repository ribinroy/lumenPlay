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

/**
 * What the Jellyfin sign-in needs from the outside world (the servers, the store). Production:
 * [GraphJellyfinBackend]; tests pass a fake, so the Quick Connect / password race is JVM-tested.
 */
interface JellyfinBackend {
    suspend fun publicInfo(url: String): Result<Server>
    suspend fun quickConnectEnabled(url: String): Boolean
    suspend fun initiate(url: String): Result<JellyfinAuth.QuickConnect>
    suspend fun poll(url: String, secret: String, timeoutMs: Long): Result<JellyfinAuth.Session>
    /** POST /Users/AuthenticateByName (core [EmbyAuth.signIn]: Jellyfin and Emby share it). */
    suspend fun passwordSignIn(url: String, user: String, password: String): Result<JellyfinAuth.Session>
    suspend fun discover(): List<ServerChoice>
    /** Saves the session exactly as Quick Connect does; returns the "Signed in" detail line. */
    suspend fun save(url: String, info: Server, s: JellyfinAuth.Session): String
}

class GraphJellyfinBackend(private val graph: MobileGraph) : JellyfinBackend {
    override suspend fun publicInfo(url: String) = graph.jellyfinClient().publicInfo(url)
    override suspend fun quickConnectEnabled(url: String) = JellyfinAuth(graph.identity()).quickConnectEnabled(url)
    override suspend fun initiate(url: String) = JellyfinAuth(graph.identity()).initiate(url)
    override suspend fun poll(url: String, secret: String, timeoutMs: Long) = JellyfinAuth(graph.identity()).poll(url, secret, timeoutMs)
    override suspend fun passwordSignIn(url: String, user: String, password: String) =
        EmbyAuth(graph.identity()).signIn(url, user, password).map { JellyfinAuth.Session(it.token, it.userId, it.userName) }
    override suspend fun discover() = runCatching { JellyfinAuth(graph.identity()).discoverServers() }.getOrDefault(emptyList())
        .map { ServerChoice(it.name, it.url.trimUrl(), it.id) }

    override suspend fun save(url: String, info: Server, s: JellyfinAuth.Session): String {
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
        return listOfNotNull(info.name, libs?.let { plural(it, "library", "libraries") }, "progress syncs").joinToString(" · ")
    }
}

/** The "Use a password" form's own state (the Quick Connect code keeps showing meanwhile). */
sealed interface PasswordState {
    data object Idle : PasswordState
    data object Loading : PasswordState
    data class Error(val message: String) : PasswordState
}

/**
 * Jellyfin: LAN discovery or a typed address, then either a Quick Connect code to approve
 * elsewhere or "Use a password" (user name + password, used once and never stored). Both end
 * in the same saved session. A password sign-in runs beside the Quick Connect polling and only
 * stops it once it succeeds, so a mistyped password leaves the code usable.
 */
class JellyfinSignIn(private val backend: JellyfinBackend, private val scope: CoroutineScope) {
    constructor(graph: MobileGraph, scope: CoroutineScope) : this(GraphJellyfinBackend(graph), scope)

    private val _state = MutableStateFlow<CodeState>(CodeState.Idle)
    val state: StateFlow<CodeState> = _state.asStateFlow()
    private val _password = MutableStateFlow<PasswordState>(PasswordState.Idle)
    val password: StateFlow<PasswordState> = _password.asStateFlow()
    private val _found = MutableStateFlow<List<ServerChoice>>(emptyList())
    val found: StateFlow<List<ServerChoice>> = _found.asStateFlow()
    private val _searching = MutableStateFlow(false)
    val searching: StateFlow<Boolean> = _searching.asStateFlow()
    private var job: Job? = null
    private var passwordJob: Job? = null
    private var lastUrl: String? = null

    /** The server the code / password applies to (normalised), once one was chosen. */
    val server: String? get() = lastUrl

    /** A new code on the last server tried. */
    fun retry() { lastUrl?.let(::start) }

    fun discover() {
        if (_searching.value) return
        _searching.value = true
        scope.launch {
            val list = backend.discover()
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
                val info = backend.publicInfo(url).getOrElse {
                    _state.value = CodeState.Error("No Jellyfin server answered at $url.")
                    return@launch
                }
                if (!backend.quickConnectEnabled(url)) {
                    _state.value = CodeState.Error("Quick Connect is off on this server. Turn it on in Dashboard → General, or use a password.")
                    return@launch
                }
                while (true) {
                    val qc = backend.initiate(url).getOrElse {
                        _state.value = CodeState.Error("Couldn't get a code from the server.")
                        return@launch
                    }
                    _state.value = CodeState.Code(qc.code, System.currentTimeMillis() + CODE_LIFETIME_MS)
                    val s = backend.poll(url, qc.secret, CODE_LIFETIME_MS).getOrNull()
                    if (s != null) { passwordJob?.cancel(); save(url, info, s); return@launch }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = CodeState.Error("Sign-in failed. Try again.")
            }
        }
    }

    /**
     * "Use a password" on [raw] (the selected / typed server). Quick Connect polling, if any,
     * keeps going until this succeeds; then it is cancelled and the session saved the same way.
     */
    fun signInWithPassword(raw: String, user: String, password: String) {
        val url = Addresses.normalize(raw) ?: run { _password.value = PasswordState.Error("Enter the server address, e.g. 192.168.0.20:8096."); return }
        if (user.isBlank()) { _password.value = PasswordState.Error("Enter your Jellyfin user name."); return }
        passwordJob?.cancel()
        _password.value = PasswordState.Loading
        passwordJob = scope.launch {
            try {
                val info = backend.publicInfo(url).getOrElse {
                    _password.value = PasswordState.Error("No Jellyfin server answered at $url.")
                    return@launch
                }
                val s = backend.passwordSignIn(url, user.trim(), password).getOrElse {
                    _password.value = PasswordState.Error(PasswordErrors.message(it, "Jellyfin"))
                    return@launch
                }
                job?.cancel() // stop the Quick Connect polling: we're in
                job = null
                lastUrl = url
                _password.value = PasswordState.Idle
                save(url, info, s)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _password.value = PasswordState.Error("Jellyfin sign-in failed. Try again.")
            }
        }
    }

    private suspend fun save(url: String, info: Server, s: JellyfinAuth.Session) {
        _state.value = CodeState.Loading
        _state.value = CodeState.Success(info, backend.save(url, info, s))
    }

    fun cancel() {
        job?.cancel(); job = null
        passwordJob?.cancel(); passwordJob = null
        _state.value = CodeState.Idle
        _password.value = PasswordState.Idle
    }

    companion object {
        const val CODE_LIFETIME_MS = 10 * 60_000L
    }
}

/** Password sign-in failures → what the form says (Jellyfin and Emby alike). Pure: JVM-tested. */
object PasswordErrors {
    const val WRONG = "Wrong user name or password."

    /** core EmbyAuth.signIn fails a 401 with "Emby didn't accept that user name or password." */
    fun message(t: Throwable, server: String): String {
        val m = t.message.orEmpty()
        return when {
            "didn't accept" in m -> WRONG
            m.startsWith("Emby sign-in failed (HTTP") -> "$server sign-in failed (${m.substringAfter('(')}"
            else -> "$server sign-in failed. Try again."
        }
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
                val s = auth.signIn(url, user.trim(), password).getOrElse { _state.value = CodeState.Error(PasswordErrors.message(it, "Emby")); return@launch }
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
