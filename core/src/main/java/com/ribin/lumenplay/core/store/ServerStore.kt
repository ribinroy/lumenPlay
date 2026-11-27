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

/** Saved Plex server. [token] is plaintext in memory only; stored Keystore-encrypted. */
data class PlexConfig(
    val baseUrl: String,
    val token: String,
    val machineId: String,
    val serverName: String,
    /** Cached signed-in account, for display (refresh via PlexClient.account / PlexAuth.account). */
    val user: SignedInUser? = null,
    /** Writes stay OFF unless explicitly verified — the user's Plex access is read-only. */
    val capabilities: ServerCapabilities = ServerCapabilities.READ_ONLY,
    /**
     * plex.tv token of the active profile's user (Watchlist, Home users) when it differs
     * from [token] (a Home user's server access token). In memory only, never stored here.
     */
    val accountToken: String? = null,
) {
    /** The token for plex.tv account calls. */
    val plexTvToken: String get() = accountToken ?: token
    fun ready() = baseUrl.isNotBlank() && token.isNotBlank()
    fun toSession() = PlexSession(
        server = Server(ServerKind.PLEX, machineId, serverName.ifBlank { "Plex" }),
        baseUrl = baseUrl,
        token = token,
    )
    override fun toString() =
        "PlexConfig(baseUrl=$baseUrl, machineId=$machineId, serverName=$serverName, user=$user, capabilities=$capabilities, token=***, accountToken=${if (accountToken == null) "null" else "***"})"
}

/** Saved Jellyfin server + signed-in user. */
data class JellyfinConfig(
    val baseUrl: String,
    val token: String,
    val userId: String,
    val userName: String,
    val serverId: String,
    val serverName: String,
    /** Jellyfin user image tag (from /Users/Me PrimaryImageTag), if any. */
    val avatarTag: String? = null,
    val capabilities: ServerCapabilities = ServerCapabilities(canWrite = true),
) {
    /** Signed-in user for display; avatar is a server-relative image (token goes in a header). */
    val user: SignedInUser
        get() = SignedInUser(
            name = userName,
            avatar = avatarTag?.let { Artwork("/Users/$userId/Images/Primary", it) },
        )

    fun ready() = baseUrl.isNotBlank() && token.isNotBlank() && userId.isNotBlank()
    fun toSession() = JellyfinSession(
        server = Server(ServerKind.JELLYFIN, serverId, serverName.ifBlank { "Jellyfin" }),
        baseUrl = baseUrl,
        token = token,
        userId = userId,
    )
    override fun toString() =
        "JellyfinConfig(baseUrl=$baseUrl, userId=$userId, userName=$userName, serverId=$serverId, serverName=$serverName, token=***)"
}

