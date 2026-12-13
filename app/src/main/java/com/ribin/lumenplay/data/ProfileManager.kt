package com.ribin.lumenplay.data

import com.ribin.lumenplay.core.platform.AndroidStores
import android.content.Context
import android.util.Log
import com.ribin.lumenplay.BuildConfig
import com.ribin.lumenplay.core.net.CodeExpiredException
import com.ribin.lumenplay.core.jellyfin.JellyfinAuth
import com.ribin.lumenplay.core.model.Artwork
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.plex.PlexHome
import com.ribin.lumenplay.core.prefs.ProfileLaunch
import com.ribin.lumenplay.core.profiles.Profile
import com.ribin.lumenplay.core.profiles.ProfileBuilder
import com.ribin.lumenplay.core.profiles.ProfileUser
import com.ribin.lumenplay.core.store.JellyfinOverride
import com.ribin.lumenplay.core.store.PlexOverride
import com.ribin.lumenplay.core.store.ProfileOverlay
import com.ribin.lumenplay.core.store.ProfileSecrets
import com.ribin.lumenplay.core.store.StoredServers
import com.ribin.lumenplay.data.demo.DemoMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import com.ribin.lumenplay.core.net.runSuspendCatching

/** What picking a profile needs next. */
sealed interface SelectResult {
    data object Done : SelectResult
    /** A PIN-protected Plex Home user: ask for the PIN, then [ProfileManager.select] again with it. */
    data object NeedPin : SelectResult
    data object WrongPin : SelectResult
    /** The profile's Jellyfin user isn't signed in on this device yet: run Quick Connect for it. */
    data object NeedQuickConnect : SelectResult
    data class Failed(val message: String) : SelectResult
}

/**
 * "Who's watching?": the profiles across the configured servers (Plex Home users + Jellyfin
 * users, see core ProfileBuilder), which one is active, and switching. A non-owner profile
 * replaces the stored sign-ins in memory (ServerStore overlay) and gets its own Home rows and
 * resume memory ([AppGraph.profileId] scopes them).
 *
 * Network: GETs to plex.tv (Home users) and Jellyfin (/Users/Public) to list profiles. The
 * only POST is plex.tv's Home-user switch, made only from [select] (the user picked a
 * profile). Nothing is ever written to the media servers.
 */
class ProfileManager(context: Context, private val graph: AppGraph, private val scope: CoroutineScope) {
    private val store = AndroidStores.profiles(context)
    private val lock = Mutex()

    private val _profiles = MutableStateFlow<List<Profile>>(emptyList())
    val profiles: StateFlow<List<Profile>> = _profiles.asStateFlow()

    /** Loaded from disk (the root waits for this before showing Home or the picker). */
    private val _ready = MutableStateFlow(false)
    val ready: StateFlow<Boolean> = _ready.asStateFlow()

    /** The picker is on screen. */
    private val _pickerOpen = MutableStateFlow(false)
    val pickerOpen: StateFlow<Boolean> = _pickerOpen.asStateFlow()

    /** Launch picker: Home isn't shown (nor loaded) until someone is picked. */
    private val _launchGate = MutableStateFlow(false)
    val launchGate: StateFlow<Boolean> = _launchGate.asStateFlow()

    /** Debug builds only: fixture profiles to see the picker on a one-user setup (no network, no switching). */
    @Volatile var demo = false
        private set

    val active: Profile? get() = _profiles.value.firstOrNull { it.id == graph.profileId.value }

    /** The profile being picked (between NeedPin / NeedQuickConnect and Done). */
    private var pending: Pair<Profile, PlexOverride?>? = null

    // ---------------------------------------------------------------- startup

