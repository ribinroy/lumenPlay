package com.ribin.lumenplay.core.store

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.ribin.lumenplay.core.model.Artwork
import com.ribin.lumenplay.core.model.JellyfinSession
import com.ribin.lumenplay.core.model.PlexSession
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerCapabilities
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.model.SignedInUser
import com.ribin.lumenplay.core.net.trimUrl
import com.ribin.lumenplay.core.security.SecretBox
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import java.util.UUID

/**
 * One saved server of any kind (at most one per [ServerKind] in [StoredServers]). Generic code
 * (sessions, visibility, header avatars, library sources) works on this; kind-specific code
 * (sign-in, profiles) uses the concrete type.
 */
sealed interface ServerConfig {
    val kind: ServerKind
    val baseUrl: String
    val token: String
    val serverName: String
    val capabilities: ServerCapabilities
    /** The signed-in user for display (header avatars, Settings cards). */
    val displayUser: SignedInUser
    fun ready(): Boolean
    fun toSession(): com.ribin.lumenplay.core.model.ServerSession
}

/** Saved Plex server. [token] is plaintext in memory only; stored Keystore-encrypted. */
data class PlexConfig(
    override val baseUrl: String,
    override val token: String,
    val machineId: String,
    override val serverName: String,
    /** Cached signed-in account, for display (refresh via PlexClient.account / PlexAuth.account). */
    val user: SignedInUser? = null,
    /** Writes stay OFF unless explicitly verified — the user's Plex access is read-only. */
    override val capabilities: ServerCapabilities = ServerCapabilities.READ_ONLY,
    /**
     * plex.tv token of the active profile's user (Watchlist, Home users) when it differs
     * from [token] (a Home user's server access token). In memory only, never stored here.
     */
    val accountToken: String? = null,
) : ServerConfig {
    override val kind: ServerKind get() = ServerKind.PLEX
    override val displayUser: SignedInUser get() = user ?: SignedInUser(serverName.ifBlank { "Plex" })
    /** The token for plex.tv account calls. */
    val plexTvToken: String get() = accountToken ?: token
    override fun ready() = baseUrl.isNotBlank() && token.isNotBlank()
    override fun toSession() = PlexSession(
        server = Server(ServerKind.PLEX, machineId, serverName.ifBlank { "Plex" }),
        baseUrl = baseUrl,
        token = token,
    )
    override fun toString() =
        "PlexConfig(baseUrl=$baseUrl, machineId=$machineId, serverName=$serverName, user=$user, capabilities=$capabilities, token=***, accountToken=${if (accountToken == null) "null" else "***"})"
}

/** Saved Jellyfin server + signed-in user. */
data class JellyfinConfig(
    override val baseUrl: String,
    override val token: String,
    val userId: String,
    val userName: String,
    val serverId: String,
    override val serverName: String,
    /** Jellyfin user image tag (from /Users/Me PrimaryImageTag), if any. */
    val avatarTag: String? = null,
    override val capabilities: ServerCapabilities = ServerCapabilities(canWrite = true),
) : ServerConfig {
    override val kind: ServerKind get() = ServerKind.JELLYFIN
    override val displayUser: SignedInUser get() = user

    /** Signed-in user for display; avatar is a server-relative image (token goes in a header). */
    val user: SignedInUser
        get() = SignedInUser(
            name = userName,
            avatar = avatarTag?.let { Artwork("/Users/$userId/Images/Primary", it) },
        )

    override fun ready() = baseUrl.isNotBlank() && token.isNotBlank() && userId.isNotBlank()
    override fun toSession() = JellyfinSession(
        server = Server(ServerKind.JELLYFIN, serverId, serverName.ifBlank { "Jellyfin" }),
        baseUrl = baseUrl,
        token = token,
        userId = userId,
    )
    override fun toString() =
        "JellyfinConfig(baseUrl=$baseUrl, userId=$userId, userName=$userName, serverId=$serverId, serverName=$serverName, token=***)"
}

