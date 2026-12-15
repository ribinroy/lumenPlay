package com.ribin.lumenplay.ui.settings.connect

import com.ribin.lumenplay.core.emby.EmbyAuth
import com.ribin.lumenplay.core.jellyfin.JellyfinAuth
import com.ribin.lumenplay.core.model.JellyfinSession
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.model.SignedInUser
import com.ribin.lumenplay.core.net.CodeExpiredException
import com.ribin.lumenplay.core.net.trimUrl
import com.ribin.lumenplay.core.plex.PlexAuth
import com.ribin.lumenplay.core.store.EmbyConfig
import com.ribin.lumenplay.core.store.JellyfinConfig
import com.ribin.lumenplay.core.store.PlexConfig
import com.ribin.lumenplay.core.store.RecentServer
import com.ribin.lumenplay.core.store.RecentServers
import com.ribin.lumenplay.data.AppGraph
import com.ribin.lumenplay.data.demo.DemoMode
import com.ribin.lumenplay.ui.settings.SheetField
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/*
 * Quick-connect sign-in flows, shared by Onboarding and Settings → Servers so both servers
 * use ONE visual pattern: [optional server step] → code tiles → "Waiting for approval…" +
 * expiry → success ("Signed in as …"). All network work runs off the main thread (the :core
 * calls switch to IO). Plex: only plex.tv (PIN, resources, account) + a GET /identity probe;
 * progress / watched then sync to it like the other servers (Settings → Servers decides).
 */

/** State of one sign-in pane. */
sealed interface CodeState {
    /** Not started (e.g. Jellyfin waiting for a server choice). */
    data object Idle : CodeState
    data object Loading : CodeState
    /** Show [code]; the flow polls until approval or [expiresAtMs]. */
    data class Code(val code: String, val expiresAtMs: Long) : CodeState
    /** Approved; the account has several servers — the user picks one. */
    data class PickServer(val servers: List<ServerChoice>) : CodeState
    data class Success(val user: SignedInUser?, val server: Server, val detail: String) : CodeState
    data class Error(val message: String, val retry: Boolean = true) : CodeState
}

/**
 * A server the user can pick (Plex resource or discovered / manually entered Jellyfin).
 * [recent]: one of the last servers connected to (RecentServers), listed first and forgettable.
 */
data class ServerChoice(val name: String, val url: String, val id: String?, val recent: Boolean = false) {
    /** "192.168.0.20:8096" / "jellyfin.example.com" — host (+ port unless the scheme's default) shown next to the name. */
    val address: String get() = url.toHttpUrlOrNull()?.let { if (it.port == HttpUrl.defaultPort(it.scheme)) it.host else "${it.host}:${it.port}" } ?: url
}

/** Plex PIN link: code at plex.tv/link → token → server (auto if one) → saved. */
class PlexConnect(private val graph: AppGraph, private val scope: CoroutineScope) {
    private val _state = MutableStateFlow<CodeState>(CodeState.Idle)
    val state: StateFlow<CodeState> = _state.asStateFlow()
    private var job: Job? = null
    private var token: String? = null