    /** Restore the last profile (or gate Home behind the picker), then refresh the list. */
    suspend fun start(mode: ProfileLaunch) = lock.withLock {
        if (_ready.value) return@withLock
        if (demo || DemoMode.active) { _ready.value = true; return@withLock }
        _profiles.value = store.cachedProfiles()
        val last = store.activeId()
        if (ProfileBuilder.pickerNeeded(_profiles.value)) {
            val restored = mode == ProfileLaunch.REMEMBER && restoreSilently(last)
            if (!restored) { _launchGate.value = true; _pickerOpen.value = true }
        }
        _ready.value = true
        scope.launch { refresh() }
    }

    /** Re-apply [id] without asking anything (stored tokens, no PIN). */
    private suspend fun restoreSilently(id: String): Boolean {
        val p = _profiles.value.firstOrNull { it.id == id } ?: return false
        if (p.isOwner) return true
        if (p.needsPin) return false
        val owner = graph.serverStore.readOwner()
        val sec = store.secrets(p.id) ?: return false
        val pu = p.plex
        val ju = p.jellyfin
        val plex = if (pu != null && owner.plex != null) {
            val server = sec.plexServerToken ?: return false
            PlexOverride(server, sec.plexAccountToken ?: server, pu.display)
        } else null
        val jf = if (ju != null && owner.jellyfin != null) {
            if (sec.jellyfinUserId != ju.id) return false
            JellyfinOverride(sec.jellyfinToken ?: return false, ju.id, ju.name, ju.avatar?.tag)
        } else null
        apply(p, plex, jf, persist = false)
        return true
    }

    /** Fetch Plex Home users + Jellyfin public users and rebuild the list (keeps the cache on failure). */
    suspend fun refresh() {
        if (demo || DemoMode.active) return
        val owner = graph.serverStore.readOwner()
        if (owner.isEmpty) { _profiles.value = emptyList(); return }
        val built = runSuspendCatching { build(owner) }.getOrNull() ?: return
        _profiles.value = built
        store.saveProfiles(built)
        if (BuildConfig.DEV_LOGS) Log.i(TAG, "profiles: ${built.size} (${built.map { it.kinds }})")
        // the active profile disappeared (user removed from the Home / server): back to the owner
        if (built.none { it.id == graph.profileId.value }) apply(built.first(), null, null, persist = true)
    }

    private suspend fun build(owner: StoredServers): List<Profile>? = coroutineScope {
        val home = PlexHome(graph.identity())
        val plex = owner.plex
        val jf = owner.jellyfin
        val plexUsers = async { plex?.let { withTimeoutOrNull(10_000) { home.users(it.token).getOrNull() } } }
        val plexMe = async { plex?.let { withTimeoutOrNull(10_000) { home.myUuid(it.token).getOrNull() } } }
        val jfUsers = async { jf?.let { withTimeoutOrNull(10_000) { graph.jellyfinClient().publicUsers(it.baseUrl).getOrNull() } } }
        val users = plexUsers.await()
        // plex.tv unreachable: don't replace a good cached list with a guess
        if (plex != null && users == null && _profiles.value.isNotEmpty()) return@coroutineScope null
        val me = plexMe.await()
        val ownerPlex = plex?.let {
            ProfileUser(ServerKind.PLEX, me ?: "me", it.user?.name ?: it.serverName.ifBlank { "Plex" }, avatarUrl = it.user?.avatarUrl)
        }
        val ownerJf = jf?.let {
            ProfileUser(ServerKind.JELLYFIN, it.userId, it.userName, avatar = it.avatarTag?.let { t -> Artwork("/Users/${it.userId}/Images/Primary", t) })
        }
        ProfileBuilder.build(ownerPlex, users?.first.orEmpty(), ownerJf, jfUsers.await().orEmpty(), users?.second.orEmpty())
    }

    // ---------------------------------------------------------------- picker

    fun openPicker() {
        if (!ProfileBuilder.pickerNeeded(_profiles.value)) return
        _pickerOpen.value = true
        scope.launch { refresh() }
    }

    /** Back on the picker: at launch, carry on as the last profile (the owner's sign-ins are what's active). */
    fun closePicker() {
        pending = null
        _pickerOpen.value = false
        _launchGate.value = false
    }