/**
 * Every saved server — a list, at most one per [ServerKind], kept in [ServerKind] order (so
 * rows, avatars and sources come out in a stable order). Adding a service = a new
 * [ServerConfig] + its storage codec; everything generic here just iterates [configs].
 */
/** Saved Emby server + signed-in user (Emby speaks Jellyfin's API: the session is a [JellyfinSession]). */
data class EmbyConfig(
    override val baseUrl: String,
    override val token: String,
    val userId: String,
    val userName: String,
    val serverId: String,
    override val serverName: String,
    /** Emby user image tag (PrimaryImageTag), if any. */
    val avatarTag: String? = null,
    override val capabilities: ServerCapabilities = ServerCapabilities(canWrite = true),
) : ServerConfig {
    override val kind: ServerKind get() = ServerKind.EMBY
    override val displayUser: SignedInUser
        get() = SignedInUser(name = userName, avatar = avatarTag?.let { Artwork("/Users/$userId/Images/Primary", it) })

    override fun ready() = baseUrl.isNotBlank() && token.isNotBlank() && userId.isNotBlank()
    override fun toSession() = JellyfinSession(
        server = Server(ServerKind.EMBY, serverId, serverName.ifBlank { "Emby" }),
        baseUrl = baseUrl,
        token = token,
        userId = userId,
    )
    override fun toString() =
        "EmbyConfig(baseUrl=$baseUrl, userId=$userId, userName=$userName, serverId=$serverId, serverName=$serverName, token=***)"
}

data class StoredServers(
    val configs: List<ServerConfig> = emptyList(),
    /** Whose sign-ins these are ("owner" = the stored ones; see core profiles). */
    val profileId: String = com.ribin.lumenplay.core.profiles.Profile.OWNER,
    /** Signed-in servers the user switched off ("Show in LumenPlay"; see [visibleOnly]). */
    val hidden: Set<ServerKind> = emptySet(),
) {
    /** Convenience for the Plex + Jellyfin pair (tests, demo, profile overlays). */
    constructor(
        plex: PlexConfig?,
        jellyfin: JellyfinConfig? = null,
        profileId: String = com.ribin.lumenplay.core.profiles.Profile.OWNER,
        hidden: Set<ServerKind> = emptySet(),
    ) : this(listOfNotNull(plex, jellyfin), profileId, hidden)

    init {
        require(configs.map { it.kind }.distinct().size == configs.size) { "one saved server per kind" }
    }

    fun config(kind: ServerKind): ServerConfig? = configs.firstOrNull { it.kind == kind }
    val plex: PlexConfig? get() = configs.firstNotNullOfOrNull { it as? PlexConfig }
    val jellyfin: JellyfinConfig? get() = configs.firstNotNullOfOrNull { it as? JellyfinConfig }
    val emby: EmbyConfig? get() = configs.firstNotNullOfOrNull { it as? EmbyConfig }

    /** [config] added (or replacing the saved server of its kind). */
    fun with(config: ServerConfig): StoredServers =
        copy(configs = (configs.filter { it.kind != config.kind } + config).sortedBy { it.kind.ordinal })

    /** The saved server of [kind] removed. */
    fun without(kind: ServerKind): StoredServers = copy(configs = configs.filter { it.kind != kind })

    val sessions get() = configs.map { it.toSession() }
    val isEmpty get() = configs.isEmpty()

    /** Each server with its signed-in user (header avatars). */
    val users: List<Pair<Server, SignedInUser>> get() = configs.map { it.toSession().server to it.displayUser }

    /** Servers that accept writes (watched state, progress): Plex is read-only unless verified. */
    val writable: List<Server> get() = configs.filter { it.capabilities.canWrite }.map { it.toSession().server }

    fun isVisible(kind: ServerKind) = kind !in hidden

    /** [kind] may be hidden only while another signed-in server stays visible. */
    fun canHide(kind: ServerKind): Boolean = configs.any { it.kind != kind && isVisible(it.kind) }

    /**
     * THE server-visibility filter: a hidden server is dropped here, so nothing downstream
     * (Home, grids, search, details, player, screensaver, deep links…) ever sees its session,
     * and nothing is fetched from it. Never hides everything (that would look "signed out").
     */
    fun visibleOnly(): StoredServers {
        if (hidden.isEmpty()) return this
        val shown = configs.filter { it.kind !in hidden }
        if (shown.isEmpty()) return this
        return copy(configs = shown)
    }

    /** The active profile's view of the owner's servers (see [ProfileOverlay]). */
    fun withOverlay(o: ProfileOverlay?): StoredServers {
        if (o == null || o.profileId == com.ribin.lumenplay.core.profiles.Profile.OWNER) return this
        val out = configs.mapNotNull { c ->
            when (c) {
                is PlexConfig -> when {
                    o.plex != null -> c.copy(token = o.plex.serverToken, accountToken = o.plex.accountToken, user = o.plex.user)
                    o.hidePlex -> null
                    else -> c
                }
                is JellyfinConfig -> when {
                    o.jellyfin != null -> c.copy(token = o.jellyfin.token, userId = o.jellyfin.userId, userName = o.jellyfin.userName, avatarTag = o.jellyfin.avatarTag)
                    o.hideJellyfin -> null
                    else -> c
                }
                // profiles (Plex Home / Jellyfin users) don't cover Emby: the owner's sign-in stays
                is EmbyConfig -> c
            }
        }
        // never leave a profile with no server at all (that would look like "signed out")
        if (out.isEmpty()) return this
        return StoredServers(out, o.profileId, hidden)
    }
}

