package com.ribin.lumenplay.core.store

import kotlinx.coroutines.flow.onStart
import java.util.concurrent.atomic.AtomicBoolean
import com.ribin.lumenplay.core.security.LegacySecrets
import android.content.Context
import androidx.datastore.preferences.core.MutablePreferences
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
import com.ribin.lumenplay.core.model.ServerSession
import com.ribin.lumenplay.core.model.SignedInUser
import com.ribin.lumenplay.core.net.trimUrl
import com.ribin.lumenplay.core.profiles.Profile
import com.ribin.lumenplay.core.security.SecretBox
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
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
    fun toSession(): ServerSession

    /** This server signed in as a profile's user instead ([o] of another family: unchanged). */
    fun overridden(o: ServerOverride): ServerConfig
}

/** Saved Plex server. [token] is plaintext in memory only; stored Keystore-encrypted. */
data class PlexConfig(
    override val baseUrl: String,
    override val token: String,
    val machineId: String,
    override val serverName: String,
    /** Cached signed-in account, for display (refresh via PlexClient.account / PlexAuth.account). */
    val user: SignedInUser? = null,
    /** Takes progress / watched writes, like Jellyfin / Emby (Settings → Servers "Sync progress & watched" decides). */
    override val capabilities: ServerCapabilities = ServerCapabilities(canWrite = true),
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
    override fun overridden(o: ServerOverride): ServerConfig =
        if (o is PlexOverride) copy(token = o.serverToken, accountToken = o.accountToken, user = o.user) else this
    override fun toString() =
        "PlexConfig(baseUrl=$baseUrl, machineId=$machineId, serverName=$serverName, user=$user, capabilities=$capabilities, token=***, accountToken=${if (accountToken == null) "null" else "***"})"
}

/**
 * A saved server that speaks the Jellyfin REST API — Jellyfin itself or Emby (Jellyfin forked
 * Emby). Everything but the [kind] is identical, so display, session and readiness live here
 * once; the two concrete classes only exist so callers can tell them apart by type.
 */
sealed class JellyfinApiConfig : ServerConfig {
    abstract val userId: String
    abstract val userName: String
    abstract val serverId: String
    /** User image tag (from /Users/Me PrimaryImageTag), if any. */
    abstract val avatarTag: String?

    /** Signed-in user for display; avatar is a server-relative image (token goes in a header). */
    val user: SignedInUser
        get() = SignedInUser(name = userName, avatar = avatarTag?.let { Artwork("/Users/$userId/Images/Primary", it) })

    override val displayUser: SignedInUser get() = user

    override fun ready() = baseUrl.isNotBlank() && token.isNotBlank() && userId.isNotBlank()

    override fun toSession() = JellyfinSession(
        server = Server(kind, serverId, serverName.ifBlank { kind.displayName }),
        baseUrl = baseUrl,
        token = token,
        userId = userId,
    )

    /** The same server as another user (profile overlay, refreshed user). */
    abstract fun withUser(token: String, userId: String, userName: String, avatarTag: String?): JellyfinApiConfig

    override fun overridden(o: ServerOverride): ServerConfig =
        if (o is JellyfinOverride) withUser(o.token, o.userId, o.userName, o.avatarTag) else this

    // final: keeps the data subclasses from generating a toString that would print the token
    final override fun toString() =
        "${this::class.simpleName}(baseUrl=$baseUrl, userId=$userId, userName=$userName, serverId=$serverId, serverName=$serverName, token=***)"
}

/** Saved Jellyfin server + signed-in user. */
data class JellyfinConfig(
    override val baseUrl: String,
    override val token: String,
    override val userId: String,
    override val userName: String,
    override val serverId: String,
    override val serverName: String,
    override val avatarTag: String? = null,
    override val capabilities: ServerCapabilities = ServerCapabilities(canWrite = true),
) : JellyfinApiConfig() {
    override val kind: ServerKind get() = ServerKind.JELLYFIN
    override fun withUser(token: String, userId: String, userName: String, avatarTag: String?) =
        copy(token = token, userId = userId, userName = userName, avatarTag = avatarTag)
}

