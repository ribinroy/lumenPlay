package com.ribin.lumenplay.core.kids

import com.ribin.lumenplay.core.store.KidsConfig
import com.ribin.lumenplay.core.store.KidsState
import com.ribin.lumenplay.core.store.KidsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** What a PIN try came to. */
sealed interface PinResult {
    data object Ok : PinResult
    /** Wrong; the next try is taken after [waitMs] (0 = at once). */
    data class Wrong(val waitMs: Long) : PinResult
    /** Not even looked at: still waiting for [waitMs]. */
    data class Wait(val waitMs: Long) : PinResult
}

/**
 * The Kids profile for one install: its setup, whether it is who's watching, the PIN with its
 * waits, and the [KidsGate] everything filters by. Switching the sign-ins is the app's
 * (ProfileManager); this only decides and remembers.
 */
class KidsManager(@Volatile private var store: KidsStore, private val clock: () -> Long = System::currentTimeMillis) {
    private val lock = Mutex()

    /** null = not read from disk yet: nothing may be shown until it is ([awaitGate]). */
    private val _state = MutableStateFlow<KidsState?>(null)
    val state: StateFlow<KidsState?> = _state.asStateFlow()

    @Volatile private var gate: KidsGate? = null

    /**
     * Whether there is Live TV at all: a channel changes programme while it plays and guides often
     * have no ratings, so Kids has none; nor before the setup is read.
     */
    private val _liveTv = MutableStateFlow(false)
    val liveTv: StateFlow<Boolean> = _liveTv.asStateFlow()

    /** Whether there is music at all: songs carry no rating to go by, so Kids has none; nor before the setup is read. */
    private val _music = MutableStateFlow(false)
    val music: StateFlow<Boolean> = _music.asStateFlow()

    /** The PIN was given for Settings; [lockSettings] takes it back (left Settings, app in the background). */
    private val _settingsOpen = MutableStateFlow(false)
    val settingsOpen: StateFlow<Boolean> = _settingsOpen.asStateFlow()

    /** Changes when the filter changed while Kids is on: the screens built with the old one are replaced. */
    private val _epoch = MutableStateFlow(0)
    val epoch: StateFlow<Int> = _epoch.asStateFlow()
    private var filterChanged = false

    val config: KidsConfig? get() = _state.value?.config
    val active: Boolean get() = _state.value?.active == true

    /** Kids is on, or it isn't known yet: for what must not exist in Kids at all (Watch together). */
    val activeOrUnknown: Boolean get() = _state.value?.active != false

    suspend fun load() = lock.withLock { if (_state.value == null) publish(store.read()) }

    /** Demo / tests: [store] instead of the disk. */
    suspend fun use(store: KidsStore) = lock.withLock { this.store = store; publish(store.read()) }

    private fun publish(s: KidsState) {
        val filter = s.config?.filter?.takeIf { s.active }
        gate = if (filter == null) null else gate?.takeIf { it.filter == filter } ?: KidsGate(filter)
        _liveTv.value = !s.active
        _music.value = !s.active
        _state.value = s
    }

    /** The filter to apply, once the setup is known; null = Kids is off. */
    suspend fun awaitGate(): KidsGate? { state.filterNotNull().first(); return gate }

    /** Without waiting: until the setup is known, the strictest. */
    fun gateNow(): KidsGate? = if (_state.value == null) KidsGate(KidsFilter.STRICTEST) else gate

    // ---- setup (Settings → Kids; the app asks for the PIN first, see [check]) ----

    suspend fun setUp(filter: KidsFilter, pin: String, baseId: String) = lock.withLock {
        require(KidsPin.valid(pin))
        val c = KidsConfig(filter, withContext(Dispatchers.Default) { KidsPin.hash(pin) }, baseId)
        store.saveTries(KidsTries())
        store.save(c)
        publish(KidsState(c, active))
        _settingsOpen.value = true
    }

    suspend fun setFilter(filter: KidsFilter) = lock.withLock {
        val c = config?.takeIf { !it.broken } ?: return@withLock
        if (c.filter == filter) return@withLock
        val next = c.copy(filter = filter)
        store.save(next)
        if (active) filterChanged = true
        publish(KidsState(next, active))
    }

    suspend fun changePin(pin: String) = lock.withLock {
        require(KidsPin.valid(pin))
        val c = config?.takeIf { !it.broken } ?: return@withLock
        val next = c.copy(pin = withContext(Dispatchers.Default) { KidsPin.hash(pin) })
        store.save(next)
        publish(KidsState(next, active))
    }

    /** Turned off, or removed by signing out of every server ("Forgot PIN?"). */
    suspend fun remove() = lock.withLock {
        store.clear()
        filterChanged = false
        publish(KidsState())
        _settingsOpen.value = false
    }

    /** Kids starts / stops being who's watching. Written first: a restart never comes back unfiltered. */
    suspend fun setActive(on: Boolean) = lock.withLock {
        if (config == null || active == on) return@withLock
        store.setActive(on)
        publish(KidsState(config, on))
        _settingsOpen.value = false
    }

    // ---- the PIN ----

    /** How long the PIN pad stays shut. */
    suspend fun waitMs(): Long = store.tries().remainingMs(clock())

    suspend fun check(pin: String): PinResult = lock.withLock {
        val before = store.tries()
        before.remainingMs(clock()).let { if (it > 0) return@withLock PinResult.Wait(it) }
        // counted before it is checked: closing the app mid-check doesn't give the try back
        val tried = before.tried(clock())
        store.saveTries(tried)
        val ok = withContext(Dispatchers.Default) { KidsPin.verify(pin, config?.pin) }
        if (!ok) return@withLock PinResult.Wrong(tried.remainingMs(clock()))
        store.saveTries(KidsTries())
        PinResult.Ok
    }

    fun openSettings() { _settingsOpen.value = true }

    fun lockSettings() {
        _settingsOpen.value = false
        if (filterChanged) { filterChanged = false; _epoch.value++ }
    }
}