/**
 * A profile's replacement for the owner's sign-ins, applied in memory on top of the stored
 * servers: its own user (token) on a server, or that server hidden when the profile has no
 * user there.
 */
data class ProfileOverlay(
    val profileId: String,
    val plex: PlexOverride? = null,
    val hidePlex: Boolean = false,
    val jellyfin: JellyfinOverride? = null,
    val hideJellyfin: Boolean = false,
)

data class PlexOverride(val serverToken: String, val accountToken: String, val user: SignedInUser) {
    override fun toString() = "PlexOverride(user=$user, tokens=***)"
}

data class JellyfinOverride(val token: String, val userId: String, val userName: String, val avatarTag: String?) {
    override fun toString() = "JellyfinOverride(userId=$userId, userName=$userName, token=***)"
}

/**
 * DataStore-backed store for the configured servers (adapted from LumenTV's SettingsStore).
 * Tokens are AES-GCM encrypted with a Keystore key ([SecretBox]); everything else is plain.
 * Also owns the per-install device id used as Plex client identifier / Jellyfin DeviceId.
 */
class ServerStore(context: Context) {
    private val appContext = context.applicationContext
    private val store get() = appContext.serverDataStore

    /** In-memory servers replacing the stored ones (debug demo mode); never persisted. */
    private val memory = kotlinx.coroutines.flow.MutableStateFlow<StoredServers?>(null)

    /**
     * Debug demo mode: show [servers] instead of the stored sign-ins until the process ends.
     * Every write below then changes only this in-memory copy — the stored sign-ins are
     * never touched.
     */
    fun useInMemory(servers: StoredServers) { memory.value = servers }

    /** True when [useInMemory] applied [change] (so the caller must not touch the disk). */
    private fun inMemory(change: (StoredServers) -> StoredServers): Boolean {
        val m = memory.value ?: return false
        memory.value = change(m)
        return true
    }

    /**
     * Every stored sign-in, hidden ones included (Settings' server cards, the LumenTV link,
     * "Change server"). Content screens never use this — see [ownerServers] / [servers].
     * Decrypted off the main thread.
     */
    val signedInOwner: Flow<StoredServers> = kotlinx.coroutines.flow.combine(
        store.data.map { decode(it) }.flowOn(Dispatchers.IO),
        memory,
    ) { disk, mem -> mem ?: disk }
        .distinctUntilChanged()

    /** The owner's VISIBLE sign-ins ([StoredServers.visibleOnly]); re-emits on every change. */
    val ownerServers: Flow<StoredServers> = signedInOwner.map { it.visibleOnly() }.distinctUntilChanged()