/** Saved Emby server + signed-in user (Emby speaks Jellyfin's API: the session is a [JellyfinSession]). */
data class EmbyConfig(
    override val baseUrl: String,
    override val token: String,
    override val userId: String,
    override val userName: String,
    override val serverId: String,
    override val serverName: String,
    override val avatarTag: String? = null,
    override val capabilities: ServerCapabilities = ServerCapabilities(canWrite = true),
) : JellyfinApiConfig() {
    override val kind: ServerKind get() = ServerKind.EMBY
    override fun withUser(token: String, userId: String, userName: String, avatarTag: String?) =
        copy(token = token, userId = userId, userName = userName, avatarTag = avatarTag)
}

/** Fallback server name when the server reports none. */
private val ServerKind.displayName: String
    get() = when (this) {
        ServerKind.PLEX -> "Plex"
        ServerKind.JELLYFIN -> "Jellyfin"
        ServerKind.EMBY -> "Emby"
    }

/**
 * Every saved server — a list, at most one per [ServerKind], kept in [ServerKind] order (so
 * rows, avatars and sources come out in a stable order). Adding a service = a new
 * [ServerConfig] + its storage codec; everything generic here just iterates [configs].
 */
data class StoredServers(
    val configs: List<ServerConfig> = emptyList(),
    /** Whose sign-ins these are ("owner" = the stored ones; see core profiles). */
    val profileId: String = Profile.OWNER,
    /** Signed-in servers the user switched off ("Show in LumenPlay"; see [visibleOnly]). */
    val hidden: Set<ServerKind> = emptySet(),
    /** Servers whose Settings → Servers "Use favorites" is off (default on: absent). */
    val favoritesOff: Set<ServerKind> = emptySet(),
) {
    /** Convenience for the Plex + Jellyfin pair (tests, demo, profile overlays). */
    constructor(
        plex: PlexConfig?,
        jellyfin: JellyfinConfig? = null,
        profileId: String = Profile.OWNER,
        hidden: Set<ServerKind> = emptySet(),
    ) : this(listOfNotNull(plex, jellyfin), profileId, hidden, emptySet())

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

    /**
     * Which servers + profile a cached Home (and the watched-anywhere lookup) belongs to:
     * "KIND:id,KIND:id|profile". Home and LumenTV's server link must agree on it, or one
     * misses the other's cache.
     */
    val homeCacheTag: String get() = sessions.joinToString(",") { "${it.server.kind}:${it.server.id}" } + "|" + profileId

    /** Each server with its signed-in user (header avatars). */
    val users: List<Pair<Server, SignedInUser>> get() = configs.map { it.toSession().server to it.displayUser }

    /** Servers that accept writes (watched state, progress). */
    val writable: List<Server> get() = configs.filter { it.capabilities.canWrite }.map { it.toSession().server }

    fun isVisible(kind: ServerKind) = kind !in hidden

    /** Settings → Servers "Use favorites" for [kind] (default on). */
    fun usesFavorites(kind: ServerKind) = kind !in favoritesOff

    /** [config]'s capabilities with its "Use favorites" switch applied (what its library source gets). */
    fun capabilitiesOf(config: ServerConfig) = config.capabilities.copy(favorites = usesFavorites(config.kind))

    /** Servers that take part in favorites (signed in, shown here, "Use favorites" on). */
    val favoriteServers: List<Server> get() = configs.filter { usesFavorites(it.kind) }.map { it.toSession().server }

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
        if (o == null || o.profileId == Profile.OWNER) return this
        val out = configs.mapNotNull { c ->
            val override = o.overrides[c.kind]
            when {
                override != null -> c.overridden(override)
                c.kind in o.hidden -> null
                // a kind the profile says nothing about (e.g. Emby): the owner's sign-in stays
                else -> c
            }
        }
        // never leave a profile with no server at all (that would look like "signed out")
        if (out.isEmpty()) return this
        return StoredServers(out, o.profileId, hidden, favoritesOff)
    }
}

/**
 * A profile's replacement for the owner's sign-ins, applied in memory on top of the stored
 * servers, per [ServerKind]: its own user (token) on a server ([overrides]), or that server
 * hidden when the profile has no user there ([hidden]). Kinds in neither keep the owner's.
 */
