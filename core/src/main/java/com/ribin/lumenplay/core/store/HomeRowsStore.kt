package com.ribin.lumenplay.core.store

import com.ribin.lumenplay.core.kv.KeyValueStore
import com.ribin.lumenplay.core.kv.stringKey
import com.ribin.lumenplay.core.library.HomeRowsConfig
import com.ribin.lumenplay.core.library.RowSetting
import com.ribin.lumenplay.core.profiles.Profile
import com.ribin.lumenplay.core.profiles.ProfileScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * Which Home rows appear and in what order. The Home screen only reads this; Settings
 * edits it via [save] / [setEnabled] / [move]. Rows not stored yet get their defaults
 * (see [HomeRowsConfig.resolve]).
 *
 * Per profile: each "Who's watching?" profile ([profile] = the active one) keeps its own
 * rows; a profile that never edited them starts from the owner's.
 */
class HomeRowsStore(
    private val store: KeyValueStore,
    private val profile: StateFlow<String> = MutableStateFlow(Profile.OWNER),
) {
    /** In-memory rows replacing the stored ones (debug demo mode); never persisted. */
    private val memory = MutableStateFlow<HomeRowsConfig?>(null)

    val config: Flow<HomeRowsConfig> = combine(store.data, profile, memory) { p, id, mem ->
        mem ?: HomeRowsConfig.decode(p[key(id)] ?: p[ROWS])
    }.distinctUntilChanged()

    /** Debug demo mode: use [rows] until the process ends; edits stay in memory. */
    fun useInMemory(rows: HomeRowsConfig) { memory.value = rows }

    private fun key(id: String) = stringKey(ProfileScope.key("home_rows", id))

    suspend fun read(): HomeRowsConfig = config.first()

    /** Replace the whole ordered list (e.g. after a reorder in Settings). */
    suspend fun save(rows: List<RowSetting>) {
        if (memory.value != null) { memory.value = HomeRowsConfig(rows.distinctBy { r -> r.key }); return }
        val k = key(profile.value)
        store.edit { it[k] = HomeRowsConfig(rows.distinctBy { r -> r.key }).encode() }
    }

    suspend fun setEnabled(resolved: List<RowSetting>, key: String, enabled: Boolean) =
        save(resolved.map { if (it.key == key) it.copy(enabled = enabled) else it })

    /** Move [key] one slot up (delta = -1) or down (+1) within [resolved]. */
    suspend fun move(resolved: List<RowSetting>, key: String, delta: Int) {
        val i = resolved.indexOfFirst { it.key == key }
        val j = i + delta
        if (i < 0 || j !in resolved.indices) return
        val list = resolved.toMutableList()
        list[i] = list[j].also { list[j] = list[i] }
        save(list)
    }

    suspend fun reset() {
        if (memory.value != null) { memory.value = HomeRowsConfig(); return }
        val k = key(profile.value)
        store.edit { it.remove(k) }
    }

    private companion object {
        val ROWS = stringKey("home_rows")
    }
}