    private val overlay = kotlinx.coroutines.flow.MutableStateFlow<ProfileOverlay?>(null)

    /** The active profile's visible servers (what every screen uses); re-emits on every change. */
    val servers: Flow<StoredServers> = kotlinx.coroutines.flow.combine(ownerServers, overlay) { s, o -> s.withOverlay(o) }
        .distinctUntilChanged()

    /** Like [servers] but hidden servers included (Settings → Servers cards only). */
    val signedInServers: Flow<StoredServers> = kotlinx.coroutines.flow.combine(signedInOwner, overlay) { s, o -> s.withOverlay(o) }
        .distinctUntilChanged()

    suspend fun read(): StoredServers = servers.first()

    suspend fun readOwner(): StoredServers = ownerServers.first()

    suspend fun readSignedIn(): StoredServers = signedInServers.first()

    suspend fun readSignedInOwner(): StoredServers = signedInOwner.first()

    /**
     * "Show in LumenPlay" for a signed-in server. Hiding keeps the sign-in (token) and is
     * refused (false) unless another server stays visible.
     */
    suspend fun setVisible(kind: ServerKind, visible: Boolean): Boolean {
        var ok = true
        if (inMemory { s -> if (visible || s.canHide(kind)) s.copy(hidden = if (visible) s.hidden - kind else s.hidden + kind) else { ok = false; s } }) return ok
        store.edit { p ->
            if (visible) { p.remove(hiddenKey(kind)); return@edit }
            if (decode(p).canHide(kind)) p[hiddenKey(kind)] = true else ok = false
        }
        return ok
    }

    private fun hiddenKey(kind: ServerKind) = codec(kind).hidden

    /** Switch whose sign-ins [servers] shows (null = the owner's). In memory only. */
    fun setOverlay(o: ProfileOverlay?) { overlay.value = o }

    /** Stable random id for this install (created on first use). */
    suspend fun deviceId(): String {
        store.data.first()[DEVICE_ID]?.let { return it }
        var id = ""
        store.edit { p -> id = p[DEVICE_ID] ?: "lumenplay-${UUID.randomUUID()}".also { p[DEVICE_ID] = it } }
        return id
    }

    /** Save (or replace) the server of [config]'s kind. The token is stored Keystore-encrypted. */
    suspend fun save(config: ServerConfig) {
        if (inMemory { it.with(config) }) return
        val enc = encrypt(config.token.trim())
        store.edit { p -> codec(config.kind).write(p, config, enc) }
    }

    suspend fun savePlex(config: PlexConfig) = save(config)

    suspend fun saveJellyfin(config: JellyfinConfig) = save(config)

    /** Update only the cached display user (e.g. after a background refresh). */
    suspend fun updatePlexUser(user: SignedInUser) {
        if (inMemory { s -> s.plex?.let { s.with(it.copy(user = user)) } ?: s }) return
        store.edit { p ->
            p[PLEX_USER_NAME] = user.name
            p[PLEX_USER_AVATAR] = user.avatarUrl.orEmpty()
        }
    }

    suspend fun updateJellyfinUser(name: String, avatarTag: String?) {
        if (inMemory { s -> s.jellyfin?.let { s.with(it.copy(userName = name, avatarTag = avatarTag)) } ?: s }) return
        store.edit { p ->
            p[JF_USER_NAME] = name
            p[JF_AVATAR_TAG] = avatarTag.orEmpty()
        }
    }

    /** Sign out of [kind]. Every server becomes visible again (never "signed in to nothing shown"). */
    suspend fun clear(kind: ServerKind) {
        if (inMemory { it.without(kind).copy(hidden = emptySet()) }) return
        store.edit { p ->
            codec(kind).keys.forEach { p.remove(it) }
            CODECS.forEach { p.remove(it.hidden) }
        }
    }

    suspend fun clearPlex() = clear(ServerKind.PLEX)

    suspend fun clearJellyfin() = clear(ServerKind.JELLYFIN)

    private suspend fun encrypt(token: String) =
        kotlinx.coroutines.withContext(Dispatchers.IO) { SecretBox.encrypt(token) }