data class ProfileOverlay(
    val profileId: String,
    val overrides: Map<ServerKind, ServerOverride>,
    val hidden: Set<ServerKind>,
) {
    /** The Plex Home / Jellyfin users pair (what profiles cover today). */
    constructor(
        profileId: String,
        plex: PlexOverride? = null,
        hidePlex: Boolean = false,
        jellyfin: JellyfinOverride? = null,
        hideJellyfin: Boolean = false,
    ) : this(
        profileId,
        buildMap {
            plex?.let { put(ServerKind.PLEX, it) }
            jellyfin?.let { put(ServerKind.JELLYFIN, it) }
        },
        buildSet {
            if (hidePlex) add(ServerKind.PLEX)
            if (hideJellyfin) add(ServerKind.JELLYFIN)
        },
    )
}

/** A profile's own user on one server family. */
sealed interface ServerOverride

data class PlexOverride(val serverToken: String, val accountToken: String, val user: SignedInUser) : ServerOverride {
    override fun toString() = "PlexOverride(user=$user, tokens=***)"
}

/** Applies to any [JellyfinApiConfig] (Jellyfin or Emby). */
data class JellyfinOverride(val token: String, val userId: String, val userName: String, val avatarTag: String?) : ServerOverride {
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

    /** Set once plaintext tokens from old builds were re-saved encrypted ([LegacySecrets]). */
    private val legacySealed = AtomicBoolean(false)

    /** In-memory servers replacing the stored ones (debug demo mode); never persisted. */
    private val memory = MutableStateFlow<StoredServers?>(null)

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
    val signedInOwner: Flow<StoredServers> = combine(
        store.data
            .onStart { LegacySecrets.sealOnce(legacySealed, store) { ServerPrefs.tokenKeys } }
            .map { ServerPrefs.decode(it, SecretBox::decrypt) }.flowOn(Dispatchers.IO),
        memory,
    ) { disk, mem -> mem ?: disk }
        .distinctUntilChanged()

    /** The owner's VISIBLE sign-ins ([StoredServers.visibleOnly]); re-emits on every change. */
    val ownerServers: Flow<StoredServers> = signedInOwner.map { it.visibleOnly() }.distinctUntilChanged()

    private val overlay = MutableStateFlow<ProfileOverlay?>(null)

    /** The active profile's visible servers (what every screen uses); re-emits on every change. */
    val servers: Flow<StoredServers> = combine(ownerServers, overlay) { s, o -> s.withOverlay(o) }
        .distinctUntilChanged()

    /** Like [servers] but hidden servers included (Settings → Servers cards only). */
    val signedInServers: Flow<StoredServers> = combine(signedInOwner, overlay) { s, o -> s.withOverlay(o) }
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
            val key = ServerPrefs.hiddenKey(kind)
            if (visible) { p.remove(key); return@edit }
            if (ServerPrefs.decode(p, SecretBox::decrypt).canHide(kind)) p[key] = true else ok = false
        }
        return ok
    }

    /** Settings → Servers "Use favorites" for a signed-in server (stored only while off). */
    suspend fun setFavorites(kind: ServerKind, on: Boolean) {
        if (inMemory { s -> s.copy(favoritesOff = if (on) s.favoritesOff - kind else s.favoritesOff + kind) }) return
        store.edit { p ->
            val key = ServerPrefs.favoritesOffKey(kind)
            if (on) p.remove(key) else p[key] = true
        }
    }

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
        store.edit { p -> ServerPrefs.write(p, config, enc) }
    }

    suspend fun savePlex(config: PlexConfig) = save(config)

    suspend fun saveJellyfin(config: JellyfinConfig) = save(config)

    /** Sign out of [kind]. Every server becomes visible again (never "signed in to nothing shown"). */
    suspend fun clear(kind: ServerKind) {
        if (inMemory { it.without(kind).copy(hidden = emptySet(), favoritesOff = it.favoritesOff - kind) }) return
        store.edit { p -> ServerPrefs.clear(p, kind) }
    }

    suspend fun clearPlex() = clear(ServerKind.PLEX)

    suspend fun clearJellyfin() = clear(ServerKind.JELLYFIN)

    private suspend fun encrypt(token: String) = withContext(Dispatchers.IO) { SecretBox.encrypt(token) }

    private companion object {
        val DEVICE_ID = stringPreferencesKey("device_id")
    }
}