    /**
     * The user picked [p] (with [pin] after [SelectResult.NeedPin]). Only here does LumenPlay
     * call plex.tv's Home-user switch.
     */
    suspend fun select(p: Profile, pin: String? = null): SelectResult = lock.withLock {
        if (p.isOwner) { apply(p, null, null, persist = true); return@withLock done() }
        if (demo) return@withLock demoSelect(p, pin)
        val owner = graph.serverStore.readOwner()
        val sec = store.secrets(p.id)
        val pu = p.plex
        val ju = p.jellyfin
        val ownerPlex = owner.plex
        val ownerJf = owner.jellyfin
        var plex: PlexOverride? = null
        if (pu != null && ownerPlex != null) {
            val cached = sec?.plexServerToken?.takeIf { !p.needsPin }
            if (cached != null) {
                plex = PlexOverride(cached, sec.plexAccountToken ?: cached, pu.display)
            } else {
                if (p.needsPin && pin.isNullOrEmpty()) return@withLock SelectResult.NeedPin
                val home = PlexHome(graph.identity())
                when (val r = home.switchTo(ownerPlex.token, pu.id, pin)) {
                    PlexHome.Switch.WrongPin -> return@withLock SelectResult.WrongPin
                    is PlexHome.Switch.Failed -> return@withLock SelectResult.Failed("Couldn't switch to ${p.name} on Plex.")
                    is PlexHome.Switch.Ok -> {
                        val serverToken = home.serverToken(r.userToken, ownerPlex.machineId).getOrDefault(r.userToken)
                        plex = PlexOverride(serverToken, r.userToken, pu.display)
                        // a PIN-protected user's token is never kept (the PIN is asked every time)
                        if (!p.needsPin) store.saveSecrets(p.id, (sec ?: ProfileSecrets()).copy(plexServerToken = serverToken, plexAccountToken = r.userToken))
                    }
                }
            }
        }
        if (ju != null && ownerJf != null) {
            val token = sec?.jellyfinToken?.takeIf { sec.jellyfinUserId == ju.id }
            val valid = token != null && withTimeoutOrNull(8_000) {
                graph.jellyfinClient().me(ownerJf.toSession().copy(token = token, userId = ju.id)).isSuccess
            } == true
            if (!valid || token == null) { pending = p to plex; return@withLock SelectResult.NeedQuickConnect }
            apply(p, plex, JellyfinOverride(token, ju.id, ju.name, ju.avatar?.tag), persist = true)
            return@withLock done()
        }
        apply(p, plex, null, persist = true)
        done()
    }

    /** Quick Connect code for the pending profile's Jellyfin user. */
    suspend fun quickConnectCode(): Result<JellyfinAuth.QuickConnect> {
        if (demo) return Result.success(JellyfinAuth.QuickConnect("demo", "482913"))
        val base = graph.serverStore.readOwner().jellyfin?.baseUrl ?: return Result.failure(IllegalStateException("No Jellyfin server"))
        return JellyfinAuth(graph.identity()).initiate(base)
    }

    /** Wait for the code to be approved — by the pending profile's own Jellyfin user. */
    suspend fun awaitQuickConnect(qc: JellyfinAuth.QuickConnect): SelectResult {
        val (p, plex) = pending ?: return SelectResult.Failed("Pick the profile again.")
        val want = p.jellyfin ?: return SelectResult.Failed("Pick the profile again.")
        if (demo) { delay(Long.MAX_VALUE); return SelectResult.Done }
        val base = graph.serverStore.readOwner().jellyfin?.baseUrl ?: return SelectResult.Failed("No Jellyfin server.")
        val s = JellyfinAuth(graph.identity()).poll(base, qc.secret, timeoutMs = 5 * 60_000L).getOrElse {
            return SelectResult.Failed(if (it is CodeExpiredException) "The code expired. Try again." else "Jellyfin didn't answer. Try again.")
        }
        if (s.userId != want.id) {
            return SelectResult.Failed("That code was approved by ${s.userName}. Approve it signed in as ${want.name}.")
        }
        return lock.withLock {
            val sec = store.secrets(p.id) ?: ProfileSecrets()
            store.saveSecrets(p.id, sec.copy(jellyfinToken = s.token, jellyfinUserId = s.userId))
            apply(p, plex, JellyfinOverride(s.token, s.userId, s.userName.ifBlank { want.name }, want.avatar?.tag), persist = true)
            done()
        }
    }

