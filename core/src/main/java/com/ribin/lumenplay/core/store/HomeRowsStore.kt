package com.ribin.lumenplay.core.store

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.ribin.lumenplay.core.library.HomeRowsConfig
import com.ribin.lumenplay.core.library.RowSetting
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * Which Home rows appear and in what order. The Home screen only reads this; Settings
 * edits it via [save] / [setEnabled] / [move]. Rows not stored yet get their defaults
 * (see [HomeRowsConfig.resolve]).
 */
class HomeRowsStore(context: Context) {
    private val appContext = context.applicationContext

    val config: Flow<HomeRowsConfig> = appContext.homeRowsDataStore.data
        .map { HomeRowsConfig.decode(it[ROWS]) }
        .distinctUntilChanged()

    suspend fun read(): HomeRowsConfig = config.first()

    /** Replace the whole ordered list (e.g. after a reorder in Settings). */
    suspend fun save(rows: List<RowSetting>) {
        appContext.homeRowsDataStore.edit { it[ROWS] = HomeRowsConfig(rows.distinctBy { r -> r.key }).encode() }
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
        appContext.homeRowsDataStore.edit { it.remove(ROWS) }
    }

    private companion object {
        val ROWS = stringPreferencesKey("home_rows")
    }
}

private val Context.homeRowsDataStore by preferencesDataStore(name = "lumenplay_home_rows")
