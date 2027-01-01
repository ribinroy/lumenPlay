package com.ribin.lumenplay.core.platform

import android.content.Context
import androidx.datastore.preferences.preferencesDataStore
import com.ribin.lumenplay.core.prefs.SettingsStore
import com.ribin.lumenplay.core.profiles.Profile
import com.ribin.lumenplay.core.requests.RequestStore
import com.ribin.lumenplay.core.store.HomeRowsStore
import com.ribin.lumenplay.core.store.KidsStore
import com.ribin.lumenplay.core.store.ProfileStore
import com.ribin.lumenplay.core.store.RecentServersStore
import com.ribin.lumenplay.core.store.ServerStore
import com.ribin.lumenplay.core.store.ShowLanguageStore
import com.ribin.lumenplay.core.store.SubtitleChoiceStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The Android side of :core's stores: each on its own DataStore file (names unchanged — they are
 * the on-disk format) and, for secrets, the Keystore-backed [SecretBox].
 */
object AndroidStores {
    fun settings(context: Context) = SettingsStore(DataStoreKeyValueStore(context.applicationContext.settingsDataStore))

    fun servers(context: Context) = ServerStore(DataStoreKeyValueStore(context.applicationContext.serverDataStore), SecretBox)

    fun profiles(context: Context) = ProfileStore(DataStoreKeyValueStore(context.applicationContext.profileDataStore), SecretBox)

    /** The Kids profile's setup (the profiles' file). */
    fun kids(context: Context) = KidsStore(DataStoreKeyValueStore(context.applicationContext.profileDataStore), SecretBox)

    fun homeRows(context: Context, profile: StateFlow<String> = MutableStateFlow(Profile.OWNER)) =
        HomeRowsStore(DataStoreKeyValueStore(context.applicationContext.homeRowsDataStore), profile)

    fun subtitleChoices(context: Context) = SubtitleChoiceStore(DataStoreKeyValueStore(context.applicationContext.subtitleDataStore))

    fun showLanguages(context: Context, profile: StateFlow<String> = MutableStateFlow(Profile.OWNER)) =
        ShowLanguageStore(DataStoreKeyValueStore(context.applicationContext.subtitleDataStore), profile)

    fun requests(context: Context, profile: StateFlow<String> = MutableStateFlow(Profile.OWNER), owner: (String) -> String = { it }) =
        RequestStore(DataStoreKeyValueStore(context.applicationContext.requestsDataStore), SecretBox, profile, owner)

    fun recentServers(context: Context) = RecentServersStore(DataStoreKeyValueStore(context.applicationContext.recentServersDataStore))
}

// One DataStore instance per file and process (DataStore forbids two for the same file).
private val Context.settingsDataStore by preferencesDataStore(
    name = "lumenplay_settings",
    corruptionHandler = DataStoreKeyValueStore.SETTINGS_CORRUPTION,
    produceMigrations = { listOf(DataStoreKeyValueStore.SETTINGS_MIGRATION) },
)
private val Context.serverDataStore by preferencesDataStore(name = "lumenplay_servers")
private val Context.profileDataStore by preferencesDataStore(name = "lumenplay_profiles")
private val Context.homeRowsDataStore by preferencesDataStore(name = "lumenplay_home_rows")
private val Context.subtitleDataStore by preferencesDataStore(name = "lumenplay_subtitles")
private val Context.recentServersDataStore by preferencesDataStore(name = "lumenplay_recent_servers")
private val Context.requestsDataStore by preferencesDataStore(name = "lumenplay_requests")
