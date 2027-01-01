package com.ribin.lumenplay.core.prefs

import com.ribin.lumenplay.core.kv.mutableKvOf
import com.ribin.lumenplay.core.kv.emptyKv
import com.ribin.lumenplay.core.kv.stringKey
import com.ribin.lumenplay.core.kv.booleanKey
import com.ribin.lumenplay.core.kv.intKey
import com.ribin.lumenplay.core.platform.DataStoreKeyValueStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SettingsPrefsTest {

    @get:Rule val tmp = TemporaryFolder()

    // ── Defaults ──────────────────────────────────────────────────────────────────────

    @Test fun emptyStoreDecodesToDefaults() {
        assertEquals(AppSettings.DEFAULT, SettingsCodec.decode(emptyKv()))
    }

    @Test fun everyPrefReadsItsDefaultFromAnEmptyStore() {
        Prefs.ALL.forEach { assertEquals(it.key, it.default, it.read(emptyKv())) }
    }

    @Test fun defaultsMatchOfficialClients() {
        val d = AppSettings.DEFAULT
        assertEquals(VideoQuality.ORIGINAL, d.playback.qualityLocal)
        assertEquals(VideoQuality.AUTO, d.playback.qualityRemote)
        assertTrue(d.playback.allowDirectPlay && d.playback.allowDirectStream && d.playback.allowTranscode)
        assertTrue(d.playback.autoPlayNext)
        assertEquals(3, d.playback.stillWatchingAfter)
        assertEquals(10, d.playback.seekBackSec)
        assertEquals(10, d.playback.seekForwardSec) // ours: one press = 10 s (the user asked; Jellyfin's clients use 30)
        assertEquals(SkipMode.BUTTON, d.playback.skipIntro)
        assertEquals(SubtitleMode.PREFERRED, d.subtitles.mode)
        assertEquals(BurnInPolicy.AUTO, d.subtitles.burnIn)
        assertEquals(PassthroughMode.AUTO, d.audio.passthrough)
        assertTrue(d.audio.passthroughAc3 && d.audio.passthroughEac3)
        assertFalse(d.audio.passthroughTrueHd)
        assertTrue(d.servers.reportProgress)
        assertEquals(ClockFormat.SYSTEM, d.display.clock)
        assertTrue(d.sound.navSound)
        assertEquals(365, d.home.nextUpMaxDays)
    }

    @Test fun lightweightModeIsOffByDefaultAndRoundTrips() {
        assertFalse(AppSettings.DEFAULT.display.lightweightMode)
        val p = mutableKvOf()
        Prefs.LIGHTWEIGHT.write(p, true)
        assertTrue(SettingsCodec.decode(p).display.lightweightMode)
        assertTrue(p.asMap().containsKey(booleanKey("display.lightweight")))
    }

    // ── Registry / catalogue integrity ────────────────────────────────────────────────

    @Test fun keysAreUnique() {
        val keys = Prefs.ALL.map { it.key }
        assertEquals(keys.size, keys.toSet().size)
    }

    @Test fun choiceIdsAreUniquePerEnum() {
        Prefs.ALL.filterIsInstance<ChoicePref<*>>().forEach { p ->
            val ids = p.values.map { it.id }
            assertEquals(p.key, ids.size, ids.toSet().size)
            assertTrue(p.key, p.default in p.values)
        }
    }

    @Test fun intDefaultsAreAllowedChoices() {
        Prefs.ALL.filterIsInstance<IntPref>().forEach { assertTrue(it.key, it.default in it.choices) }
    }

    @Test fun catalogueShowsEveryPrefExactlyOnce() {
        val shown = SettingsSection.entries.flatMap { SettingsCatalog.prefs(it) }
        assertEquals(shown.size, shown.toSet().size)
        assertEquals(Prefs.ALL.toSet(), shown.toSet())
    }

    @Test fun catalogueItemIdsAreUniquePerSection() {
        SettingsSection.entries.forEach { s ->
            val ids = SettingsCatalog.items(s).map { it.id }
            assertEquals(s.id, ids.size, ids.toSet().size)
        }
    }

    @Test fun oneSyncSwitchForEveryServer() {
        // Plex syncs too now: one switch, no locked "Plex: not yet" row
        assertTrue(SettingsCatalog.SERVERS.none { it is SettingItem.Locked })
        val sync = SettingsCatalog.SERVERS.filterIsInstance<SettingItem.Setting>().single { it.pref == Prefs.REPORT_PROGRESS }
        assertEquals("Sync progress & watched", sync.title)
        assertEquals("servers.jellyfin_report_progress", Prefs.REPORT_PROGRESS.key) // saved choices carry over
    }

    // ── Serialization ─────────────────────────────────────────────────────────────────

    @Test fun everyPrefRoundTripsANonDefaultValue() {
        Prefs.ALL.forEach { pref -> roundTrip(pref) }
    }

    private fun <T> roundTrip(pref: Pref<T>) {
        val value = nonDefault(pref)
        assertNotEquals(pref.key, pref.default, value)
        val p = mutableKvOf()
        pref.write(p, value)
        assertEquals(pref.key, value, pref.read(p))
        assertEquals(pref.key, value, pref.get(SettingsCodec.decode(p)))
        // Every other pref is untouched.
        Prefs.ALL.filter { it !== pref }.forEach { assertEquals(it.key, it.default, it.read(p)) }
        pref.remove(p)
        assertEquals(pref.key, pref.default, pref.read(p))
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> nonDefault(pref: Pref<T>): T = when (pref) {
        is BoolPref -> !pref.default
        is IntPref -> pref.choices.last { it != pref.default }
        is ChoicePref<*> -> pref.values.last { it != pref.default }
        is LanguagesPref -> listOf("ger", "eng")
        is ZonePref -> "Asia/Tokyo"
    } as T

    @Test fun choicesAreStoredByStableIdNotName() {
        val p = mutableKvOf()
        Prefs.QUALITY_LOCAL.write(p, VideoQuality.FHD_8)
        assertEquals("1080p-8", p[stringKey("playback.quality_local")])
    }

    @Test fun wholeSettingsEncodeDecodeRoundTrip() {
        val s = AppSettings(
            playback = PlaybackSettings(qualityRemote = VideoQuality.HD_4, seekBackSec = 15, skipCredits = SkipMode.AUTO),
            audio = AudioSettings(languages = listOf("mal", "eng"), channels = AudioChannels.STEREO, passthroughTrueHd = true),
            subtitles = SubtitleSettings(mode = SubtitleMode.ALWAYS, color = SubtitleColor.YELLOW, background = SubtitleBackground.DARK),
            display = DisplaySettings(lightweightMode = true, clock = ClockFormat.H24),
            sound = SoundSettings(navSound = false, volume = SoundVolume.HIGH),
            servers = ServerSettings(reportProgress = false, plexConnection = ConnectionPolicy.LOCAL_ONLY),
        )
        val p = mutableKvOf()
        SettingsCodec.encode(s, p)
        assertEquals(s, SettingsCodec.decode(p))
        // Defaults are not written (small file, defaults can evolve).
        assertFalse(p.asMap().containsKey(stringKey("playback.quality_local")))
    }

    @Test fun languagesNormaliseAndDropUnknown() {
        assertEquals("ger,eng,mal", LanguagesPref.encode(listOf("de", "en-US", "xx", "deu", "ml")))
        assertEquals(listOf("fre", "jpn"), LanguagesPref.decode("fra, jpn,,zzz,fr"))
        assertEquals("ger", Languages.normalize("de_DE"))
        assertTrue(Languages.matches("deu", listOf("ger")))
        assertEquals(listOf("eng"), Languages.effective(emptyList(), "en"))
        assertEquals(listOf("mal"), Languages.effective(listOf("mal"), "en"))
    }

    // ── Robustness / migration ────────────────────────────────────────────────────────

    @Test fun invalidStoredValuesFallBackSafely() {
        val p = mutableKvOf(
            stringKey("playback.quality_local") to "8k-500",   // unknown id (e.g. from a newer build)
            intKey("playback.seek_back") to 12,                 // not a choice → nearest (10 or 15)
            intKey("playback.seek_forward") to 9_999,           // → 90
            stringKey("display.ambient") to "yes",              // wrong type
        )
        val s = SettingsCodec.decode(p)
        assertEquals(VideoQuality.ORIGINAL, s.playback.qualityLocal)
        assertTrue(s.playback.seekBackSec == 10 || s.playback.seekBackSec == 15)
        assertEquals(90, s.playback.seekForwardSec)
        assertTrue(s.display.ambientBackground)
    }

    @Test fun migrationV2SubtitleModeKeepsWhatExistingUsersHad() {
        fun migrated(mode: String?, schema: Int?): Pair<String?, SubtitleMode> {
            val p = mutableKvOf()
            mode?.let { p[stringKey("subs.mode")] = it }
            schema?.let { p[SettingsCodec.SCHEMA_KEY] = it }
            if (SettingsCodec.needsMigration(p)) SettingsCodec.migrate(p)
            return p[stringKey("subs.mode")] to SettingsCodec.decode(p).subtitles.mode
        }
        // an old "Always" → Preferred language (what it did before v0.3.14), stored as absent
        assertEquals(null to SubtitleMode.PREFERRED, migrated("always", 1))
        // other choices and the never-changed default stay as they are
        assertEquals("smart" to SubtitleMode.SMART, migrated("smart", 1))
        assertEquals("off" to SubtitleMode.OFF, migrated("off", 1))
        assertEquals(null to SubtitleMode.PREFERRED, migrated(null, 1))
        // once only: "Always" picked after the migration stays
        assertEquals("always" to SubtitleMode.ALWAYS, migrated("always", 2))
        assertEquals(null to SubtitleMode.PREFERRED, migrated(null, null))
    }

    @Test fun migrationV0DropsInvalidKeepsValidAndStampsVersion() {
        val p = mutableKvOf(
            stringKey("playback.quality_local") to "nope",
            stringKey("display.ambient") to "yes",
            intKey("playback.seek_back") to 7,
            stringKey("subs.mode") to "always",
            booleanKey("display.lightweight") to true,
            stringKey("unrelated.future_key") to "kept",
        )
        assertTrue(SettingsCodec.needsMigration(p))
        SettingsCodec.migrate(p)
        val map = p.asMap()
        assertFalse(map.containsKey(stringKey("playback.quality_local")))
        assertFalse(map.containsKey(stringKey("display.ambient")))
        assertFalse(map.containsKey(intKey("playback.seek_back")))
        // v1 → v2: an old "Always" (= today's Preferred language, the default) → absent
        assertFalse(p.asMap().containsKey(stringKey("subs.mode")))
        assertEquals(true, p[booleanKey("display.lightweight")])
        assertEquals("kept", p[stringKey("unrelated.future_key")])
        assertEquals(SettingsCodec.SCHEMA_VERSION, p[SettingsCodec.SCHEMA_KEY])
        assertFalse(SettingsCodec.needsMigration(p))

        val once = p.asMap().toMap()
        SettingsCodec.migrate(p)
        assertEquals(once, p.asMap())
    }

    // ── Store (real DataStore on a temp file) ─────────────────────────────────────────

    @Test fun storeUpdatesOptimisticallyAndPersists() = runBlocking {
        val file = tmp.newFolder().resolve("settings.preferences_pb")
        val scope1 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val ds1 = PreferenceDataStoreFactory.create(
            migrations = listOf(DataStoreKeyValueStore.SETTINGS_MIGRATION), scope = scope1, produceFile = { file },
        )
        val store = SettingsStore(DataStoreKeyValueStore(ds1), scope1)
        withTimeout(5_000) { store.read() }
        assertEquals(AppSettings.DEFAULT, store.state.value)

        store.set(Prefs.LIGHTWEIGHT, true)
        assertTrue("state flips synchronously", store.state.value.display.lightweightMode)
        // Rapid toggling never ends on a stale value.
        repeat(201) { i -> store.set(Prefs.NAV_SOUND, i % 2 == 0) }
        store.set(Prefs.SEEK_BACK, 30)
        store.flush()
        assertTrue(store.state.value.sound.navSound)
        assertEquals(30, store.state.value.playback.seekBackSec)
        scope1.coroutineContext[kotlinx.coroutines.Job]!!.cancelAndJoin()

        val scope2 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val ds2 = PreferenceDataStoreFactory.create(
            migrations = listOf(DataStoreKeyValueStore.SETTINGS_MIGRATION), scope = scope2, produceFile = { file },
        )
        val reopened = SettingsStore(DataStoreKeyValueStore(ds2), scope2)
        val s = withTimeout(5_000) { reopened.read() }
        assertTrue(s.display.lightweightMode)
        assertTrue(s.sound.navSound)
        assertEquals(30, s.playback.seekBackSec)

        reopened.resetAll()
        assertEquals(AppSettings.DEFAULT, reopened.state.value)
        reopened.flush()
        assertEquals(AppSettings.DEFAULT, reopened.state.value)
        scope2.coroutineContext[kotlinx.coroutines.Job]!!.cancelAndJoin()
    }
}