    private fun decode(p: Preferences): StoredServers {
        val configs = CODECS.mapNotNull { it.read(p) }
        val hidden = configs.filter { p[codec(it.kind).hidden] == true }.map { it.kind }.toSet()
        return StoredServers(configs, hidden = hidden)
    }

    /**
     * How one kind of server is stored: its keys (unchanged from the first release, so saved
     * sign-ins keep loading), plus write / read. A new service adds one of these.
     */
    private abstract class Codec(val kind: ServerKind, val hidden: Preferences.Key<Boolean>, val keys: List<Preferences.Key<*>>) {
        abstract fun write(p: androidx.datastore.preferences.core.MutablePreferences, c: ServerConfig, encryptedToken: String)
        abstract fun read(p: Preferences): ServerConfig?
    }

    private object PlexCodec : Codec(
        ServerKind.PLEX, PLEX_HIDDEN,
        listOf(PLEX_URL, PLEX_TOKEN, PLEX_MACHINE_ID, PLEX_NAME, PLEX_USER_NAME, PLEX_USER_AVATAR, PLEX_CAN_WRITE),
    ) {
        override fun write(p: androidx.datastore.preferences.core.MutablePreferences, c: ServerConfig, encryptedToken: String) {
            val config = c as PlexConfig
            p[PLEX_URL] = config.baseUrl.trimUrl()
            p[PLEX_TOKEN] = encryptedToken
            p[PLEX_MACHINE_ID] = config.machineId
            p[PLEX_NAME] = config.serverName
            p[PLEX_USER_NAME] = config.user?.name.orEmpty()
            p[PLEX_USER_AVATAR] = config.user?.avatarUrl.orEmpty()
            p[PLEX_CAN_WRITE] = config.capabilities.canWrite
        }

        override fun read(p: Preferences): ServerConfig? = PlexConfig(
            baseUrl = p[PLEX_URL].orEmpty(),
            token = SecretBox.decrypt(p[PLEX_TOKEN].orEmpty()),
            machineId = p[PLEX_MACHINE_ID].orEmpty(),
            serverName = p[PLEX_NAME].orEmpty(),
            user = p[PLEX_USER_NAME]?.takeIf { it.isNotBlank() }?.let {
                SignedInUser(name = it, avatarUrl = p[PLEX_USER_AVATAR]?.takeIf { a -> a.isNotBlank() })
            },
            capabilities = ServerCapabilities(canWrite = p[PLEX_CAN_WRITE] ?: false),
        ).takeIf { it.ready() }
    }

    private object JellyfinCodec : Codec(
        ServerKind.JELLYFIN, JF_HIDDEN,
        listOf(JF_URL, JF_TOKEN, JF_USER_ID, JF_USER_NAME, JF_SERVER_ID, JF_SERVER_NAME, JF_AVATAR_TAG),
    ) {
        override fun write(p: androidx.datastore.preferences.core.MutablePreferences, c: ServerConfig, encryptedToken: String) {
            val config = c as JellyfinConfig
            p[JF_URL] = config.baseUrl.trimUrl()
            p[JF_TOKEN] = encryptedToken
            p[JF_USER_ID] = config.userId
            p[JF_USER_NAME] = config.userName
            p[JF_SERVER_ID] = config.serverId
            p[JF_SERVER_NAME] = config.serverName
            p[JF_AVATAR_TAG] = config.avatarTag.orEmpty()
        }

        override fun read(p: Preferences): ServerConfig? = JellyfinConfig(
            baseUrl = p[JF_URL].orEmpty(),
            token = SecretBox.decrypt(p[JF_TOKEN].orEmpty()),
            userId = p[JF_USER_ID].orEmpty(),
            userName = p[JF_USER_NAME].orEmpty(),
            serverId = p[JF_SERVER_ID].orEmpty(),
            serverName = p[JF_SERVER_NAME].orEmpty(),
            avatarTag = p[JF_AVATAR_TAG]?.takeIf { it.isNotBlank() },
        ).takeIf { it.ready() }
    }