    /** Fetch a fresh code and wait for approval. Restarts if already running. */
    fun start() {
        job?.cancel()
        token = null
        _state.value = CodeState.Loading
        job = scope.launch {
            try {
                val auth = PlexAuth(graph.identity())
                while (true) {
                    val pin = auth.requestPin().getOrElse {
                        _state.value = CodeState.Error("Couldn't reach plex.tv — check the connection.")
                        return@launch
                    }
                    val expiresAt = System.currentTimeMillis() + PIN_LIFETIME_MS
                    _state.value = CodeState.Code(pin.code, expiresAt)
                    val polled = auth.pollToken(pin.id, timeoutMs = PIN_LIFETIME_MS)
                    val t = polled.getOrNull()
                    if (t != null) { token = t; afterToken(auth, t); return@launch }
                    // expired: new code, same screen; plex.tv refusing / not answering: say so
                    // (transient poll errors were already ridden out)
                    if (polled.exceptionOrNull() !is CodeExpiredException) {
                        _state.value = CodeState.Error("Couldn't reach plex.tv — check the connection.")
                        return@launch
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = CodeState.Error("Sign-in failed — try again.")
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

    /** The user picked [choice] from [CodeState.PickServer]. */
    fun pick(choice: ServerChoice) {
        val t = token ?: return
        job?.cancel()
        job = scope.launch {
            try { save(PlexAuth(graph.identity()), t, choice) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                _state.value = CodeState.Error("Couldn't save the server — try again.")
            }
        }
    }

    private suspend fun save(auth: PlexAuth, t: String, choice: ServerChoice) {
        _state.value = CodeState.Loading
        val user = auth.account(t).getOrNull()
        val config = PlexConfig(
            baseUrl = choice.url,
            token = t,
            machineId = choice.id.orEmpty(),
            serverName = choice.name,
            user = user,
        )
        val libs = graph.plexClient().libraries(config.toSession()).getOrNull()?.size
        graph.serverStore.savePlex(config)
        _state.value = CodeState.Success(user, Server(ServerKind.PLEX, choice.id.orEmpty(), choice.name), listOfNotNull(choice.name, libs?.let { plural(it, "library", "libraries") }).joinToString(" · "))
    }

    fun cancel() { job?.cancel(); job = null; token = null; _state.value = CodeState.Idle }

    /** Debug demo mode: show a fictional code; nothing goes to plex.tv. */
    fun demo(code: String) { job?.cancel(); job = null; _state.value = CodeState.Code(code, System.currentTimeMillis() + PIN_LIFETIME_MS) }

    /**
     * Change server for an existing sign-in: the account's servers (via plex.tv with the
     * saved token). Result is shown as [CodeState.PickServer]; [pick] saves.
     */
    fun changeServer() {
        job?.cancel()
        _state.value = CodeState.Loading
        job = scope.launch {
            val saved = graph.serverStore.readSignedInOwner().plex ?: run { _state.value = CodeState.Idle; return@launch }
            token = saved.token
            val servers = PlexAuth(graph.identity()).discoverServers(saved.token).getOrNull().orEmpty()
            _state.value = if (servers.isEmpty()) CodeState.Error("No other reachable Plex server was found.", retry = false)
            else CodeState.PickServer(servers.map { ServerChoice(it.name, it.baseUrl, it.machineId) })
        }
    }

    companion object {
        /** plex.tv link PINs are valid for 15 minutes. */
        const val PIN_LIFETIME_MS = 15 * 60_000L
    }
}

/** Discovery result for the Jellyfin server step. */
data class Discovery(val searching: Boolean = false, val servers: List<ServerChoice> = emptyList(), val selected: String? = null)

/**
 * Jellyfin Quick Connect: validated LAN discovery (reply address must match the sender) +
 * manual address, then a code to approve on a signed-in device → saved session.
 */
class JellyfinConnect(private val graph: AppGraph, private val scope: CoroutineScope) {
    private val _discovery = MutableStateFlow(Discovery())
    val discovery: StateFlow<Discovery> = _discovery.asStateFlow()
    private val _state = MutableStateFlow<CodeState>(CodeState.Idle)
    val state: StateFlow<CodeState> = _state.asStateFlow()
    private var job: Job? = null
    private var discoverJob: Job? = null
    /** Servers answering on the LAN or typed in this time (the list = recent ones first, then these). */
    private var found: List<ServerChoice> = emptyList()
    private var recents: List<RecentServer> = emptyList()

    /** Recent Jellyfin servers first (newest first), then the ones found / typed that aren't among them. */
    private fun publish(searching: Boolean = _discovery.value.searching, selected: String? = _discovery.value.selected) {
        val rec = recents.filter { it.kind == ServerKind.JELLYFIN }.map { ServerChoice(it.name.ifBlank { it.address }, it.url, it.id, recent = true) }
        val rest = found.filterNot { f -> rec.any { r -> (r.id != null && r.id == f.id) || RecentServers.key(r.url) == RecentServers.key(f.url) } }
        _discovery.value = Discovery(searching = searching, servers = rec + rest, selected = selected)
    }

    private suspend fun loadRecents() {
        recents = graph.recentServers.list()
    }

    /** Takes [url] off the recent servers (it stays in the list while it answers on the LAN). */
    fun forgetRecent(url: String) {
        recents = RecentServers.remove(recents, ServerKind.JELLYFIN, url)
        publish()
        val d = _discovery.value
        if (d.selected != null && d.servers.none { it.url == d.selected }) { cancel(); _discovery.value = d.copy(selected = null) }
        if (!DemoMode.active) scope.launch { graph.recentServers.forget(ServerKind.JELLYFIN, url) }
    }

    /** Debug demo mode: a fictional server and code; no LAN discovery, no Quick Connect request. */
    fun demo(code: String) {
        job?.cancel(); job = null
        val url = "http://192.168.0.20:8096"
        found = listOf(ServerChoice("Media Room", url, "demo-jellyfin"))
        recents = DEMO_RECENTS
        publish(searching = false, selected = url)
        _state.value = CodeState.Code(code, System.currentTimeMillis() + CODE_LIFETIME_MS)
    }

    /** LAN discovery; auto-selects (and starts Quick Connect on) the first server found. */
    fun discover(autoStart: Boolean = true) {
        if (discoverJob?.isActive == true) return
        if (DemoMode.active) { // debug demo: fictional recent + LAN servers, no network
            if (found.isEmpty()) found = listOf(ServerChoice("Media Room", "http://192.168.0.20:8096", "demo-jellyfin"))
            if (recents.isEmpty()) recents = DEMO_RECENTS
            publish(searching = false)
            val sel = _discovery.value.selected ?: _discovery.value.servers.first().url
            publish(searching = false, selected = sel)
            if (autoStart && _state.value == CodeState.Idle) _state.value = CodeState.Code("427143", System.currentTimeMillis() + CODE_LIFETIME_MS)
            return
        }
        _discovery.value = _discovery.value.copy(searching = true)
        discoverJob = scope.launch {
            // the recent servers show at once; the LAN search adds the others
            loadRecents()
            publish(searching = true)
            val auth = JellyfinAuth(graph.identity())
            val lan = auth.discoverServers().map { ServerChoice(it.name, it.url.trimUrl(), it.id) }
            found = (found + lan).distinctBy { it.url }
            publish(searching = false)
            val sel = _discovery.value.selected ?: _discovery.value.servers.firstOrNull()?.url
            publish(searching = false, selected = sel)
            if (autoStart && sel != null && _state.value == CodeState.Idle) start(sel)
        }
    }

    /** Validate a typed address (GET /System/Info/Public), add + select it. Returns an error or null. */
    suspend fun addManual(raw: String): String? {
        val url = normalize(raw) ?: return "That doesn't look like a server address."
        val server = graph.jellyfinClient().publicInfo(url).getOrNull() ?: return "No Jellyfin server answered at $url."
        val choice = ServerChoice(server.name, url, server.id)
        found = (found + choice).distinctBy { it.url }
        // typed in and answering: offered again next time
        remember(RecentServer(ServerKind.JELLYFIN, url, server.name, server.id))
        publish(selected = url)
        start(url)
        return null
    }

    /** Select [url] and start Quick Connect on it. */
    fun select(url: String) {
        _discovery.value = _discovery.value.copy(selected = url)
        start(url)
    }

    /** New code on the selected server. */
    fun start(url: String? = _discovery.value.selected) {
        if (url == null) return
        job?.cancel()
        _state.value = CodeState.Loading
        job = scope.launch {
            try {
                val auth = JellyfinAuth(graph.identity())
                val info = graph.jellyfinClient().publicInfo(url).getOrElse {
                    _state.value = CodeState.Error("This server isn't answering.")
                    return@launch
                }
                if (!auth.quickConnectEnabled(url)) {
                    _state.value = CodeState.Error("Quick Connect is off on this server — turn it on in Dashboard → General.", retry = true)
                    return@launch
                }
                while (true) {
                    val qc = auth.initiate(url).getOrElse {
                        _state.value = CodeState.Error("Couldn't get a code from the server.")
                        return@launch
                    }
                    _state.value = CodeState.Code(qc.code, System.currentTimeMillis() + CODE_LIFETIME_MS)
                    val polled = auth.poll(url, qc.secret, timeoutMs = CODE_LIFETIME_MS)
                    val session = polled.getOrNull()
                    if (session != null) { save(url, info, session); return@launch }
                    // expired: new code, same screen; the server refusing / gone: say so
                    // (transient poll errors were already ridden out)
                    if (polled.exceptionOrNull() !is CodeExpiredException) {
                        _state.value = CodeState.Error("Sign-in failed — try again.")
                        return@launch
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = CodeState.Error("Sign-in failed — try again.")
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
                baseUrl = url,
                token = s.token,
                userId = s.userId,
                userName = me?.name ?: s.userName,
                serverId = info.id,
                serverName = info.name,
                avatarTag = me?.avatar?.tag,
            ),
        )
        remember(RecentServer(ServerKind.JELLYFIN, url, info.name, info.id))
        val user = SignedInUser(name = me?.name ?: s.userName, avatar = me?.avatar)
        _state.value = CodeState.Success(user, info, listOfNotNull(info.name, libs?.let { plural(it, "library", "libraries") }, "progress syncs").joinToString(" · "))
    }

    /**
     * "Use a password": sign in to the selected server with a Jellyfin user name + password
     * instead of the code. Stops Quick Connect polling, then saves exactly like the code path
     * ([save] → [CodeState.Success]). The password is used once, never stored or logged.
     * Null = signed in, else the message for the sheet.
     */
    suspend fun signInWithPassword(user: String, password: String): String? {
        if (DemoMode.active) return JellyfinAuth.WRONG_CREDENTIALS // debug demo: no network
        val url = _discovery.value.selected ?: return "Pick a Jellyfin server first."
        if (user.isBlank()) return "Enter your Jellyfin user name."
        val info = graph.jellyfinClient().publicInfo(url).getOrElse { return "No Jellyfin server answered at $url." }
        val session = JellyfinAuth(graph.identity()).signIn(url, user.trim(), password)
            .getOrElse { return it.message ?: "Jellyfin sign-in failed." }
        job?.cancel()
        job = null
        return try {
            save(url, info, session)
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.value = CodeState.Idle
            "Signed in, but the sign-in couldn't be saved — try again."
        }
    }

    fun cancel() { job?.cancel(); job = null; _state.value = CodeState.Idle }

    /** Adds [server] to the recent servers (the list on screen keeps its order until the next search). */
    private suspend fun remember(server: RecentServer) {
        recents = RecentServers.add(recents, server)
        graph.recentServers.remember(server)
    }

    companion object {
        /** Debug demo mode: fictional recent servers (screenshots). */
        val DEMO_RECENTS = listOf(
            RecentServer(ServerKind.JELLYFIN, "https://jellyfin.example.com", "Cloud Library", "demo-cloud"),
            RecentServer(ServerKind.JELLYFIN, "http://192.168.0.31:8096", "Grandma's House", "demo-grandma"),
        )

        /** Jellyfin keeps Quick Connect requests for 10 minutes. */
        const val CODE_LIFETIME_MS = 10 * 60_000L

        /** "192.168.0.20" → "http://192.168.0.20:8096"; keeps an explicit scheme/port. */
        fun normalize(raw: String): String? {
            val t = raw.trim().trimEnd('/')
            if (t.isEmpty() || t.any { it.isWhitespace() }) return null
            val withScheme = if ("://" in t) t else "http://$t"
            val url = withScheme.toHttpUrlOrNull() ?: return null
            if (url.scheme != "http" && url.scheme != "https") return null
            val hasPort = Regex("^[a-zA-Z]+://[^/]+:\\d+").containsMatchIn(withScheme)
            val port = if (hasPort || "://" in t) url.port else 8096
            return url.newBuilder().port(port).build().toString().trimUrl()
        }
    }
}

/** "Use a password" sheet for Jellyfin (the same fields sheet as Emby), wording as in the web app. */
object JellyfinPassword {
    fun fields() = listOf(
        SheetField("User name", "user"),
        SheetField("Password", "password", secret = true),
    )

    const val BUTTON = "Use a password"
    const val TITLE = "Sign in to Jellyfin"
    const val SUBMIT = "Sign in"
    const val HINT = "Sign in with your Jellyfin user. The password is used once to get a sign-in token and is never stored."
}

fun plural(n: Int, one: String, many: String) = "$n ${if (n == 1) one else many}"

/**
 * Emby sign-in (Emby has no link code / Quick Connect), shared by Onboarding and Settings:
 * validate the address (GET /System/Info/Public, must be Emby), sign in with the user name +
 * password (used once, never stored), save the token. Null = connected, else what went wrong.
 */
object EmbyConnect {
    suspend fun connect(graph: AppGraph, address: String, user: String, password: String): String? {
        if (DemoMode.active) return "Demo mode: nothing is signed in." // debug demo: no network
        val url = JellyfinConnect.normalize(address)
            ?: return "Enter the server address, e.g. 192.168.0.20:8096."
        if (user.isBlank()) return "Enter your Emby user name."
        val auth = EmbyAuth(graph.identity())
        val server = auth.publicInfo(url).getOrElse { return "No Emby server answered at $url." }
        val session = auth.signIn(url, user.trim(), password).getOrElse { return it.message ?: "Emby sign-in failed." }
        graph.serverStore.save(
            EmbyConfig(
                baseUrl = url, token = session.token, userId = session.userId, userName = session.userName,
                serverId = session.serverId ?: server.id, serverName = server.name, avatarTag = session.avatarTag,
            ),
        )
        graph.recentServers.remember(RecentServer(ServerKind.EMBY, url, server.name, session.serverId ?: server.id))
        graph.homeCache.clear()
        return null
    }

    /** The newest recent Emby server's address (pre-fills the form when nothing is signed in), or "". */
    fun lastAddress(graph: AppGraph): String =
        graph.recentServerList.value.firstOrNull { it.kind == ServerKind.EMBY }?.url.orEmpty()

    /** The sign-in sheet's fields (address, user, password), pre-filled from [address] / [user]. */
    fun fields(address: String = "", user: String = "") = listOf(
        SheetField("Server address", "192.168.0.20:8096", address),
        SheetField("User name", "user", user),
        SheetField("Password", "password", secret = true),
    )

    const val TITLE = "Connect Emby"
    const val HINT = "Sign in with your Emby user. The password is used once to get a sign-in token and is never stored."
}