    /** Use the pending profile without its Jellyfin user (Jellyfin is hidden for it this time). */
    suspend fun skipJellyfin(): SelectResult = lock.withLock {
        val (p, plex) = pending ?: return@withLock SelectResult.Failed("Pick the profile again.")
        if (demo || p.plex == null) { pending = null; return@withLock SelectResult.Failed("${p.name} has no other server to use.") }
        apply(p, plex, null, persist = true)
        done()
    }

    private fun done(): SelectResult {
        pending = null
        _pickerOpen.value = false
        _launchGate.value = false
        return SelectResult.Done
    }

    /** Make [p] active: its sign-ins replace the owner's; its Home rows + resume memory load. */
    private suspend fun apply(p: Profile, plex: PlexOverride?, jf: JellyfinOverride?, persist: Boolean) {
        val overlay = if (p.isOwner) null else ProfileOverlay(
            profileId = p.id,
            plex = plex,
            hidePlex = plex == null,
            jellyfin = jf,
            hideJellyfin = jf == null,
        )
        graph.serverStore.setOverlay(overlay)
        graph.resume.switchTo(p.id)
        graph.profileId.value = p.id
        if (persist && !demo) store.setActive(p.id)
        if (BuildConfig.DEV_LOGS) Log.i(TAG, "active profile ${p.id} plex=${plex != null} jellyfin=${jf != null}")
    }

    // ---------------------------------------------------------------- debug demo

    /**
     * DEBUG builds: show fixture profiles (the real owner + three made-up people) so the
     * picker, PIN pad and Quick Connect screens can be checked on a one-user setup. Nothing is
     * sent anywhere; picking a made-up profile never switches anything.
     */
    fun startDemo() {
        if (!BuildConfig.DEBUG && !BuildConfig.DEV_LOGS) return
        demo = true
        scope.launch { showDemo() }
    }

    private suspend fun showDemo() {
        val s = graph.serverStore.readOwner()
        val owner = Profile(
            Profile.OWNER, s.plex?.user?.name ?: s.jellyfin?.userName ?: "You",
            plex = s.plex?.let { ProfileUser(ServerKind.PLEX, "me", it.user?.name ?: "You", avatarUrl = it.user?.avatarUrl) },
            jellyfin = s.jellyfin?.let { ProfileUser(ServerKind.JELLYFIN, it.userId, it.userName) },
        )
        _profiles.value = listOf(
            owner,
            Profile("p:demo-kids", "Kids", plex = ProfileUser(ServerKind.PLEX, "demo-kids", "Kids", needsPin = true)),
            Profile("p:demo-sam", "Sam", plex = ProfileUser(ServerKind.PLEX, "demo-sam", "Sam"), jellyfin = ProfileUser(ServerKind.JELLYFIN, "demo-sam-jf", "Sam")),
            Profile("j:demo-anna", "Anna", jellyfin = ProfileUser(ServerKind.JELLYFIN, "demo-anna", "Anna")),
        )
        _pickerOpen.value = true
    }

    private fun demoSelect(p: Profile, pin: String?): SelectResult = when {
        p.needsPin && pin.isNullOrEmpty() -> SelectResult.NeedPin
        p.needsPin && pin != DEMO_PIN -> SelectResult.WrongPin
        p.jellyfin != null -> { pending = p to null; SelectResult.NeedQuickConnect }
        else -> done() // made-up profile: nothing to switch to
    }

    private companion object {
        const val TAG = "LumenProfiles"
        const val DEMO_PIN = "1234"
    }
}