    private object EmbyCodec : Codec(
        ServerKind.EMBY, EMBY_HIDDEN,
        listOf(EMBY_URL, EMBY_TOKEN, EMBY_USER_ID, EMBY_USER_NAME, EMBY_SERVER_ID, EMBY_SERVER_NAME, EMBY_AVATAR_TAG),
    ) {
        override fun write(p: androidx.datastore.preferences.core.MutablePreferences, c: ServerConfig, encryptedToken: String) {
            val config = c as EmbyConfig
            p[EMBY_URL] = config.baseUrl.trimUrl()
            p[EMBY_TOKEN] = encryptedToken
            p[EMBY_USER_ID] = config.userId
            p[EMBY_USER_NAME] = config.userName
            p[EMBY_SERVER_ID] = config.serverId
            p[EMBY_SERVER_NAME] = config.serverName
            p[EMBY_AVATAR_TAG] = config.avatarTag.orEmpty()
        }

        override fun read(p: Preferences): ServerConfig? = EmbyConfig(
            baseUrl = p[EMBY_URL].orEmpty(),
            token = SecretBox.decrypt(p[EMBY_TOKEN].orEmpty()),
            userId = p[EMBY_USER_ID].orEmpty(),
            userName = p[EMBY_USER_NAME].orEmpty(),
            serverId = p[EMBY_SERVER_ID].orEmpty(),
            serverName = p[EMBY_SERVER_NAME].orEmpty(),
            avatarTag = p[EMBY_AVATAR_TAG]?.takeIf { it.isNotBlank() },
        ).takeIf { it.ready() }
    }

    private fun codec(kind: ServerKind): Codec = CODECS.first { it.kind == kind }

    private companion object {
        val DEVICE_ID = stringPreferencesKey("device_id")
        val PLEX_URL = stringPreferencesKey("plex_url")
        val PLEX_TOKEN = stringPreferencesKey("plex_token")
        val PLEX_MACHINE_ID = stringPreferencesKey("plex_machine_id")
        val PLEX_NAME = stringPreferencesKey("plex_server_name")
        val PLEX_USER_NAME = stringPreferencesKey("plex_user_name")
        val PLEX_USER_AVATAR = stringPreferencesKey("plex_user_avatar_url")
        val PLEX_CAN_WRITE = booleanPreferencesKey("plex_can_write")
        val JF_AVATAR_TAG = stringPreferencesKey("jellyfin_user_avatar_tag")
        val JF_URL = stringPreferencesKey("jellyfin_url")
        val JF_TOKEN = stringPreferencesKey("jellyfin_token")
        val JF_USER_ID = stringPreferencesKey("jellyfin_user_id")
        val JF_USER_NAME = stringPreferencesKey("jellyfin_user_name")
        val JF_SERVER_ID = stringPreferencesKey("jellyfin_server_id")
        val JF_SERVER_NAME = stringPreferencesKey("jellyfin_server_name")
        /** "Show in LumenPlay" off (absent = shown). */
        val PLEX_HIDDEN = booleanPreferencesKey("plex_hidden")
        val JF_HIDDEN = booleanPreferencesKey("jellyfin_hidden")

        /** One codec per supported kind (in [ServerKind] order). */
        val EMBY_URL = stringPreferencesKey("emby_url")
        val EMBY_TOKEN = stringPreferencesKey("emby_token")
        val EMBY_USER_ID = stringPreferencesKey("emby_user_id")
        val EMBY_USER_NAME = stringPreferencesKey("emby_user_name")
        val EMBY_SERVER_ID = stringPreferencesKey("emby_server_id")
        val EMBY_SERVER_NAME = stringPreferencesKey("emby_server_name")
        val EMBY_AVATAR_TAG = stringPreferencesKey("emby_user_avatar_tag")
        val EMBY_HIDDEN = booleanPreferencesKey("emby_hidden")

        val CODECS: List<Codec> by lazy { listOf(PlexCodec, JellyfinCodec, EmbyCodec) }
    }
}

// Single DataStore instance per process (DataStore forbids two for the same file).
private val Context.serverDataStore by preferencesDataStore(name = "lumenplay_servers")