/**
 * How saved servers map onto preference keys. The key names are unchanged since the first
 * release (Jellyfin) and the Emby addition, so existing sign-ins keep loading — only the code
 * is shared now: Jellyfin and Emby use one codec with their own key prefix. Pure apart from
 * the injected token decryption, so it is JVM-tested against the stored layout.
 */
internal object ServerPrefs {
    /**
     * One kind's keys + write / read. [hidden] is "Show in LumenPlay" off (absent = shown).
     */
    abstract class Codec(val kind: ServerKind, val hidden: Preferences.Key<Boolean>, val keys: List<Preferences.Key<*>>) {
        /** "Use favorites" off (absent = on); cleared with the sign-in. */
        val favoritesOff: Preferences.Key<Boolean> = booleanPreferencesKey("${hidden.name.removeSuffix("_hidden")}_favorites_off")

        /** Where the Keystore-encrypted token lives. */
        abstract val tokenKey: Preferences.Key<String>

        abstract fun write(p: MutablePreferences, c: ServerConfig, encryptedToken: String)
        abstract fun read(p: Preferences, decrypt: (String) -> String): ServerConfig?
    }

    private val PLEX_URL = stringPreferencesKey("plex_url")
    private val PLEX_TOKEN = stringPreferencesKey("plex_token")
    private val PLEX_MACHINE_ID = stringPreferencesKey("plex_machine_id")
    private val PLEX_NAME = stringPreferencesKey("plex_server_name")
    private val PLEX_USER_NAME = stringPreferencesKey("plex_user_name")
    private val PLEX_USER_AVATAR = stringPreferencesKey("plex_user_avatar_url")
    // written as false by releases before Plex sync; no longer written or read (cleared on sign-out)
    private val PLEX_CAN_WRITE = booleanPreferencesKey("plex_can_write")
    private val PLEX_HIDDEN = booleanPreferencesKey("plex_hidden")

    private object PlexCodec : Codec(
        ServerKind.PLEX, PLEX_HIDDEN,
        listOf(PLEX_URL, PLEX_TOKEN, PLEX_MACHINE_ID, PLEX_NAME, PLEX_USER_NAME, PLEX_USER_AVATAR, PLEX_CAN_WRITE),
    ) {
        override val tokenKey get() = PLEX_TOKEN

        override fun write(p: MutablePreferences, c: ServerConfig, encryptedToken: String) {
            val config = c as PlexConfig
            p[PLEX_URL] = config.baseUrl.trimUrl()
            p[PLEX_TOKEN] = encryptedToken
            p[PLEX_MACHINE_ID] = config.machineId
            p[PLEX_NAME] = config.serverName
            writeUser(p, config.user)
            p.remove(PLEX_CAN_WRITE)
        }

        fun writeUser(p: MutablePreferences, user: SignedInUser?) {
            p[PLEX_USER_NAME] = user?.name.orEmpty()
            p[PLEX_USER_AVATAR] = user?.avatarUrl.orEmpty()
        }

        override fun read(p: Preferences, decrypt: (String) -> String): ServerConfig? = PlexConfig(
            baseUrl = p[PLEX_URL].orEmpty(),
            token = decrypt(p[PLEX_TOKEN].orEmpty()),
            machineId = p[PLEX_MACHINE_ID].orEmpty(),
            serverName = p[PLEX_NAME].orEmpty(),
            user = p[PLEX_USER_NAME]?.takeIf { it.isNotBlank() }?.let {
                SignedInUser(name = it, avatarUrl = p[PLEX_USER_AVATAR]?.takeIf { a -> a.isNotBlank() })
            },
        ).takeIf { it.ready() }
    }

