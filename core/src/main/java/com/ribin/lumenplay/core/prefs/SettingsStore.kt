package com.ribin.lumenplay.core.prefs

import android.content.Context
import androidx.datastore.core.DataMigration
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStore
import com.ribin.lumenplay.core.util.CoreLog
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.channels.Channel
import java.io.IOException

/**
 * The single settings store (one DataStore file, one key per setting — see [Prefs]).
 *
 * Built for a snappy UI on a 2 GB stick:
 * - **One hot [state]** shared by every screen: the snapshot is decoded once per change,
 *   never per collector. Section flows ([playback], [lightweight]…) are created once here,
 *   so composables can collect them without `remember`-ing anything.
 * - **Optimistic writes**: [set] updates [state] synchronously (the toggle flips on the same
 *   frame), then persists in the background. Writes go to disk in issue order; disk emissions are
 *   ignored while writes are pending, so rapid toggling never flickers back.
 *
 * Create ONE instance per process (the app graph owns it).
 */
class SettingsStore internal constructor(
    private val dataStore: DataStore<Preferences>,
    private val scope: CoroutineScope,
) {
    constructor(context: Context) : this(
        context.applicationContext.settingsDataStore,
        CoroutineScope(SupervisorJob() + Dispatchers.IO),
    )

    private val lock = Any()
    @Volatile private var pending = 0
    private var current: Preferences = emptyPreferences()
    private val loadedSignal = CompletableDeferred<Unit>()

    private val _state = MutableStateFlow(AppSettings.DEFAULT)

    /** Current settings. Holds defaults until the first disk read completes (see [isLoaded]). */
    val state: StateFlow<AppSettings> = _state.asStateFlow()

    private val _loaded = MutableStateFlow(false)
    /** True once the stored values have been read (first frames can wait on this to avoid a flash). */
    val isLoaded: StateFlow<Boolean> = _loaded.asStateFlow()

    init {
        scope.launch {
            dataStore.data
                .catch { e ->
                    if (e is IOException) {
                        CoreLog.w("SettingsStore", "settings read failed; using defaults", e)
                        emit(emptyPreferences())
                    } else throw e
                }
                .collect { p ->
                    synchronized(lock) {
                        if (pending == 0) {
                            current = p
                            _state.value = SettingsCodec.decode(p)
                        }
                    }
                    _loaded.value = true
                    loadedSignal.complete(Unit)
                }
        }
    }

    /** Suspends until the stored values are loaded, then returns them. */
    suspend fun read(): AppSettings {
        loadedSignal.await()
        return state.value
    }

    // ── Pre-built section flows (create once, collect anywhere) ───────────────────────────
    val playback: Flow<PlaybackSettings> = select { it.playback }
    val audio: Flow<AudioSettings> = select { it.audio }
    val subtitles: Flow<SubtitleSettings> = select { it.subtitles }
    val display: Flow<DisplaySettings> = select { it.display }
    val home: Flow<HomeSettings> = select { it.home }
    val sound: Flow<SoundSettings> = select { it.sound }
    val servers: Flow<ServerSettings> = select { it.servers }
    val lightweight: Flow<Boolean> = select { it.display.lightweightMode }

    /** A distinct slice of [state]. Call once and keep the result (don't call in composition). */
    fun <T> select(slice: (AppSettings) -> T): Flow<T> = state.map(slice).distinctUntilChanged()

    // ── Writes ────────────────────────────────────────────────────────────────────────────

    /** Set one preference: [state] updates immediately, disk write follows in the background. */
    fun <T> set(pref: Pref<T>, value: T) = mutate { pref.write(it, value) }

    /** Restore one preference to its default. */
    fun reset(pref: Pref<*>) = mutate { pref.remove(it) }

    /** Restore several preferences (e.g. a whole section) to defaults. */
    fun reset(prefs: Collection<Pref<*>>) = mutate { p -> prefs.forEach { it.remove(p) } }

    /** Restore every preference to its default (servers and Home rows are separate stores). */
    fun resetAll() = reset(Prefs.ALL)

    /** Suspends until every write issued so far is on disk (tests, before process death). */
    suspend fun flush() {
        while (synchronized(lock) { pending } > 0) delay(FLUSH_POLL_MS)
    }

    private fun mutate(change: (MutablePreferences) -> Unit) {
        synchronized(lock) {
            val next = current.toMutablePreferences().also(change)
            current = next
            _state.value = SettingsCodec.decode(next)
            pending++
            // Inside the lock: queue order == issue order (one writer drains it in order).
            writes.trySend(change)
        }
    }

    /** Unbounded FIFO of pending edits, drained by ONE coroutine so disk order == issue order. */
    private val writes = Channel<(MutablePreferences) -> Unit>(Channel.UNLIMITED)

    init {
        scope.launch {
            for (change in writes) {
                var saved: Preferences? = null
                try {
                    saved = dataStore.edit { change(it) }
                } catch (e: IOException) {
                    CoreLog.w("SettingsStore", "settings write failed", e)
                } finally {
                    synchronized(lock) {
                        pending--
                        // Last pending write: adopt what is really on disk (also merges values
                        // loaded while writes were in flight). Writes are in order, so this is
                        // the newest snapshot.
                        val disk = saved
                        if (pending == 0 && disk != null && disk != current) {
                            current = disk
                            _state.value = SettingsCodec.decode(disk)
                        }
                    }
                }
            }
        }
    }

    internal companion object {
        /** Schema migration, run by DataStore before the first read. */
        val MIGRATION = object : DataMigration<Preferences> {
            override suspend fun shouldMigrate(currentData: Preferences) = SettingsCodec.needsMigration(currentData)
            override suspend fun migrate(currentData: Preferences): Preferences =
                currentData.toMutablePreferences().also(SettingsCodec::migrate).toPreferences()
            override suspend fun cleanUp() = Unit
        }

        val CORRUPTION = ReplaceFileCorruptionHandler { emptyPreferences() }

        /** [flush] re-checks the pending-write count this often (writes take a few ms). */
        const val FLUSH_POLL_MS = 2L
    }
}

// Single DataStore instance per process (DataStore forbids two for the same file).
private val Context.settingsDataStore by preferencesDataStore(
    name = "lumenplay_settings",
    corruptionHandler = SettingsStore.CORRUPTION,
    produceMigrations = { listOf(SettingsStore.MIGRATION) },
)
