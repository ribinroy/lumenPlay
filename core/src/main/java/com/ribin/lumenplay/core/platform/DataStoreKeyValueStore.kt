package com.ribin.lumenplay.core.platform

import androidx.datastore.core.DataMigration
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.ribin.lumenplay.core.kv.KeyValueStore
import com.ribin.lumenplay.core.kv.KvKey
import com.ribin.lumenplay.core.kv.KvSnapshot
import com.ribin.lumenplay.core.kv.MutableKvSnapshot
import com.ribin.lumenplay.core.kv.mutableKvOf
import com.ribin.lumenplay.core.prefs.SettingsCodec
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** :core's [KeyValueStore] on an AndroidX DataStore<Preferences> (the on-disk format is unchanged). */
class DataStoreKeyValueStore(private val dataStore: DataStore<Preferences>) : KeyValueStore {
    override val data: Flow<KvSnapshot> = dataStore.data.map { it.toKv() }

    override suspend fun edit(transform: suspend (MutableKvSnapshot) -> Unit): KvSnapshot =
        dataStore.edit { p ->
            val kv = p.toKv().toMutable()
            transform(kv)
            p.replaceWith(kv)
        }.toKv()

    companion object {
        /** The settings file's schema migration ([SettingsCodec.migrate]), run by DataStore before the first read. */
        val SETTINGS_MIGRATION: DataMigration<Preferences> = object : DataMigration<Preferences> {
            override suspend fun shouldMigrate(currentData: Preferences) = SettingsCodec.needsMigration(currentData.toKv())
            override suspend fun migrate(currentData: Preferences): Preferences {
                val kv = currentData.toKv().toMutable().also(SettingsCodec::migrate)
                return currentData.toMutablePreferences().also { it.replaceWith(kv) }.toPreferences()
            }
            override suspend fun cleanUp() = Unit
        }

        /** A corrupt settings file starts over from defaults. */
        val SETTINGS_CORRUPTION = ReplaceFileCorruptionHandler { emptyPreferences() }
    }
}

/** A DataStore snapshot as :core's neutral one. */
fun Preferences.toKv(): KvSnapshot =
    mutableKvOf(*asMap().map { (k, v) -> KvKey<Any>(k.name) to v }.toTypedArray()).toSnapshot()

/** Make this DataStore edit hold exactly [kv]'s values (keys typed by each value's type). */
@Suppress("UNCHECKED_CAST")
private fun MutablePreferences.replaceWith(kv: KvSnapshot) {
    clear()
    kv.asMap().forEach { (k, v) ->
        when (v) {
            is Boolean -> this[booleanPreferencesKey(k.name)] = v
            is Int -> this[intPreferencesKey(k.name)] = v
            is Long -> this[longPreferencesKey(k.name)] = v
            is Float -> this[floatPreferencesKey(k.name)] = v
            is Double -> this[doublePreferencesKey(k.name)] = v
            is String -> this[stringPreferencesKey(k.name)] = v
            is Set<*> -> this[stringSetPreferencesKey(k.name)] = v as Set<String>
            else -> error("unsupported value type for ${k.name}: ${v::class}")
        }
    }
}