    /**
     * Jellyfin-API servers: keys "<prefix>_url", "<prefix>_token", … ("jellyfin_…" / "emby_…").
     * Writes capability is not stored (both default to writable, as before).
     */
    private class JellyfinApiCodec(
        kind: ServerKind,
        prefix: String,
        val create: (baseUrl: String, token: String, userId: String, userName: String, serverId: String, serverName: String, avatarTag: String?) -> JellyfinApiConfig,
    ) : Codec(
        kind,
        booleanPreferencesKey("${prefix}_hidden"),
        listOf("url", "token", "user_id", "user_name", "server_id", "server_name", "user_avatar_tag").map { stringPreferencesKey("${prefix}_$it") },
    ) {
        val url = stringPreferencesKey("${prefix}_url")
        val token = stringPreferencesKey("${prefix}_token")
        val userId = stringPreferencesKey("${prefix}_user_id")
        val userName = stringPreferencesKey("${prefix}_user_name")
        val serverId = stringPreferencesKey("${prefix}_server_id")
        val serverName = stringPreferencesKey("${prefix}_server_name")
        val avatarTag = stringPreferencesKey("${prefix}_user_avatar_tag")
        override val tokenKey get() = token

        override fun write(p: MutablePreferences, c: ServerConfig, encryptedToken: String) {
            val config = c as JellyfinApiConfig
            require(config.kind == kind) { "a ${config.kind} config in the $kind codec" }
            p[url] = config.baseUrl.trimUrl()
            p[token] = encryptedToken
            p[userId] = config.userId
            p[serverId] = config.serverId
            p[serverName] = config.serverName
            writeUser(p, config.userName, config.avatarTag)
        }

        fun writeUser(p: MutablePreferences, name: String, tag: String?) {
            p[userName] = name
            p[avatarTag] = tag.orEmpty()
        }

        override fun read(p: Preferences, decrypt: (String) -> String): ServerConfig? = create(
            p[url].orEmpty(),
            decrypt(p[token].orEmpty()),
            p[userId].orEmpty(),
            p[userName].orEmpty(),
            p[serverId].orEmpty(),
            p[serverName].orEmpty(),
            p[avatarTag]?.takeIf { it.isNotBlank() },
        ).takeIf { it.ready() }
    }

    /** One codec per supported kind (in [ServerKind] order). */
    private val CODECS: List<Codec> = listOf(
        PlexCodec,
        JellyfinApiCodec(ServerKind.JELLYFIN, "jellyfin") { u, t, id, n, sid, sn, a -> JellyfinConfig(u, t, id, n, sid, sn, a) },
        JellyfinApiCodec(ServerKind.EMBY, "emby") { u, t, id, n, sid, sn, a -> EmbyConfig(u, t, id, n, sid, sn, a) },
    )

    private fun codec(kind: ServerKind): Codec = CODECS.first { it.kind == kind }

    /** Every kind's token key (re-sealing legacy plaintext tokens). */
    val tokenKeys: List<Preferences.Key<String>> get() = CODECS.map { it.tokenKey }

    fun hiddenKey(kind: ServerKind): Preferences.Key<Boolean> = codec(kind).hidden

    fun favoritesOffKey(kind: ServerKind): Preferences.Key<Boolean> = codec(kind).favoritesOff

    fun decode(p: Preferences, decrypt: (String) -> String): StoredServers {
        val configs = CODECS.mapNotNull { it.read(p, decrypt) }
        val hidden = configs.filter { p[codec(it.kind).hidden] == true }.map { it.kind }.toSet()
        val favoritesOff = configs.filter { p[codec(it.kind).favoritesOff] == true }.map { it.kind }.toSet()
        return StoredServers(configs, hidden = hidden, favoritesOff = favoritesOff)
    }

    fun write(p: MutablePreferences, config: ServerConfig, encryptedToken: String) = codec(config.kind).write(p, config, encryptedToken)

    /** Removes [kind]'s sign-in and every server's "hidden" flag (all visible again). */
    fun clear(p: MutablePreferences, kind: ServerKind) {
        codec(kind).keys.forEach { p.remove(it) }
        p.remove(codec(kind).favoritesOff)
        CODECS.forEach { p.remove(it.hidden) }
    }
}

// Single DataStore instance per process (DataStore forbids two for the same file).
private val Context.serverDataStore by preferencesDataStore(name = "lumenplay_servers")
