package com.ribin.lumenplay.link

import com.ribin.lumenplay.core.platform.AndroidStores
import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.util.Log
import com.ribin.lumenplay.data.BuildConfig
import com.ribin.lumenplay.data.AppHost
import com.ribin.lumenplay.core.link.LinkCodec
import com.ribin.lumenplay.core.link.LinkContract
import com.ribin.lumenplay.core.link.LinkTrust
import com.ribin.lumenplay.core.link.toLinkedServers
import com.ribin.lumenplay.core.store.ServerStore
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.first
import com.ribin.lumenplay.core.ArtworkUrls
import com.ribin.lumenplay.core.library.HomeRowsConfig
import com.ribin.lumenplay.core.library.HomeSnapshot
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.link.HomeLink
import com.ribin.lumenplay.core.resume.HomeView
import java.security.MessageDigest

/**
 * Read-only "easy link" for LumenTV: returns the configured Plex / Jellyfin servers
 * (including their access tokens) so the launcher doesn't need a second sign-in.
 *
 * Only [ContentProvider.call] with [LinkContract.METHOD_GET_SERVERS] is answered, and only
 * when the calling UID is exactly LumenTV signed with a pinned certificate ([LinkTrust]).
 * The two apps use different signing keys, so a signature-level permission can't do this.
 * Nothing can be written through it; the payload is never logged.
 */
class ServerLinkProvider : ContentProvider() {

    private val store: ServerStore? by lazy { context?.let { AndroidStores.servers(it.applicationContext) } }

    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        if (method != LinkContract.METHOD_GET_SERVERS && method != LinkContract.METHOD_SERVER_KEYS &&
            method != HomeLink.METHOD_GET_HOME
        ) return null
        val uid = Binder.getCallingUid()
        if (!callerIsTrusted(uid)) {
            if (BuildConfig.DEV_LOGS) Log.w(TAG, "refused server link for uid $uid")
            throw SecurityException("Not allowed")
        }
        if (method == HomeLink.METHOD_GET_HOME) return home(extras)
        // Our own store, not the app graph: a provider call can arrive while
        // Application.onCreate (which builds the graph) is still running on the main thread.
        val store = store ?: return null
        // Binder thread, never the main thread: a short blocking read is fine here.
        // Server keys = the servers shown in LumenPlay (a hidden one's titles open in its own
        // app); the sign-in export below includes hidden servers — hiding is about display.
        if (method == LinkContract.METHOD_SERVER_KEYS) {
            val keys = runBlocking { store.read() }.sessions
                .map { "${it.server.kind.name.lowercase()}:${it.server.id}" }
            return Bundle().apply { putStringArrayList(LinkContract.KEY_SERVER_KEYS, ArrayList(keys)) }
        }
        val payload = runBlocking { store.readSignedInOwner().toLinkedServers(store.deviceId()) }
        return Bundle().apply {
            putInt(LinkContract.KEY_VERSION, LinkContract.VERSION)
            putString(LinkContract.KEY_PAYLOAD, LinkCodec.encode(payload))
        }
    }

    /**
     * LumenTV's Home: our Continue Watching + Recently Added, composed exactly like our own
     * Home. Saved Home (disk cache, as fresh as our last load) when it is at most
     * [HomeLink.EXTRA_MAX_AGE_MS] old; otherwise just those two rows live (not cached — the
     * cache holds the whole Home). Binder thread: blocking is fine; bounded by [HOME_TIMEOUT_MS].
     */
    private fun home(extras: Bundle?): Bundle? {
        val app = context?.applicationContext as? AppHost ?: return null
        val maxAge = extras?.getLong(HomeLink.EXTRA_MAX_AGE_MS, HomeLink.DEFAULT_MAX_AGE_MS) ?: HomeLink.DEFAULT_MAX_AGE_MS
        val json = runBlocking {
            withTimeoutOrNull(HOME_TIMEOUT_MS) {
                val graph = app.graphReady.await()
                val servers = graph.serverStore.servers.first()
                if (servers.isEmpty) return@withTimeoutOrNull HomeLink.encode(HomeSnapshot(emptyList())) { _, _, _, _ -> null }
                val tag = servers.homeCacheTag
                val now = System.currentTimeMillis()
                val configured = servers.sessions.map { it.server }
                val cached = graph.homeCache.read(tag)?.takeIf { now - it.loadedAtMs in 0..maxAge }
                val raw: HomeSnapshot
                val config: HomeRowsConfig
                val missing: List<Server>
                if (cached != null) {
                    raw = cached; config = graph.homeRowsStore.config.first()
                    missing = HomeLink.missingServers(configured, configured, cached)
                } else {
                    // offline-marked servers are left out of the load (AppGraph.sources): they count as missing
                    val sources = graph.sources(servers)
                    raw = graph.homeRepository.load(sources, HomeLink.LIVE_CONFIG); config = HomeLink.LIVE_CONFIG
                    missing = HomeLink.missingServers(configured, sources.map { it.server }, raw)
                    // nothing could load: "couldn't load" (null, as on a timeout), never an empty Home,
                    // which LumenTV would show as "nothing to watch" (and save over its cards)
                    if (missing.size == configured.size) return@withTimeoutOrNull null
                }
                graph.resume.awaitLoaded()
                val settings = graph.settingsStore.read()
                if (settings.home.watchedAnywhere) graph.watchedLookup.use(tag)
                val snap = HomeView.compose(
                    raw, graph.resume.book.value, config, settings.home.watchedAnywhere,
                    graph.watchedLookup.found.value, servers.sessions.map { it.server },
                ).let { graph.kids.awaitGate()?.home(it) ?: it } // Kids: LumenTV gets no card Kids wouldn't show
                val sessions = servers.sessions.associateBy { it.server.kind to it.server.id }
                HomeLink.encode(snap, missing) { item, art, w, h ->
                    sessions[item.server.kind to item.server.id]?.let { ArtworkUrls.request(it, art, w, h)?.url }
                }
            }
        } ?: return null
        return Bundle().apply {
            putInt(LinkContract.KEY_VERSION, HomeLink.VERSION)
            putString(HomeLink.KEY_PAYLOAD, json)
        }
    }

    private fun callerIsTrusted(uid: Int): Boolean {
        val pm = context?.packageManager ?: return false
        val packages = pm.getPackagesForUid(uid)?.toList().orEmpty()
        val certs = if (packages.size == 1) signerDigests(pm, packages[0]) else emptyList()
        return LinkTrust.isTrusted(packages, certs, LinkContract.LUMENTV_PACKAGE, LinkContract.LUMENTV_CERT_SHA256)
    }

    // --- read-only, cursor API unused ------------------------------------------------
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException()
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()

    companion object {
        private const val TAG = "ServerLink"
        private const val HOME_TIMEOUT_MS = 25_000L

        /** SHA-256 (hex) of each current signer of [pkg]; empty if unknown. */
        fun signerDigests(pm: PackageManager, pkg: String): List<String> = runCatching {
            val info = pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES)
            val signing = info.signingInfo ?: return emptyList()
            // the APK's current signer(s); every one of them must be pinned
            signing.apkContentsSigners.orEmpty().map { sig ->
                MessageDigest.getInstance("SHA-256").digest(sig.toByteArray()).joinToString("") { "%02x".format(it) }
            }
        }.getOrDefault(emptyList())
    }
}