data class StoredServers(
    val plex: PlexConfig? = null,
    val jellyfin: JellyfinConfig? = null,
    /** Whose sign-ins these are ("owner" = the stored ones; see core profiles). */
    val profileId: String = com.ribin.lumenplay.core.profiles.Profile.OWNER,
    /** Signed-in servers the user switched off ("Show in LumenPlay"; see [visibleOnly]). */
    val hidden: Set<ServerKind> = emptySet(),
) {
    val sessions get() = listOfNotNull(plex?.toSession(), jellyfin?.toSession())
    val isEmpty get() = plex == null && jellyfin == null

    fun isVisible(kind: ServerKind) = kind !in hidden

    /** [kind] may be hidden only while another signed-in server stays visible. */
    fun canHide(kind: ServerKind): Boolean {
        val other = if (kind == ServerKind.PLEX) ServerKind.JELLYFIN else ServerKind.PLEX
        return (if (other == ServerKind.PLEX) plex else jellyfin) != null && isVisible(other)
    }

    /**
     * THE server-visibility filter: a hidden server is dropped here, so nothing downstream
     * (Home, grids, search, details, player, screensaver, deep links…) ever sees its session,
     * and nothing is fetched from it. Never hides everything (that would look "signed out").
     */
    fun visibleOnly(): StoredServers {
        if (hidden.isEmpty()) return this
        val p = plex?.takeIf { ServerKind.PLEX !in hidden }
        val j = jellyfin?.takeIf { ServerKind.JELLYFIN !in hidden }
        if (p == null && j == null) return this
        return copy(plex = p, jellyfin = j)
    }

    /** The active profile's view of the owner's servers (see [ProfileOverlay]). */
    fun withOverlay(o: ProfileOverlay?): StoredServers {
        if (o == null || o.profileId == com.ribin.lumenplay.core.profiles.Profile.OWNER) return this
        val p = plex?.let { c ->
            when {
                o.plex != null -> c.copy(token = o.plex.serverToken, accountToken = o.plex.accountToken, user = o.plex.user)
                o.hidePlex -> null
                else -> c
            }
        }
        val j = jellyfin?.let { c ->
            when {
                o.jellyfin != null -> c.copy(token = o.jellyfin.token, userId = o.jellyfin.userId, userName = o.jellyfin.userName, avatarTag = o.jellyfin.avatarTag)
                o.hideJellyfin -> null
                else -> c
            }
        }
        // never leave a profile with no server at all (that would look like "signed out")
        if (p == null && j == null) return this
        return StoredServers(p, j, o.profileId, hidden)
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

    private fun hiddenKey(kind: ServerKind) = if (kind == ServerKind.PLEX) PLEX_HIDDEN else JF_HIDDEN

    /** Switch whose sign-ins [servers] shows (null = the owner's). In memory only. */
    fun setOverlay(o: ProfileOverlay?) { overlay.value = o }

    /** Stable random id for this install (created on first use). */
    suspend fun deviceId(): String {
        store.data.first()[DEVICE_ID]?.let { return it }
        var id = ""
        store.edit { p -> id = p[DEVICE_ID] ?: "lumenplay-${UUID.randomUUID()}".also { p[DEVICE_ID] = it } }
        return id
    }

    suspend fun savePlex(config: PlexConfig) {
        if (inMemory { it.copy(plex = config) }) return
        val enc = encrypt(config.token.trim())
        store.edit { p ->
            p[PLEX_URL] = config.baseUrl.trimUrl()
            p[PLEX_TOKEN] = enc
            p[PLEX_MACHINE_ID] = config.machineId
            p[PLEX_NAME] = config.serverName
            p[PLEX_USER_NAME] = config.user?.name.orEmpty()
            p[PLEX_USER_AVATAR] = config.user?.avatarUrl.orEmpty()
            p[PLEX_CAN_WRITE] = config.capabilities.canWrite
        }
    }

    suspend fun saveJellyfin(config: JellyfinConfig) {
        if (inMemory { it.copy(jellyfin = config) }) return
        val enc = encrypt(config.token.trim())
        store.edit { p ->
            p[JF_URL] = config.baseUrl.trimUrl()
            p[JF_TOKEN] = enc
            p[JF_USER_ID] = config.userId
            p[JF_USER_NAME] = config.userName
            p[JF_SERVER_ID] = config.serverId
            p[JF_SERVER_NAME] = config.serverName
            p[JF_AVATAR_TAG] = config.avatarTag.orEmpty()
        }
    }

    /** Update only the cached display user (e.g. after a background refresh). */
    suspend fun updatePlexUser(user: SignedInUser) {
        if (inMemory { s -> s.copy(plex = s.plex?.copy(user = user)) }) return
        store.edit { p ->
            p[PLEX_USER_NAME] = user.name
            p[PLEX_USER_AVATAR] = user.avatarUrl.orEmpty()
        }
    }

    suspend fun updateJellyfinUser(name: String, avatarTag: String?) {
        if (inMemory { s -> s.copy(jellyfin = s.jellyfin?.copy(userName = name, avatarTag = avatarTag)) }) return
        store.edit { p ->
            p[JF_USER_NAME] = name
            p[JF_AVATAR_TAG] = avatarTag.orEmpty()
        }
    }

    suspend fun clearPlex() {
        if (inMemory { it.copy(plex = null, hidden = emptySet()) }) return
        store.edit { p ->
            listOf(PLEX_URL, PLEX_TOKEN, PLEX_MACHINE_ID, PLEX_NAME, PLEX_USER_NAME, PLEX_USER_AVATAR).forEach { p.remove(it) }
            p.remove(PLEX_CAN_WRITE)
            // the server that remains must be visible (never "signed in to nothing shown")
            p.remove(PLEX_HIDDEN); p.remove(JF_HIDDEN)
        }
    }

    suspend fun clearJellyfin() {
        if (inMemory { it.copy(jellyfin = null, hidden = emptySet()) }) return
        store.edit { p ->
            listOf(JF_URL, JF_TOKEN, JF_USER_ID, JF_USER_NAME, JF_SERVER_ID, JF_SERVER_NAME, JF_AVATAR_TAG).forEach { p.remove(it) }
            p.remove(PLEX_HIDDEN); p.remove(JF_HIDDEN)
        }
    }

    private suspend fun encrypt(token: String) =
        kotlinx.coroutines.withContext(Dispatchers.IO) { SecretBox.encrypt(token) }

    private fun decode(p: Preferences): StoredServers {
        val plex = PlexConfig(
            baseUrl = p[PLEX_URL].orEmpty(),
            token = SecretBox.decrypt(p[PLEX_TOKEN].orEmpty()),
            machineId = p[PLEX_MACHINE_ID].orEmpty(),
            serverName = p[PLEX_NAME].orEmpty(),
            user = p[PLEX_USER_NAME]?.takeIf { it.isNotBlank() }?.let {
                SignedInUser(name = it, avatarUrl = p[PLEX_USER_AVATAR]?.takeIf { a -> a.isNotBlank() })
            },
            capabilities = ServerCapabilities(canWrite = p[PLEX_CAN_WRITE] ?: false),
        ).takeIf { it.ready() }
        val jellyfin = JellyfinConfig(
            baseUrl = p[JF_URL].orEmpty(),
            token = SecretBox.decrypt(p[JF_TOKEN].orEmpty()),
            userId = p[JF_USER_ID].orEmpty(),
            userName = p[JF_USER_NAME].orEmpty(),
            serverId = p[JF_SERVER_ID].orEmpty(),
            serverName = p[JF_SERVER_NAME].orEmpty(),
            avatarTag = p[JF_AVATAR_TAG]?.takeIf { it.isNotBlank() },
        ).takeIf { it.ready() }
        val hidden = buildSet {
            if (plex != null && p[PLEX_HIDDEN] == true) add(ServerKind.PLEX)
            if (jellyfin != null && p[JF_HIDDEN] == true) add(ServerKind.JELLYFIN)
        }
        return StoredServers(plex, jellyfin, hidden = hidden)
    }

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
    }
}

// Single DataStore instance per process (DataStore forbids two for the same file).
private val Context.serverDataStore by preferencesDataStore(name = "lumenplay_servers")
