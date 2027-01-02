package com.ribin.lumenplay.core.spec

import com.ribin.lumenplay.core.model.Page
import com.ribin.lumenplay.core.library.LetterJump
import com.ribin.lumenplay.core.library.LibraryPager
import com.ribin.lumenplay.core.library.WatchFilter
import com.ribin.lumenplay.core.library.LibraryFilters
import com.ribin.lumenplay.core.cast.CastInput
import com.ribin.lumenplay.core.cast.CastPlan
import com.ribin.lumenplay.core.cast.CastSubtitleKind
import com.ribin.lumenplay.core.delete.DeleteAccess
import com.ribin.lumenplay.core.delete.DeleteCopy
import com.ribin.lumenplay.core.delete.DeleteEdit
import com.ribin.lumenplay.core.delete.DeletePlanner
import com.ribin.lumenplay.core.delete.DeleteReason
import com.ribin.lumenplay.core.delete.DeleteResult
import com.ribin.lumenplay.core.delete.DeleteStep
import com.ribin.lumenplay.core.identify.JellyfinMatchParser
import com.ribin.lumenplay.core.identify.MatchAction
import com.ribin.lumenplay.core.identify.MatchCandidate
import com.ribin.lumenplay.core.identify.MatchPlanner
import com.ribin.lumenplay.core.identify.MatchQueryParser
import com.ribin.lumenplay.core.identify.PlanStep
import com.ribin.lumenplay.core.identify.PlexMatchParser
import com.ribin.lumenplay.core.identify.ServerResult
import com.ribin.lumenplay.core.favorites.FavoritesBook
import com.ribin.lumenplay.core.favorites.FavoritesPlan
import com.ribin.lumenplay.core.jellyfin.JellyfinParser
import com.ribin.lumenplay.core.profiles.ProfileBuilder
import com.ribin.lumenplay.core.profiles.ProfileScope
import com.ribin.lumenplay.core.profiles.ProfileUser
import com.ribin.lumenplay.core.jellyfin.QuickConnectApproval
import com.ribin.lumenplay.core.store.RecentServer
import com.ribin.lumenplay.core.store.RecentServers
import com.ribin.lumenplay.core.library.HomeLoadWindow
import com.ribin.lumenplay.core.library.CardStyle
import com.ribin.lumenplay.core.library.ContinueRow
import com.ribin.lumenplay.core.library.HomeRow
import com.ribin.lumenplay.core.library.HomeRowKeys
import com.ribin.lumenplay.core.library.HomeRowsBuilder
import com.ribin.lumenplay.core.library.EpisodeCell
import com.ribin.lumenplay.core.library.Extra
import com.ribin.lumenplay.core.library.ExtraKind
import com.ribin.lumenplay.core.library.Extras
import com.ribin.lumenplay.core.library.MergedTitle
import com.ribin.lumenplay.core.library.MissingEpisode
import com.ribin.lumenplay.core.library.MissingEpisodes
import com.ribin.lumenplay.core.library.MissingEpisodesLoader
import com.ribin.lumenplay.core.library.ServerAuthState
import com.ribin.lumenplay.core.library.ServerHealth
import com.ribin.lumenplay.core.library.ServerMarks
import com.ribin.lumenplay.core.library.SeasonTabs
import com.ribin.lumenplay.core.library.ScreensaverDeck
import com.ribin.lumenplay.core.library.ScreensaverPlaylist
import com.ribin.lumenplay.core.library.SimilarTitles
import com.ribin.lumenplay.core.library.TitleIdentity
import com.ribin.lumenplay.core.library.TitleLogo
import com.ribin.lumenplay.core.library.TitleMeta
import com.ribin.lumenplay.core.model.Artwork
import com.ribin.lumenplay.core.model.ExternalIds
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.MediaVersion
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.net.isPrivateHost
import com.ribin.lumenplay.core.subtitles.ServerSubtitlesParser
import com.ribin.lumenplay.core.subtitles.SearchLanguages
import com.ribin.lumenplay.core.subtitles.SubtitleSearch
import com.ribin.lumenplay.core.subtitles.SubtitleSearchText
import com.ribin.lumenplay.core.playback.LanguagePick
import com.ribin.lumenplay.core.playback.ShowLanguage
import com.ribin.lumenplay.core.playback.AudioTrack
import com.ribin.lumenplay.core.playback.EpisodeShelf
import com.ribin.lumenplay.core.playback.ProgressSync
import com.ribin.lumenplay.core.playback.ReportEvent
import com.ribin.lumenplay.core.playback.ResumePolicy
import com.ribin.lumenplay.core.playback.SeekRamp
import com.ribin.lumenplay.core.playback.SleepOption
import com.ribin.lumenplay.core.playback.SleepTimer
import com.ribin.lumenplay.core.playback.StillWatching
import com.ribin.lumenplay.core.update.UpdateNotice
import com.ribin.lumenplay.core.playback.StartDecision
import com.ribin.lumenplay.core.playback.SavedSubtitle
import com.ribin.lumenplay.core.playback.SubtitleChoice
import com.ribin.lumenplay.core.playback.SubtitleChoiceBook
import com.ribin.lumenplay.core.playback.SubtitleOffset
import com.ribin.lumenplay.core.playback.SubtitleTiming
import com.ribin.lumenplay.core.playback.TimingHold
import com.ribin.lumenplay.core.playback.SubtitleTrack
import com.ribin.lumenplay.core.playback.Marker
import com.ribin.lumenplay.core.playback.MarkerKind
import com.ribin.lumenplay.core.playback.PlaybackSpeed
import com.ribin.lumenplay.core.playback.PlayerQuality
import com.ribin.lumenplay.core.prefs.VideoQuality
import com.ribin.lumenplay.core.playback.SkipPlanner
import com.ribin.lumenplay.core.playback.SkipPrompt
import com.ribin.lumenplay.core.playback.UpNextPolicy
import com.ribin.lumenplay.core.playback.SeekGlide
import com.ribin.lumenplay.core.playback.TapSeek
import com.ribin.lumenplay.core.playback.TapStreak
import com.ribin.lumenplay.core.playback.ThemeController
import com.ribin.lumenplay.core.playback.ThemeOutput
import com.ribin.lumenplay.core.playback.ThemeSongs
import com.ribin.lumenplay.core.playback.TrackPicker
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import com.ribin.lumenplay.core.playback.PlayableFiles
import com.ribin.lumenplay.core.prefs.PreferredSource
import com.ribin.lumenplay.core.playback.VersionRanking
import com.ribin.lumenplay.core.plex.PlexParser
import com.ribin.lumenplay.core.prefs.AudioSettings
import com.ribin.lumenplay.core.prefs.ResumeMode
import com.ribin.lumenplay.core.prefs.SubtitleMode
import com.ribin.lumenplay.core.prefs.SubtitleSettings
import com.ribin.lumenplay.core.resume.ResumeBook
import com.ribin.lumenplay.core.time.TimeZones
import com.ribin.lumenplay.core.weather.Place
import com.ribin.lumenplay.core.weather.WeatherNow
import com.ribin.lumenplay.core.weather.WeatherLocationCopy
import com.ribin.lumenplay.core.weather.WeatherParser
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.double
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random
import java.io.File
import java.time.Instant

/**
 * The behaviour contract shared with the web app: every `spec/cases/<topic>.json` replayed
 * against :core (the reference). The web app's vitest (`tv/web/test/sharedSpec.test.ts`) replays
 * the same files against its port, so a case added here binds both apps. A failing case here
 * means the case is wrong (Android is the reference) — fix the JSON, then the web app.
 */
class SharedSpecCasesTest {

    @Test fun everyTopicHasARunner() {
        val files = casesDir().listFiles { f -> f.name.endsWith(".json") }!!.map { it.name.removeSuffix(".json") }.sorted()
        assertEquals(TOPICS.sorted(), files)
    }

    private fun ((String) -> Unit).check(name: String, expected: Any?, got: Any?) { if (expected != got) this("$name: expected $expected, got $got") }

    @Test fun libraryFilters() = topic("library-filters") { c, fail ->
        fun filters(o: JsonObject) = LibraryFilters(
            WatchFilter.entries.firstOrNull { it.id == o.s("watch") }, o.bool("uhd"), o.bool("hdr"), o.l("decade")?.toInt(), o.l("year")?.toInt(), o.l("maxAge")?.toInt(),
        )
        fun copy(o: JsonObject) = item(JsonObject(mapOf("ref" to JsonPrimitive("x"), "server" to JsonPrimitive("plex:p"), "title" to JsonPrimitive("T")) + o))
            .copy(contentRating = o.s("rating"), started = o.bool("started"))
        fun map(o: JsonObject) = o.mapValues { it.value.jsonPrimitive.content }
        c.list("matches").forEach { k -> fail.check("matches/${k.s("name")}", k.bool("matches"), filters(k.o("filters")).matches(copy(k.o("item")))) }
        c.list("merged").forEach { k ->
            val f = filters(k.o("filters"))
            val streams = k.a("streams").mapIndexed { i, s ->
                val all = s.jsonArray.map { copy(it.jsonObject) }.filter { f.matches(it) }
                LibraryPager.Stream("s$i") { start, size -> Result.success(Page(all.drop(start).take(size), start, all.size)) }
            }
            val pager = LibraryPager(streams, { _, _ -> 0 }, watched = { k.list("watched").map(::copy) })
            kotlinx.coroutines.runBlocking { fail.check("merged/${k.s("name")}", k.a("expect").map { g -> g.jsonArray.map { it.jsonPrimitive.content } }, pager.loadMore().map { t -> t.versions.map { it.id } }) }
        }
        c.list("params").forEachIndexed { i, k ->
            val f = filters(k.o("filters"))
            fail.check("params/$i plex", map(k.o("plex")), f.plexParams(k.bool("shows")))
            fail.check("params/$i jellyfin", map(k.o("jellyfin")), f.jellyfinParams(k.bool("shows"), emby = false))
            fail.check("params/$i emby", map(k.o("emby")), f.jellyfinParams(k.bool("shows"), emby = true))
        }
        c.list("ratings").forEachIndexed { i, k -> fail.check("ratings/$i", k.strings("expect"), LibraryFilters(maxAge = k.l("maxAge")!!.toInt()).ratings(k.strings("labels"))) }
        c.list("notes").forEachIndexed { i, k -> fail.check("notes/$i", k.s("expect"), LibraryFilters.note(filters(k.o("filters")), k.bool("shows"), k.strings("servers").map { ServerKind.valueOf(it.uppercase()) })) }
        c.list("texts").forEachIndexed { i, k ->
            val f = filters(k.o("filters"))
            fail.check("texts/$i chip", k.s("chip"), LibraryFilters.chipValue(f))
            fail.check("texts/$i label", k.s("label"), LibraryFilters.countLabel(k.l("count")!!.toInt(), k.bool("exhausted"), k.s("noun")!!, k.s("genre"), f, k.s("letter")))
            fail.check("texts/$i empty", k.s("empty"), LibraryFilters.emptyText(k.s("noun")!!, k.s("genre"), f, k.s("letter")))
        }
        c.list("picks").forEach { k -> fail.check("picks/${k.s("name")}", filters(k.o("expect")), LibraryFilters.pick(filters(k.o("from")), k.s("id")!!)) }
        c.list("sections").forEachIndexed { i, k ->
            val s = LibraryFilters.sections(filters(k.o("filters")), k.l("thisYear")!!.toInt())
            fail.check("sections/$i", k.strings("titles"), s.map { it.title })
            fail.check("sections/$i year", k.strings("year"), s[2].options.map { it.label })
            if ("years" in k) fail.check("sections/$i years", k.strings("years"), s[3].options.map { it.label })
        }
        c.list("letters").forEach { k ->
            val n = k.l("generate")?.toInt()
            val titles = if (n == null) k.strings("titles") else List(n) { "${'A' + it * 26 / n}$it" }
            val all = titles.mapIndexed { i, t -> item(JsonObject(mapOf("ref" to JsonPrimitive("$i"), "server" to JsonPrimitive("plex:p"), "title" to JsonPrimitive(t)))) }
            val calls = java.util.concurrent.atomic.AtomicInteger()
            val at = kotlinx.coroutines.runBlocking { LetterJump.start(k.s("letter")!!) { start, size -> calls.incrementAndGet(); Page(all.drop(start).take(size), start, all.size) } }
            fail.check("letters/${k.s("name")}", k.l("start")!!.toInt(), at)
            assertTrue("letters/${k.s("name")}: ${calls.get()} requests", calls.get() < 20)
        }
    }

    @Test fun screensaver() = topic("screensaver") { c, fail ->
        fun backdropped(o: JsonObject) = item(o).copy(backdrop = if (o["art"]?.jsonPrimitive?.booleanOrNull == false) null else Artwork("/b/${o.s("ref")}"))
        c.list("deck").forEach { k ->
            val numbers = k.a("random").map { it.jsonPrimitive.double }
            var n = 0
            val deck = ScreensaverDeck { numbers[n++ % numbers.size] }
            k.list("steps").forEachIndexed { i, s ->
                val at = "deck/${k.s("name")}, step ${i + 1}"
                when {
                    "libraries" in s -> deck.libraries(s.strings("libraries"))
                    "add" in s -> s.list("items").map(::backdropped).let { deck.add(s.s("add")!!, it, s.l("scanned")?.toInt() ?: it.size, s.l("total")?.toInt() ?: it.size) }
                    "failed" in s -> deck.failed(s.s("failed")!!)
                    "refresh" in s -> deck.refresh()
                    "shown" in s -> deck.noteShown(ScreensaverPlaylist.slideOf(MergedTitle(backdropped(s.o("shown"))))!!)
                    "needs" in s -> check(fail, at, s["needs"], JsonArray(deck.needs().map(::JsonPrimitive)))
                    else -> check(fail, at, s["next"], JsonPrimitive(deck.next()?.item?.id))
                }
            }
        }
        c.list("draws").forEach { k ->
            val totals = k.o("libraries").mapValues { it.value.jsonObject.l("total")!!.toInt() }
            val overlap = k.bool("overlap")
            fun ref(key: String, n: Int) = if (overlap) "${(k.o("libraries").o(key).l("from")?.toInt() ?: 0) + n}" else "$key-$n"
            val slides = k.l("slides")!!.toInt()
            val random = Random(7)
            val deck = ScreensaverDeck { random.nextDouble() }
            deck.libraries(totals.keys)
            val last = HashMap<String, Int>()
            val counts = HashMap<String, Int>()
            var minGap = Int.MAX_VALUE
            repeat(slides) { i ->
                deck.needs().forEach { key ->
                    val total = totals.getValue(key)
                    val batch = (0 until total).shuffled(random).take(ScreensaverDeck.BATCH).map { n ->
                        val r = ref(key, n)
                        MediaItem(
                            SERVERS.getValue(if (key == totals.keys.first()) "plex:p" else "jellyfin:j"), r, MediaType.MOVIE, "T $r", year = 2000,
                            ids = ExternalIds(imdb = if (overlap) "tt$r" else null), backdrop = Artwork("/b"),
                        )
                    }
                    deck.add(key, batch, batch.size, total)
                }
                val id = deck.next()!!.item.id
                last.put(id, i)?.let { minGap = minOf(minGap, i - it - 1) }
                counts.merge(id, 1, Int::plus)
            }
            val titles = totals.flatMap { (key, total) -> List(total) { ref(key, it) } }.toSet().size
            totals.forEach { (key, total) ->
                val share = (List(total) { counts.getOrDefault(ref(key, it), 0) }.sum().toDouble() / total) / (slides.toDouble() / titles)
                if (abs(share - 1) >= k.getValue("tolerance").jsonPrimitive.double) fail("draws/${k.s("name")}: $key gets $share of an equal share")
            }
            if (minGap < k.l("minGap")!!) fail("draws/${k.s("name")}: a title again after $minGap others")
            if (last.size != titles) fail("draws/${k.s("name")}: ${last.size} of $titles titles came up")
        }
    }

    @Test fun titleIdentity() = topic("title-identity") { c, fail ->
        c.list("same").forEach { k ->
            val a = item(k.o("a")); val b = item(k.o("b"))
            val want = k.bool("expect")
            val ab = TitleIdentity.same(a, b); val ba = TitleIdentity.same(b, a)
            if (ab != want || ba != want) fail("same/${k.s("name")}: expected $want, got $ab / $ba (reversed)")
        }
        c.list("group").forEach { k ->
            check(fail, "group/${k.s("name")}", k["expect"], groups(HomeRowsBuilder.merge(items(k.a("items")))))
        }
        fun bothWays(section: String, f: (MediaItem, MediaItem) -> Boolean) = c.list(section).forEach { k ->
            val a = item(k.o("a")); val b = item(k.o("b"))
            val want = k.bool("expect")
            val ab = f(a, b); val ba = f(b, a)
            if (ab != want || ba != want) fail("$section/${k.s("name")}: expected $want, got $ab / $ba (reversed)")
        }
        bothWays("idsMatch", TitleIdentity::idsMatch)
        bothWays("sameWithinServer", TitleIdentity::sameWithinServer)
        bothWays("sameOnServer", TitleIdentity::sameOnServer)
        c.list("sameName").forEach { k ->
            val want = k.bool("expect")
            val ab = TitleIdentity.sameName(k.s("a"), k.s("b")); val ba = TitleIdentity.sameName(k.s("b"), k.s("a"))
            if (ab != want || ba != want) fail("sameName/${k.s("name")}: expected $want, got $ab / $ba (reversed)")
        }
        c.list("nameKey").forEach { k -> check(fail, "nameKey/${k.s("input")}", k["expect"], JsonPrimitive(TitleIdentity.nameKey(k.s("input")))) }
        c.list("collectionNameKey").forEach { k ->
            check(fail, "collectionNameKey/${k.s("input")}", k["expect"], JsonPrimitive(TitleIdentity.collectionNameKey(k.s("input")!!)))
        }
        fun refs(list: List<MediaItem>) = JsonArray(list.map { JsonPrimitive(it.id) })
        c.list("sameShows").forEach { k ->
            val series = (k["series"] as? JsonObject)?.let { item(it) }
            check(fail, "sameShows/${k.s("name")}", k["expect"], refs(TitleIdentity.sameShows(items(k.a("candidates")), series)))
        }
        c.list("sameEpisodes").forEach { k ->
            check(fail, "sameEpisodes/${k.s("name")}", k["expect"], refs(TitleIdentity.sameEpisodes(items(k.a("found")), item(k.o("episode")))))
        }
    }

    @Test fun titleNormalisation() = topic("title-normalisation") { c, fail ->
        c.list("normalize").forEach { k ->
            val input = k.s("input")
            check(fail, "normalize/$input", k["expect"], JsonPrimitive(TitleIdentity.normalize(input)))
        }
        c.list("titleYearKey").forEach { k ->
            val i = item(k.o("item"))
            check(fail, "titleYearKey/${i.title}", k["expect"], JsonPrimitive(TitleIdentity.titleYearKey(i)))
        }
        c.list("upNext").forEach { k -> upNext(k, fail) }
    }

    @Test fun providerIds() = topic("provider-ids") { c, fail ->
        c.list("of").forEach { k ->
            val i = k.o("input")
            check(fail, "of/${k.s("name")}", k["expect"], ids(ExternalIds.of(i.s("imdb"), i.s("tmdb"), i.s("tvdb"))))
        }
        c.list("plexGuids").forEach { k ->
            check(fail, "plexGuids/${k.s("name")}", k["expect"], ids(PlexParser.parseGuids(k.a("input").map { it.jsonPrimitive.content })))
        }
        c.list("jellyfin").forEach { k ->
            val o = JsonObject(mapOf("ProviderIds" to k.o("input")))
            check(fail, "jellyfin/${k.s("name")}", k["expect"], ids(JellyfinParser.externalIds(o)))
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun themeMusic() = topic("theme-music") { c, fail ->
        val k = c.o("constants")
        fun konst(name: String, v: Number) { if (kotlin.math.abs((k[name]?.jsonPrimitive?.content?.toDouble() ?: Double.NaN) - v.toDouble()) > 1e-6) fail("constants/$name: expected ${k[name]}, got $v") }
        konst("TARGET_VOLUME", ThemeController.TARGET_VOLUME); konst("HOME_VOLUME", ThemeController.HOME_VOLUME); konst("SETTLE_MS", ThemeController.SETTLE_MS)
        konst("HOME_DWELL_MS", ThemeController.HOME_DWELL_MS); konst("FADE_IN_MS", ThemeController.FADE_IN_MS)
        konst("FADE_OUT_MS", ThemeController.FADE_OUT_MS); konst("FADE_PLAYBACK_MS", ThemeController.FADE_PLAYBACK_MS)
        konst("END_FADE_MS", ThemeController.END_FADE_MS); konst("END_POLL_MS", ThemeController.END_POLL_MS)
        konst("LEAVE_GRACE_MS", ThemeController.LEAVE_GRACE_MS); konst("STEP_MS", ThemeController.STEP_MS)
        konst("CACHE_SIZE", ThemeController.CACHE_SIZE)
        c.list("key").forEach { e ->
            val i = item(e.o("item"))
            val got = ThemeSongs.key(i).replaceFirst(i.server.kind.name, i.server.kind.name.lowercase())
            check(fail, "key/${e.s("name")}", e["expect"], JsonPrimitive(got))
        }
        c.list("plexThemePath").forEach { e -> check(fail, "plexThemePath/${e.s("name")}", e["expect"], ThemeSongs.plexThemePath(e["input"].toString())?.let { JsonPrimitive(it) } ?: JsonNull) }
        c.list("jellyfinSongId").forEach { e -> check(fail, "jellyfinSongId/${e.s("name")}", e["expect"], ThemeSongs.jellyfinSongId(e["input"].toString())?.let { JsonPrimitive(it) } ?: JsonNull) }
        c.list("scenarios").forEach { sc -> runTest { themeScenario(sc, fail) } }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun TestScope.themeScenario(sc: JsonObject, fail: (String) -> Unit) {
        val name = "scenarios/${sc.s("name")}"
        val items = sc.o("items").mapValues { (_, v) -> item(JsonObject(v.jsonObject + ("server" to JsonPrimitive("plex:p")))) }
        val themes = sc.o("themes")
        val started = mutableListOf<String>()
        var playing = false
        var lookups = 0
        val lengthMs = sc.l("lengthMs")
        var startedAt = 0L
        val out = object : ThemeOutput {
            override var volume = 0f
            override val remainingMs: Long? get() = lengthMs?.let { (it - (testScheduler.currentTime - startedAt)).coerceAtLeast(0) }
            override suspend fun start(item: MediaItem, url: String): Boolean { started += url; playing = true; volume = 0f; startedAt = testScheduler.currentTime; return true }
            override fun release() { playing = false }
        }
        val ctl = ThemeController(backgroundScope, { i -> lookups++; themes.s(i.id) }, out)
        sc.list("steps").forEachIndexed { n, st ->
            st.s("want")?.let { ctl.want(items.getValue(it), st.l("delayMs") ?: ThemeController.SETTLE_MS, st.d("volume")?.toFloat() ?: ThemeController.TARGET_VOLUME) }
            st.s("leave")?.let { ctl.leave(items.getValue(it)) }
            if (st.containsKey("stopForPlayback")) ctl.stopForPlayback(st.bool("stopForPlayback"))
            if (st.bool("unblock")) ctl.unblock()
            st.l("wait")?.let { advanceTimeBy(it); runCurrent() }
            (st["expect"] as? JsonObject)?.let { e ->
                val at = "$name step $n"
                (e["started"] as? JsonArray)?.let { want -> if (want.map { it.jsonPrimitive.content } != started) fail("$at: started $want, got $started") }
                (e["playing"] as? JsonPrimitive)?.booleanOrNull?.let { if (it != playing) fail("$at: playing $it, got $playing") }
                e.l("lookups")?.let { if (it.toInt() != lookups) fail("$at: lookups $it, got $lookups") }
                if (playing) {
                    val v = out.volume.toDouble()
                    e.d("volume")?.let { if (kotlin.math.abs(it - v) > 1e-3) fail("$at: volume $it, got $v") }
                    e.d("volumeBelow")?.let { if (v >= it) fail("$at: volume below $it, got $v") }
                    e.d("volumeAbove")?.let { if (v <= it) fail("$at: volume above $it, got $v") }
                }
            }
        }
    }

    private fun JsonObject.d(k: String) = (this[k] as? JsonPrimitive)?.content?.toDoubleOrNull()

    @Test fun weather() = topic("weather") { c, fail ->
        fun place(p: Place?): JsonElement = p?.let {
            buildJsonObject {
                put("lat", it.lat); put("lon", it.lon)
                put("city", it.city); put("country", it.country); put("countryCode", it.countryCode)
            }
        } ?: JsonNull
        fun now(w: WeatherNow?): JsonElement = w?.let {
            buildJsonObject { put("sky", it.sky.name.lowercase()); put("temp", it.temp); put("isDay", it.isDay); put("condition", it.condition) }
        } ?: JsonNull
        // numbers compare by value (52.52 vs 52.52), not by their JSON spelling
        fun same(a: JsonElement?, b: JsonElement): Boolean = when {
            a is JsonObject && b is JsonObject -> a.keys == b.keys && a.keys.all { same(a[it], b.getValue(it)) }
            a is JsonArray && b is JsonArray -> a.size == b.size && a.indices.all { same(a[it], b[it]) }
            a is JsonPrimitive && b is JsonPrimitive && !a.isString && !b.isString && a.doubleOrNull != null && b.doubleOrNull != null -> a.double == b.double
            else -> (a ?: JsonNull) == b
        }
        fun check(name: String, expected: JsonElement?, got: JsonElement) { if (!same(expected, got)) fail("$name: expected $expected, got $got") }
        c.list("location").forEach { k ->
            val input = k["input"].toString()
            val got = when (k.s("provider")) { "ipapi" -> WeatherParser.location(input); "ipwho" -> WeatherParser.ipwho(input); else -> WeatherParser.geojs(input) }
            check("location/${k.s("name")}", k["expect"], place(got))
        }
        c.list("places").forEach { k -> check("places/${k.s("name")}", k["expect"], JsonArray(WeatherParser.places(k["input"].toString()).map(::place))) }
        c.list("current").forEach { k ->
            val input = k["input"].toString()
            val f = k.bool("fahrenheit")
            val got = when (k.s("provider")) { "open-meteo" -> WeatherParser.current(input, f); "met-no" -> WeatherParser.metNo(input, f); else -> WeatherParser.wttr(input, f) }
            check("current/${k.s("name")}", k["expect"], now(got))
        }
        c.a("metNoCode").forEach { e -> val (sym, code) = e.jsonArray; check("metNoCode/$sym", code, JsonPrimitive(WeatherParser.metNoCode(sym.jsonPrimitive.content))) }
        c.a("wttrCode").forEach { e -> val (wwo, code) = e.jsonArray; check("wttrCode/$wwo", code, JsonPrimitive(WeatherParser.wttrCode(wwo.jsonPrimitive.int))) }
        // Settings → Weather location (WeatherLocationCopy)
        val ui = c.o("locationUi")
        fun placeOf(e: JsonElement?): Place? = (e as? JsonObject)?.let { Place(it.d("lat")!!, it.d("lon")!!, it.s("city"), it.s("country"), it.s("countryCode")) }
        val t = ui.o("texts")
        val texts = mapOf(
            "title" to WeatherLocationCopy.TITLE, "summary" to WeatherLocationCopy.SUMMARY, "sheetSubtitle" to WeatherLocationCopy.SHEET_SUBTITLE,
            "automatic" to WeatherLocationCopy.AUTOMATIC, "automaticSub" to WeatherLocationCopy.AUTOMATIC_SUB,
            "searchLabel" to WeatherLocationCopy.SEARCH_LABEL, "placeholder" to WeatherLocationCopy.PLACEHOLDER,
            "typeMore" to WeatherLocationCopy.TYPE_MORE, "searching" to WeatherLocationCopy.SEARCHING, "noResults" to WeatherLocationCopy.NO_RESULTS,
        )
        texts.forEach { (k, v) -> check("locationUi/texts/$k", t[k], JsonPrimitive(v)) }
        check("locationUi/texts/minChars", t["minChars"], JsonPrimitive(WeatherLocationCopy.MIN_CHARS))
        check("locationUi/texts/debounceMs", t["debounceMs"], JsonPrimitive(WeatherLocationCopy.DEBOUNCE_MS))
        ui.list("value").forEach { k -> check("locationUi/value/${k.s("name")}", k["expect"], JsonPrimitive(WeatherLocationCopy.value(placeOf(k["saved"])))) }
        ui.list("status").forEach { k ->
            val n = (k["results"] as? JsonPrimitive)?.intOrNull
            check("locationUi/status/${k.s("name")}", k["expect"], JsonPrimitive(WeatherLocationCopy.status(k.s("query")!!, n)))
        }
        ui.list("row").forEach { k ->
            val (title, sub) = WeatherLocationCopy.row(placeOf(k["place"])!!)
            check("locationUi/row/${k.s("name")}", k["expect"], JsonArray(listOf(JsonPrimitive(title), JsonPrimitive(sub))))
        }
        ui.list("same").forEach { k -> check("locationUi/same/${k.s("name")}", k["expect"], JsonPrimitive(WeatherLocationCopy.same(placeOf(k["a"]), placeOf(k["b"])))) }
    }

    @Test fun titleLogo() = topic("title-logo") { c, fail ->
        fun art(a: Artwork?): JsonElement = a?.let { buildJsonObject { put("path", it.path); it.tag?.let { t -> put("tag", t) } } } ?: JsonNull
        c.list("jellyfin").forEach { k -> check(fail, "jellyfin/${k.s("name")}", k["expect"], art(TitleLogo.jellyfin(k.o("input")))) }
        c.list("plex").forEach { k -> check(fail, "plex/${k.s("name")}", k["expect"], art(TitleLogo.plex(k.o("input")))) }
        c.list("pick").forEach { k ->
            val versions = k.list("versions").mapIndexed { i, v ->
                MediaItem(SERVERS.getValue("plex:p"), "v$i", MediaType.MOVIE, "T", logo = if (v.bool("hasLogo")) Artwork("/logo/$i") else null)
            }
            check(fail, "pick/${k.s("name")}", k["expect"], index(versions, TitleLogo.pick(versions)))
        }
        c.list("fit").forEach { k ->
            val (iw, ih) = k.a("image").map { it.jsonPrimitive.content.toInt() }
            val (bw, bh) = k.a("box").map { it.jsonPrimitive.content.toInt() }
            val (w, h) = TitleLogo.fit(iw, ih, bw, bh)
            check(fail, "fit/${k.s("name")}", k["expect"], JsonArray(listOf(JsonPrimitive(w), JsonPrimitive(h))))
        }
    }

    @Test fun resume() = topic("resume") { c, fail ->
        c.list("resumable").forEach { k ->
            val got = ResumePolicy.resumable(k.l("savedMs")!!, k.l("durationMs"))
            check(fail, "resumable/${k.l("savedMs")}/${k.l("durationMs")}", k["expect"], got?.let { JsonPrimitive(it) } ?: JsonNull)
        }
        c.list("start").forEach { k ->
            val mode = ResumeMode.entries.first { it.id == k.s("mode") }
            val got = when (val d = ResumePolicy.start(k.l("requestedMs")!!, k.l("savedMs")!!, k.l("durationMs"), mode)) {
                is StartDecision.At -> buildJsonObject { put("at", d.positionMs) }
                is StartDecision.Ask -> buildJsonObject { put("ask", d.resumeMs) }
            }
            check(fail, "start/${k.s("name")}", k["expect"], got)
        }
        c.list("record").forEach { k ->
            val item = MediaItem(SERVERS.getValue("plex:p"), "x", MediaType.MOVIE, "X")
            val e = ResumeBook.EMPTY.record(item, k.l("positionMs")!!, k.l("durationMs"), 1L, k.bool("ended"))[item.key]!!
            check(fail, "record/${k.l("positionMs")}/${k.l("durationMs")}", k["expect"], buildJsonObject { put("finished", e.finished); put("positionMs", e.positionMs) })
        }
    }

    @Test fun tracks() = topic("tracks") { c, fail ->
        c.list("audio").forEach { k ->
            val tracks = k.a("tracks").mapIndexed { i, t -> audio(t.jsonObject, i) }
            val p = k.o("prefs")
            val got = TrackPicker.audio(tracks, AudioSettings(languages = p.strings("languages"), playDefaultTrack = p.bool("playDefaultTrack")), k.s("deviceLanguage"))
            check(fail, "audio/${k.s("name")}", k["expect"], index(tracks, got))
        }
        c.list("subtitle").forEach { k ->
            val tracks = k.a("tracks").mapIndexed { i, t -> subtitle(t.jsonObject, i) }
            val p = k.o("prefs")
            val mode = SubtitleMode.entries.first { it.id == p.s("mode") }
            val audio = k.s("audioLanguage")?.let { AudioTrack("a", 0, "aac", language = it) }
            val got = TrackPicker.subtitle(tracks, audio, SubtitleSettings(mode = mode, languages = p.strings("languages")), k.s("deviceLanguage"))
            check(fail, "subtitle/${k.s("name")}", k["expect"], index(tracks, got))
        }
        // the subtitle a title opens with: the saved per-title choice > the mode > none
        c.list("initial").forEach { k ->
            val tracks = k.a("tracks").mapIndexed { i, t -> subtitle(t.jsonObject, i) }
            val p = k.o("prefs")
            val mode = SubtitleMode.entries.first { it.id == p.s("mode") }
            val audio = k.s("audioLanguage")?.let { AudioTrack("a", 0, "aac", language = it) }
            val saved = (k["saved"] as? JsonObject)?.let { sv ->
                val ch = sv.o("choice")
                SavedSubtitle(
                    SubtitleChoice(
                        off = ch.bool("off"), id = ch.s("id"), language = ch.s("language"), codec = ch.s("codec"), title = ch.s("title"),
                        forced = ch.bool("forced"), hearingImpaired = ch.bool("hearingImpaired"),
                    ),
                    sameSource = sv.bool("sameSource"),
                )
            }
            val got = TrackPicker.initialSubtitle(tracks, audio, SubtitleSettings(mode = mode, languages = p.strings("languages")), k.s("deviceLanguage"), saved)
            check(fail, "initial/${k.s("name")}", k["expect"], index(tracks, got))
        }
    }

    @Test fun showLanguage() = topic("show-language") { c, fail ->
        fun pick(k: JsonObject) = (k["pick"] as? JsonObject)?.let {
            LanguagePick(it.bool("off"), it.s("language"), it.bool("forced"), it.bool("hearingImpaired"), it.bool("commentary"), it.s("title"))
        }
        // (an item key spells the server kind in capitals here)
        for (k in c.list("key")) check(fail, "key/${k.s("name")}", k["expect"], JsonPrimitive(ShowLanguage.key(item(k.o("item")))?.lowercase()))
        for (k in c.list("remember")) {
            val t = k["track"] as? JsonObject
            val p = if (k.s("kind") == "audio") LanguagePick.of(audio(t!!, 0)) else LanguagePick.of(t?.let { subtitle(it, 0) })
            check(fail, "remember/${k.s("name")}", k["expect"], buildJsonObject {
                if (p.off) put("off", true)
                p.language?.let { put("language", it) }
                if (p.forced) put("forced", true)
                if (p.hearingImpaired) put("hearingImpaired", true)
                if (p.commentary) put("commentary", true)
                p.title?.let { put("title", it) }
            })
        }
        for (k in c.list("audio")) {
            val tracks = k.a("tracks").mapIndexed { i, t -> audio(t.jsonObject, i) }
            val got = TrackPicker.audio(tracks, AudioSettings(languages = k.strings("languages"), playDefaultTrack = k.bool("playDefaultTrack")), k.s("deviceLanguage"), pick(k))
            check(fail, "audio/${k.s("name")}", k["expect"], index(tracks, got))
        }
        for (k in c.list("subtitle")) {
            val tracks = k.a("tracks").mapIndexed { i, t -> subtitle(t.jsonObject, i) }
            val saved = (k["saved"] as? JsonObject)?.let { sv ->
                val ch = sv.o("choice")
                SavedSubtitle(SubtitleChoice(off = ch.bool("off"), id = ch.s("id"), language = ch.s("language")), sv.bool("sameSource"))
            }
            val mode = SubtitleMode.entries.first { it.id == k.s("mode") }
            val got = TrackPicker.initialSubtitle(
                tracks, k.s("audioLanguage")?.let { AudioTrack("a", 0, "aac", language = it) },
                SubtitleSettings(mode = mode, languages = k.strings("languages")), k.s("deviceLanguage"), saved, pick(k),
            )
            check(fail, "subtitle/${k.s("name")}", k["expect"], index(tracks, got))
        }
    }

    @Test fun playableFiles() = topic("playable-files") { c, fail ->
        fun refs(l: List<MediaItem>) = JsonArray(l.map { JsonPrimitive(it.id + (it.fileId?.let { f -> "#$f" } ?: "")) })
        fun entries(k: JsonObject) = PlayableFiles.expand(items(k.a("items")))
        for (k in c.list("expand")) {
            val got = entries(k)
            check(fail, "expand/${k.s("name")}", k["expect"], refs(got))
            check(fail, "expand again/${k.s("name")}", k["expect"], refs(PlayableFiles.expand(got)))
        }
        for (k in c.list("labels")) check(fail, "labels/${k.s("name")}", k["expect"],
            JsonArray(PlayableFiles.labels(entries(k)).map { JsonArray(listOf(JsonPrimitive(it.title), JsonPrimitive(it.sub))) }))
        for (k in c.list("names")) {
            val show = k.s("series")
            val item = MediaItem(SERVERS.getValue("jellyfin:j"), "r", if (show != null) MediaType.EPISODE else MediaType.MOVIE, k.s("title")!!, seriesTitle = show, versions = listOf(version(k.o("file"))))
            check(fail, "names/${k.o("file").s("name")}", k["expect"], PlayableFiles.name(item)?.let(::JsonPrimitive) ?: JsonNull)
        }
        for (k in c.list("pick")) {
            val caps = k["caps"] as? JsonObject
            val offline = (k["offline"] as? JsonArray)?.map { it.jsonPrimitive.content }.orEmpty()
            val source = PreferredSource.entries.first { it.id == (k.s("prefer") ?: "best") }
            val got = PlayableFiles.pick(entries(k), k.s("own"), k.s("series"), { PlayableFiles.preferred(it, source, serverKey(it.server) !in offline) }) {
                PlayableFiles.withinCap(it.versions.firstOrNull(), caps?.l("maxKbps")?.toInt(), caps?.l("maxHeight")?.toInt())
            }
            check(fail, "pick/${k.s("name")}", k["expect"], JsonPrimitive(got))
        }
        for (k in c.list("choice")) {
            val e = entries(k)[k.l("at")!!.toInt()]
            check(fail, "choice/${k.s("name")}", k["expect"], JsonPrimitive(PlayableFiles.choice(e)))
            k["series"]?.let { check(fail, "seriesChoice/${k.s("name")}", it, JsonPrimitive(PlayableFiles.seriesChoice(e))) }
            check(fail, "seriesKey/${k.s("name")}", k["seriesKey"], PlayableFiles.seriesKey(e)?.let(::JsonPrimitive) ?: JsonNull)
        }
        for (k in c.list("pair")) check(fail, "pair/${k.s("name")}", k["expect"], JsonArray(PlayableFiles.pair(perServer(k.a("lists"))).map { refs(it) }))
        for (k in c.list("shown")) check(fail, "shown/${k.s("name")}", k["expect"], PlayableFiles.shown(items(k.a("group"))).let { e ->
            buildJsonObject { put("ref", e.id); put("played", e.played); put("resumeMs", e.resumePositionMs) }
        })
        for (k in c.list("next")) check(fail, "next/${k.s("name")}", k["expect"], refs(PlayableFiles.next(item(k.o("current")), items(k.a("own")), items(k.a("others")))))
        for (k in c.list("started")) check(fail, "started/${k.s("name")}", k["expect"], PlayableFiles.started(items(k.a("group")))?.let { JsonPrimitive(it.id) } ?: JsonNull)
        for (k in c.list("sameCut")) check(fail, "sameCut/$k", k["expect"], JsonPrimitive(PlayableFiles.sameCut(k.l("a"), k.l("b"))))
    }

    @Test fun versionRanking() = topic("version-ranking") { c, fail ->
        c.list("score").forEach { k ->
            val v = (k["version"] as? JsonObject)?.let { version(it) }
            check(fail, "score/${k["version"]}", k["expect"], JsonPrimitive(VersionRanking.score(v)))
        }
        c.list("pick").forEach { k ->
            val copies = k.a("versions").mapIndexed { i, e ->
                val o = e.jsonObject
                MediaItem(SERVERS.getValue(o.s("server")!!), "v$i", MediaType.MOVIE, "T", versions = listOfNotNull((o["version"] as? JsonObject)?.let { version(it) }))
            }
            check(fail, "pick/${k.s("name")}", k["expect"], JsonPrimitive(VersionRanking.pick(copies, k.s("remembered"))))
        }
    }

    @Test fun seekRamp() = topic("seek-ramp") { c, fail ->
        c.list("step").forEach { k ->
            val got = SeekRamp.stepMs(k.l("baseMs")!!, k.l("heldMs")!!, k.l("durationMs")!!)
            check(fail, "step/${k.l("baseMs")}/${k.l("heldMs")}/${k.l("durationMs")}", k["expect"], JsonPrimitive(got))
        }
        c.list("speed").forEach { k ->
            val got = Math.round(SeekRamp.speed(k.l("baseMs")!!, k.l("heldMs")!!, k.l("durationMs")!!) * 1000.0)
            check(fail, "speed/${k.l("baseMs")}/${k.l("heldMs")}/${k.l("durationMs")}", k["expectMsPerSec"], JsonPrimitive(got))
        }
    }

    @Test fun profiles() = topic("profiles") { c, fail ->
        fun user(kind: ServerKind, a: JsonArray?) = a?.let { ProfileUser(kind, it[0].jsonPrimitive.content, it[1].jsonPrimitive.content) }
        c.list("build").forEach { k ->
            val home = k.list("home")
            val got = ProfileBuilder.build(
                user(ServerKind.PLEX, k.o("owner")["plex"] as? JsonArray),
                home.map { ProfileUser(ServerKind.PLEX, it.s("id")!!, it.s("name")!!, needsPin = it.bool("pin")) },
                user(ServerKind.JELLYFIN, k.o("owner")["jellyfin"] as? JsonArray),
                k.a("jellyfin").mapNotNull { user(ServerKind.JELLYFIN, it.jsonArray) },
                home.mapNotNull { h -> h.s("username")?.let { h.s("id")!! to it } }.toMap(),
            )
            check(fail, "build/${k.s("name")}", k["profiles"], JsonArray(got.map { p ->
                buildJsonObject {
                    put("id", p.id); put("name", p.name)
                    p.plex?.let { put("plex", it.id) }
                    p.jellyfin?.let { put("jellyfin", it.id) }
                    put("pin", p.needsPin)
                }
            }))
        }
        c.list("keys").forEach { k -> check(fail, "keys/${k.s("id")}", k["is"], JsonPrimitive(ProfileScope.key(k.s("key")!!, k.s("id")!!))) }
    }

    @Test fun tapSeek() = topic("tap-seek") { c, fail ->
        c.list("step").forEach { k ->
            val got = TapSeek.stepMs(k.l("baseMs")!!, k.l("press")!!.toInt())
            check(fail, "step/${k.l("baseMs")}/${k.l("press")}", k["expect"], JsonPrimitive(got))
        }
        c.list("streak").forEach { k ->
            val streak = TapStreak()
            val got = k.a("presses").mapNotNull { p ->
                if (p is JsonPrimitive) { streak.reset(); null }
                else p.jsonArray.let { streak.step(it[0].jsonPrimitive.int, it[1].jsonPrimitive.long, 10_000L) }
            }
            check(fail, "streak/${k.s("name")}", k["expect"], JsonArray(got.map { JsonPrimitive(it) }))
        }
    }

    @Test fun seekGlide() = topic("seek-glide") { c, fail ->
        check(fail, "constants", c["constants"], buildJsonObject { put("glideMs", SeekGlide.GLIDE_MS); put("jumpMs", SeekGlide.JUMP_MS); put("windowMs", SeekGlide.WINDOW_MS) })
        c.list("runs").forEach { r ->
            val g = SeekGlide()
            r.list("steps").forEachIndexed { i, k ->
                val seeked = k.l("seeked"); val place = k.l("place"); val at = k.l("at")
                when {
                    seeked != null -> g.seeked(seeked)
                    place != null -> g.place(place, k.l("scale")!!, k.l("now")!!, follow = k["follow"] != null, still = k["still"] != null)
                    at != null -> {
                        check(fail, "${r.s("name")}/$i", k["expect"], JsonPrimitive(Math.round(g.at(at))))
                        check(fail, "${r.s("name")}/$i moving", k["moving"], JsonPrimitive(g.moving(at)))
                    }
                    else -> g.reset()
                }
            }
        }
    }

    @Test fun subtitleTiming() = topic("subtitle-timing") { c, fail ->
        fun str(s: String?) = s?.let { JsonPrimitive(it) } ?: kotlinx.serialization.json.JsonNull
        val k0 = c["constants"]!!.jsonObject
        check(fail, "constants", JsonArray(listOf("stepMs", "maxMs", "holdEveryMs", "holdDelayMs").map { k0[it]!! }), JsonArray(
            listOf(SubtitleTiming.STEP_MS.toLong(), SubtitleTiming.MAX_MS.toLong(), SubtitleTiming.HOLD_EVERY_MS, SubtitleTiming.HOLD_DELAY_MS).map { JsonPrimitive(it) },
        ))
        val text = c["text"]!!.jsonObject
        check(fail, "text", JsonArray(listOf("row", "title", "reset").map { text[it]!! }), JsonArray(listOf(SubtitleTiming.ROW, SubtitleTiming.TITLE, SubtitleTiming.RESET).map { JsonPrimitive(it) }))
        c.list("label").forEach { k ->
            val ms = k.l("ms")!!.toInt()
            check(fail, "label/$ms", k["expect"], str(SubtitleTiming.label(ms)))
            check(fail, "direction/$ms", k["direction"], str(SubtitleTiming.direction(ms)))
        }
        c.list("clamp").forEach { k -> check(fail, "clamp/${k.l("ms")}", k["expect"], JsonPrimitive(SubtitleTiming.clamp(k.l("ms")!!.toInt()))) }
        c.list("holdStep").forEach { k -> check(fail, "holdStep/${k.l("nth")}", k["expect"], JsonPrimitive(SubtitleTiming.holdStepMs(k.l("nth")!!.toInt()))) }
        c.list("hold").forEach { k ->
            val hold = TimingHold()
            val got = k.a("keys").map { p -> p.jsonArray.let { hold.step(it[0].jsonPrimitive.booleanOrNull!!, it[1].jsonPrimitive.long) } }
            check(fail, "hold/${k.s("name")}", k["expect"], JsonArray(got.map { JsonPrimitive(it) }))
        }
        c.list("blocked").forEach { k ->
            val got = SubtitleTiming.blocked(k["burned"]!!.jsonPrimitive.booleanOrNull!!, k.s("codec"), k["supported"]!!.jsonPrimitive.booleanOrNull!!)
            check(fail, "blocked/${k.s("name")}", k["expect"], str(got))
        }
        c.list("offsets").forEach { k ->
            fun tracks(key: String) = k.a(key).map { it.jsonObject }.map { o ->
                SubtitleTrack(
                    id = o.s("id")!!, ordinal = 0, codec = "srt", language = o.s("language"), title = o.s("title"),
                    isForced = o["forced"] != null, isHearingImpaired = o["sdh"] != null,
                )
            }
            val now = tracks("tracks")
            val saved = k.a("set").fold(emptyList<SubtitleOffset>()) { all, e ->
                SubtitleOffset.with(all, now[e.jsonArray[0].jsonPrimitive.int], e.jsonArray[1].jsonPrimitive.int, now)
            }
            // (through the stored JSON, as a real reopen)
            val back = SubtitleChoiceBook.decode(SubtitleChoiceBook.EMPTY.with("k", "s", SubtitleChoice(offsets = saved)).encode()).find("k", "s")!!.choice.offsets
            val later = if (k["later"] != null) tracks("later") else now
            check(fail, "offsets/${k.s("name")}", k["expect"], JsonArray(later.map { JsonPrimitive(SubtitleOffset.find(back, it, later)) }))
        }
    }

    @Test fun sleepTimer() = topic("sleep-timer") { c, fail ->
        c.list("volume").forEach { k ->
            val got = Math.round(SleepTimer.volume(k.l("remainingMs")) * 1000.0)
            check(fail, "volume/${k.l("remainingMs")}", k["expectPermille"], JsonPrimitive(got))
        }
        c.list("expired").forEach { k ->
            val option = if (k.bool("atEnd")) SleepOption.END_OF_ITEM else SleepOption.entries.first { it.minutes != null }
            val got = SleepTimer.expired(option, k.l("remainingMs"))
            check(fail, "expired/${k.bool("atEnd")}/${k.l("remainingMs")}", k["expect"], JsonPrimitive(got))
        }
    }

    @Test fun playerQuality() = topic("player-quality") { c, fail ->
        fun JsonObject.int(n: String) = l(n)?.toInt()
        c.list("rows").forEach { k ->
            val got = PlayerQuality.rows(k.int("lines"), k.int("kbps"), k.int("limitKbps"), k.int("limitLines"), k.int("maxLines"))
            val first = (k["first"] as? JsonArray)?.map { it.jsonPrimitive.content }
            if (got.firstOrNull()?.let { listOf(it.label, it.tag) } != first) fail("rows/${k.s("name")}: first expected $first, got ${got.firstOrNull()}")
            val picks = (k["picks"] as JsonArray).map { it.jsonPrimitive.content }
            if (got.drop(1).map { it.pick?.id } != picks) fail("rows/${k.s("name")}: expected $picks, got ${got.drop(1).map { it.pick?.id }}")
        }
        c.list("now").forEach { k ->
            val converted = k["converted"]!!.jsonPrimitive.content == "true"
            check(fail, "chip/${k.s("name")}", k["chip"], JsonPrimitive(PlayerQuality.chip(converted, k.int("lines"), k.int("limitLines"))))
            check(fail, "state/${k.s("name")}", k["state"], JsonPrimitive(PlayerQuality.state(converted, k.int("lines"), k.int("kbps"), k.int("limitKbps"), k.int("limitLines"))))
        }
        c.list("refused").forEach { k ->
            check(fail, "refused/${k.s("pick")}", k["expect"], JsonPrimitive(PlayerQuality.refused(VideoQuality.entries.firstOrNull { it.id == k.s("pick") }, k.s("back")!!)))
        }
    }

    @Test fun stillWatching() = topic("still-watching") { c, fail ->
        check(fail, "closeAfterMs", c["closeAfterMs"], JsonPrimitive(StillWatching.CLOSE_AFTER_MS))
        c.list("cases").forEach { k ->
            var run = 0
            val got = k.list("steps").map { o ->
                val n = StillWatching.next(k.l("limit")!!.toInt(), run, o.bool("touched"), o.bool("together"), o.bool("timer"))
                run = n.run
                JsonPrimitive(if (n.ask) "ask" else "play")
            }
            check(fail, k["name"].toString(), k["expect"], JsonArray(got))
        }
    }

    @Test fun updateNotice() = topic("update-notice") { c, fail ->
        c.list("checkDue").forEach { k ->
            check(fail, "checkDue/${k.s("name")}", k["expect"], JsonPrimitive(UpdateNotice.checkDue(k.bool("on"), k.bool("kids"), k.l("lastCheckMs")!!, k.l("nowMs")!!)))
        }
        c.list("shows").forEach { k ->
            val got = UpdateNotice.shows(k.bool("on"), k.bool("kids"), k.s("place"), k.s("version"), k.s("laterVersion"), k.l("laterAtMs")!!, k.l("nowMs")!!)
            check(fail, "shows/${k.s("name")}", k["expect"], JsonPrimitive(got))
        }
        c.list("takesFocus").forEach { k ->
            check(fail, "takesFocus/${k.s("name")}", k["expect"], JsonPrimitive(UpdateNotice.takesFocus(k.s("version"), k.s("taken"), k.bool("clear"), k.l("sinceKeyMs")!!)))
        }
        c.list("okCounts").forEach { k ->
            check(fail, "okCounts/${k.s("name")}", k["expect"], JsonPrimitive(UpdateNotice.okCounts(k.l("sinceFocusMs")!!, k.bool("repeat"))))
        }
    }

    @Test fun playbackSpeed() = topic("playback-speed") { c, fail ->
        fun speed(k: JsonObject, name: String = "speed") = k.d(name)!!.toFloat()
        val options = c.list("options")
        if (options.map { speed(it) } != PlaybackSpeed.OPTIONS) fail("options: expected ${options.map { speed(it) }}, got ${PlaybackSpeed.OPTIONS}")
        options.forEach { k ->
            check(fail, "label/${speed(k)}", k["label"], JsonPrimitive(PlaybackSpeed.label(speed(k))))
            check(fail, "row/${speed(k)}", k["row"], JsonPrimitive(PlaybackSpeed.rowLabel(speed(k))))
        }
        fun same(name: String, want: Float, got: Float) { if (want != got) fail("$name: expected $want, got $got") }
        c.list("step").forEach { k -> same("step/${speed(k, "from")}/${k.l("dir")}", speed(k, "expect"), PlaybackSpeed.step(speed(k, "from"), k.l("dir")!!.toInt())) }
        c.list("wall").forEach { k -> check(fail, "wall/${k.l("mediaMs")}/${speed(k)}", k["expect"], JsonPrimitive(PlaybackSpeed.wallMs(k.l("mediaMs")!!, speed(k)))) }
        c.list("media").forEach { k -> check(fail, "media/${k.l("wallMs")}/${speed(k)}", k["expect"], JsonPrimitive(PlaybackSpeed.mediaMs(k.l("wallMs")!!, speed(k)))) }
        c.list("carry").forEach { k ->
            same("carry/${k.s("name")}", speed(k, "expect"), PlaybackSpeed.carry(speed(k), (k["current"] as? JsonObject)?.let { item(it) }, item(k.o("next"))))
        }
        c.list("skipWindow").forEach { k ->
            val m = Marker(MarkerKind.INTRO, 60_000L, 200_000L)
            val got = SkipPlanner.buttonVisible(SkipPrompt(m, auto = false), m.startMs + k.l("sinceStartMs")!!, speed(k))
            check(fail, "skipWindow/${k.l("sinceStartMs")}/${speed(k)}", k["expect"], JsonPrimitive(got))
        }
        c.list("upNextAt").forEach { k ->
            val d = k.l("durationMs")!!
            val markers = listOfNotNull(k.l("creditsMs")?.let { Marker(MarkerKind.CREDITS, it, d, final = true) })
            check(fail, "upNextAt/${k.s("name")}", k["expect"], JsonPrimitive(UpNextPolicy.triggerAt(d, markers, k.l("countdownSec")!!.toInt(), speed(k))))
        }
        c.list("sleepAtEnd").forEach { k ->
            val got = SleepTimer.remainingMs(SleepOption.END_OF_ITEM, null, 0L, k.l("positionMs")!!, k.l("durationMs")!!, speed(k))
            check(fail, "sleepAtEnd/${k.l("positionMs")}/${speed(k)}", k["expect"], got?.let { JsonPrimitive(it) } ?: JsonNull)
        }
    }

    @Test fun cleartextHosts() = topic("cleartext-hosts") { c, fail ->
        c.list("isPrivate").forEach { k ->
            check(fail, "isPrivate/${k.s("name")}", k["expect"], JsonPrimitive(isPrivateHost(k.s("host")!!)))
        }
    }

    @Test fun titleMeta() = topic("title-meta") { c, fail ->
        c.list("score").forEach { k ->
            val r = (k["rating"] as? JsonPrimitive)?.doubleOrNull
            check(fail, "score/${k.s("name")}", k["expect"], JsonPrimitive(TitleMeta.score(r)))
        }
        c.list("timeLeft").forEach { k ->
            check(fail, "timeLeft/${k.s("name")}", k["expect"], JsonPrimitive(TitleMeta.timeLeft(k.l("durationMs"), k.l("positionMs"))))
        }
    }

    @Test fun serverMarks() = topic("server-marks") { c, fail ->
        c.list("visible").forEach { k ->
            val got = ServerMarks.visible(k.strings("servers").map { ServerKind.valueOf(it.uppercase()) })
            check(fail, "visible/${k.s("name")}", k["expect"], JsonPrimitive(got))
        }
        c.list("rowSubtitle").forEach { k ->
            val got = ServerMarks.rowSubtitle(k.strings("kinds").map { ServerKind.valueOf(it.uppercase()) }, k["named"]!!.jsonPrimitive.booleanOrNull!!)
            check(fail, "rowSubtitle/${k.s("name")}", k["expect"], JsonPrimitive(got))
        }
    }

    @Test fun subtitleSearch() = topic("subtitle-search") { c, fail ->
        c.list("rank").forEach { k ->
            val plex = k.s("server") == "plex"
            val found = k.a("answers").flatMap { a -> if (plex) ServerSubtitlesParser.plex(a.toString()) else ServerSubtitlesParser.jellyfin(a.toString()) }
            val got = ServerSubtitlesParser.rank(found.distinctBy { it.id }, k.strings("languages"))
            check(fail, "rank/${k.s("name")}", k["expect"], JsonArray(got.map { JsonPrimitive(it.id) }))
        }
        c.list("languages").forEach { k ->
            val input = k.strings("input")
            val got = if (k.s("server") == "plex") ServerSubtitlesParser.plexLanguages(input) else ServerSubtitlesParser.jellyfinLanguages(input)
            check(fail, "languages/${k.s("name")}", k["expect"], JsonArray(got.map { JsonPrimitive(it) }))
        }
        c.list("searchLanguages").forEach { k ->
            fun codes(key: String) = k.a(key).map { it.jsonPrimitive.contentOrNull }
            val got = SearchLanguages.of(k.strings("preferred"), codes("audio"), codes("subtitles"), k.s("device"), k.s("chosen"))
            val name = "searchLanguages/${k.s("name")}"
            check(fail, name, k["searched"], JsonArray(got.searched.map { JsonPrimitive(it) }))
            check(fail, "$name/first", k["first"], JsonArray(got.choices.take(k.a("first").size).map { JsonPrimitive(it) }))
            check(fail, "$name/count", k["count"], JsonPrimitive(got.choices.distinct().size))
            check(fail, "$name/row", k["row"], JsonPrimitive(got.selectedRow))
        }
        c.list("text").forEach { k ->
            val kind = ServerKind.valueOf(k.s("kind")!!.uppercase())
            val name = k.s("server")!!
            val got = when (k.s("what")) {
                "nothingFound" -> SubtitleSearchText.nothingFound(kind, name, k.s("languages")!!)
                "noPermission" -> SubtitleSearchText.noPermission(kind, name)
                else -> SubtitleSearchText.notListedYet(name)
            }
            check(fail, "text/${k.s("name")}", k["expect"], JsonPrimitive(got))
        }
        c.list("via").forEach { k ->
            check(fail, "via/${k.s("kind")}", k["expect"], JsonPrimitive(SubtitleSearch.via(ServerKind.valueOf(k.s("kind")!!.uppercase()))))
        }
    }

    @Test fun episodeShelf() = topic("episode-shelf") { c, fail ->
        c.list("order").forEach { k ->
            val row = EpisodeShelf.order(items(k.a("episodes")), item(k.o("current")), k.l("limit")?.toInt() ?: EpisodeShelf.MAX_CARDS)
            val cards = row.cards
            check(fail, "order/${k.s("name")}", k["expect"], JsonArray(cards.map { JsonPrimitive(it.id) }))
            check(fail, "playing/${k.s("name")}", k["playing"], JsonPrimitive(row.playing))
            check(fail, "labels/${k.s("name")}", k["labels"], JsonArray(EpisodeShelf.seasonLabels(cards).map { JsonPrimitive(it) }))
        }
        c.list("seasonStart").forEach { k ->
            check(fail, "seasonStart/${k.s("name")}", k["expect"], JsonPrimitive(EpisodeShelf.seasonStart(item(k.o("current")))))
        }
        c.list("nextSeasonNeed").forEach { k ->
            val need = EpisodeShelf.nextSeasonNeed(items(k.a("season")), item(k.o("current")), k.l("limit")?.toInt() ?: EpisodeShelf.MAX_CARDS)
            check(fail, "nextSeasonNeed/${k.s("name")}", k["expect"], JsonPrimitive(need))
        }
    }

    @Test fun seasonTabs() = topic("season-tabs") { c, fail ->
        c.list("tabs").forEach { k ->
            val tabs = SeasonTabs.tabs(items(k.a("children")))
            val n = k.s("name")
            check(fail, "tabs/$n", k["expect"], JsonArray(tabs.map { JsonPrimitive(it.id) }))
            check(fail, "labels/$n", k["labels"], JsonArray(tabs.map { JsonPrimitive(it.label) }))
            check(fail, "initial/$n", k["initial"], JsonPrimitive(SeasonTabs.initial(tabs, item(k.o("item")))))
            check(fail, "show/$n", k["show"], JsonPrimitive(SeasonTabs.show(tabs)))
        }
        c.list("playTarget").forEach { k ->
            check(fail, "playTarget/${k.s("name")}", k["expect"], SeasonTabs.playTarget(items(k.a("episodes")))?.let { JsonPrimitive(it.id) } ?: JsonNull)
        }
    }

    @Test fun timeZone() = topic("time-zone") { c, fail ->
        fun at(k: JsonObject, key: String = "at") = Instant.parse(k.s(key)!!).toEpochMilli()
        fun offset(zone: String?, ms: Long) = JsonPrimitive(TimeZones.offsetText((TimeZones.offsetMs(ms, zone!!) / 60_000).toInt()))
        check(fail, "cities", JsonArray(c.list("cities").map { it.getValue("zone") }), JsonArray(TimeZones.CITIES.map { JsonPrimitive(it.id) }))
        c.list("cities").forEach { k ->
            check(fail, "cities/${k.s("zone")}: January", k["jan"], offset(k.s("zone"), Instant.parse("2027-01-15T12:00:00Z").toEpochMilli()))
            check(fail, "cities/${k.s("zone")}: July", k["jul"], offset(k.s("zone"), Instant.parse("2027-07-15T12:00:00Z").toEpochMilli()))
        }
        c.list("offsets").forEach { k -> check(fail, "offsets/${k.s("zone")} ${k.s("at")}", k["expect"], offset(k.s("zone"), at(k))) }
        c.list("days").forEach { k ->
            check(fail, "days/${k.s("name")}", k["expect"], JsonPrimitive(TimeZones.daysAhead(at(k), at(k, "now"), k.s("zone")!!)))
            check(fail, "days/${k.s("name")}: hour", k["hour"], JsonPrimitive(TimeZones.hour(at(k), k.s("zone")!!)))
        }
        c.list("texts").forEach { k ->
            check(fail, "texts/${k.s("name")}", k["value"], JsonPrimitive(TimeZones.value(k.s("pick")!!, k.s("device")!!, k.l("offsetMin")!!.toInt(), k.s("time")!!)))
            check(fail, "texts/${k.s("name")}: picker", k["detail"], JsonPrimitive(TimeZones.detail(k.s("pick")!!, k.s("device")!!, k.l("offsetMin")!!.toInt(), k.s("time")!!)))
        }
        c.list("known").forEach { k -> check(fail, "known/${k.s("zone")}", k["expect"], JsonPrimitive(TimeZones.known(k.s("zone")!!))) }
        check(fail, "places", c.getValue("places"), JsonArray(TimeZones.CITIES.map { buildJsonObject { put("zone", it.id); put("place", it.place) } }))
        c.list("labels").forEach { k -> check(fail, "labels/${k.s("zone")}", k["expect"], TimeZones.placeLabel(k.s("zone")!!)?.let(::JsonPrimitive) ?: JsonNull) }
        c.list("search").forEach { k ->
            check(fail, "search/${k.s("query")}", k["expect"], JsonArray(TimeZones.search(k.s("query")!!, k.a("all").map { it.jsonPrimitive.content }).map(::JsonPrimitive)))
        }
        c.list("order").forEach { k -> check(fail, "order/${k.s("at")}", k["expect"], JsonArray(TimeZones.cities(at(k)).filter { id -> k.a("of").any { it.jsonPrimitive.content == id } }.map(::JsonPrimitive))) }
    }

    @Test fun missingEpisodes() = topic("missing-episodes") { c, fail ->
        fun missing(a: JsonArray) = a.map { it.jsonObject }.map { o ->
            MissingEpisode(SERVERS.getValue(o.s("server")!!), o.s("ref")!!, o.s("ref")!!, null, o.l("season")!!.toInt(), o.l("episode")!!.toInt(), o.l("end")?.toInt())
        }
        c.list("select").forEach { k ->
            val got = MissingEpisodes.select(missing(k.a("candidates")), items(k.a("present")), k.l("season")!!.toInt())
            check(fail, "select/${k.s("name")}", k["expect"], JsonArray(got.map { JsonPrimitive(it.id) }))
        }
        c.list("row").forEach { k ->
            val got = MissingEpisodes.row(items(k.a("real")), missing(k.a("missing")))
            check(fail, "row/${k.s("name")}", k["expect"], JsonArray(got.map { JsonPrimitive(when (it) { is EpisodeCell.Real -> it.item.id; is EpisodeCell.Missing -> it.episode.id }) }))
        }
        c.list("air").forEach { k ->
            val a = MissingEpisodes.air(k.s("premiere"), k.l("nowMs")!!) { k.l("offsetMin")!! * 60_000 }
            check(fail, "air/${k.s("name")}", k["expect"], buildJsonObject { put("upcoming", a.upcoming); put("date", a.date?.toString()); put("today", a.today) })
        }
        c.list("tabs").forEach { k ->
            fun season(n: Int) = MediaItem(SERVERS.getValue("jellyfin:j"), "s$n", MediaType.SEASON, "", seasonNumber = n, unwatchedCount = 3)
            val real = SeasonTabs.tabs(k.a("tabs").map { season(it.jsonPrimitive.int) })
            val gone = k.a("missing").map { season(it.jsonPrimitive.int).copy(id = "m${it.jsonPrimitive.int}") }
            val got = MissingEpisodesLoader.Seasons(gone, gone.map { it.id }.toSet()).tabs(real, show = true)
            check(fail, "tabs/${k.s("name")}", k["expect"], JsonArray(got.map { JsonPrimitive(it.label) }))
            if (got.filter { it.unwatched }.map { it.id } != got.map { it.id }.filter { it.startsWith("s") }) fail("tabs/${k.s("name")}: a missing season counts as unwatched")
        }
    }

    @Test fun serverOffline() = topic("server-offline") { c, fail ->
        val off = { k: JsonObject -> k.strings("offline").map { ServerHealth.key(SERVERS.getValue(it)) }.toSet() }
        c.list("online").forEach { k ->
            val titles = k.a("titles").map { t -> items(t.jsonArray).let { v -> MergedTitle(v.first(), v) } }
            check(fail, "online/${k.s("name")}", k["expect"], groups(ServerHealth.onlineTitles(titles, off(k))))
        }
        c.list("marks").forEach { k ->
            val online = ServerHealth.online(k.strings("servers").map { SERVERS.getValue(it) }, off(k))
            check(fail, "marks/${k.s("name")}", k["expect"], JsonPrimitive(ServerMarks.visible(online.map { it.kind })))
        }
        val server = SERVERS.getValue("plex:p")
        c.list("strikes").forEach { k ->
            val h = ServerHealth()
            k.strings("events").forEach { e ->
                when (e) {
                    "ok" -> h.reachable(server)
                    "timeout" -> h.failed(server, null)
                    "reset" -> h.failed(server, java.net.SocketException("Connection reset"))
                    "refused" -> h.failed(server, java.net.ConnectException("Failed to connect"))
                    "dns" -> h.failed(server, java.net.UnknownHostException("nas.local"))
                    "http" -> h.failed(server, com.ribin.lumenplay.core.net.HttpStatusException(500, "boom"))
                    else -> fail("strikes/${k.s("name")}: unknown event $e")
                }
            }
            check(fail, "strikes/${k.s("name")}", k["expect"], JsonPrimitive(h.isOffline(server)))
        }
        val t = c.o("timeouts")
        check(fail, "timeouts/checkMs", t["checkMs"], JsonPrimitive(ServerHealth.CHECK_TIMEOUT_MS))
        check(fail, "timeouts/probeMs", t["probeMs"], JsonPrimitive(ServerHealth.PROBE_TIMEOUT_MS))
        check(fail, "timeouts/probeEveryMs", t["probeEveryMs"], JsonPrimitive(ServerHealth.PROBE_EVERY_MS))
        check(fail, "timeouts/homeCallMs", t["homeCallMs"], JsonPrimitive(ServerHealth.HOME_CALL_TIMEOUT_MS))
    }

    @Test fun serverAuth() = topic("server-auth") { c, fail ->
        c.list("classify").forEach { k ->
            val kind = ServerKind.valueOf(k.s("kind")!!.uppercase())
            val got = ServerAuthState.classify(kind, k.s("method")!!, k.s("path")!!, k.l("status")!!.toInt())
            check(fail, "classify/${k.s("name")}", k["expect"], JsonPrimitive(got.name.lowercase()))
        }
        val key = "plex:p"
        c.list("strikes").forEach { k ->
            val a = ServerAuthState()
            k.strings("events").forEach { e ->
                when (e) {
                    "401" -> a.observe(key, ServerAuthState.Signal.UNAUTHORIZED)
                    "401-libraries" -> a.observe(key, ServerAuthState.Signal.DECISIVE)
                    "ok" -> a.observe(key, ServerAuthState.Signal.OK)
                    "other" -> a.observe(key, ServerAuthState.Signal.IGNORE)
                    "signin" -> a.signedIn(key)
                    else -> fail("strikes/${k.s("name")}: unknown event $e")
                }
            }
            check(fail, "strikes/${k.s("name")}", k["expect"], JsonPrimitive(a.isSignedOut(key)))
        }
        val keys = { k: JsonObject, f: String -> k.strings(f).map { ServerHealth.key(SERVERS.getValue(it)) }.toSet() }
        c.list("unavailable").forEach { k ->
            val titles = k.a("titles").map { t -> items(t.jsonArray).let { v -> MergedTitle(v.first(), v) } }
            val hidden = ServerHealth.unavailable(keys(k, "offline"), keys(k, "signedOut"))
            check(fail, "unavailable/${k.s("name")}", k["expect"], groups(ServerHealth.onlineTitles(titles, hidden)))
        }
        val r = c.o("recheck")
        check(fail, "recheck/everyMs", r["everyMs"], JsonPrimitive(ServerAuthState.RECHECK_EVERY_MS))
        check(fail, "recheck/timeoutMs", r["timeoutMs"], JsonPrimitive(ServerAuthState.RECHECK_TIMEOUT_MS))
    }

    @Test fun similar() = topic("similar") { c, fail ->
        c.list("build").forEach { k ->
            val got = SimilarTitles.build(items(k.a("versions")), perServer(k.a("perServer")), k.l("limit")?.toInt() ?: SimilarTitles.LIMIT)
            check(fail, "build/${k.s("name")}", k["expect"], groups(got))
        }
    }

    @Test fun extras() = topic("extras") { c, fail ->
        fun str(s: String?) = s?.let { JsonPrimitive(it) } ?: JsonNull
        fun extra(o: JsonObject) = Extra(items(JsonArray(listOf(o))).single(), ExtraKind.entries.first { it.label == o.s("kind") })
        check(fail, "order", c["order"], JsonArray(ExtraKind.entries.map { str(it.label) }))
        c.list("plexKind").forEach { k -> check(fail, "plexKind/$k", k["expect"], str(Extras.plexKind(k.s("subtype"), k.l("extraType")?.toInt()).label)) }
        c.list("jellyfinKind").forEach { k -> check(fail, "jellyfinKind/$k", k["expect"], str(Extras.jellyfinKind(k.s("extraType"))?.label)) }
        c.list("length").forEach { k -> check(fail, "length/$k", k["expect"], str(Extras.length(k.l("ms")))) }
        c.list("texts").forEach { k -> extra(k.o("extra")).let { e -> check(fail, "texts/${k.s("name")}", k["expect"], JsonArray(listOf(str(e.title), str(e.line)))) } }
        c.list("build").forEach { k ->
            val got = Extras.build(k.a("perServer").map { l -> l.jsonArray.map { extra(it as JsonObject) } }, k.l("limit")?.toInt() ?: Extras.LIMIT)
            check(fail, "build/${k.s("name")}", k["expect"], JsonArray(got.map { JsonArray(listOf(str(it.item.id), str(it.kind.label))) }))
        }
    }

    @Test fun homeLoadWindow() = topic("home-load-window") { c, fail ->
        val k = c.o("constants")
        check(fail, "constants/ahead", k["ahead"], JsonPrimitive(HomeLoadWindow.AHEAD))
        check(fail, "constants/idleMs", k["idleMs"], JsonPrimitive(HomeLoadWindow.IDLE_MS))
        check(fail, "constants/tvVisible", k["tvVisible"], JsonPrimitive(HomeLoadWindow.TV_VISIBLE))
        fun state(o: JsonObject) = o.o("state").mapValues { HomeLoadWindow.Row.of(it.value.jsonPrimitive.content) }
        c.list("next").forEach { x ->
            val got = HomeLoadWindow.next(x.strings("keys"), state(x), x.s("focus"), x.l("visible")!!.toInt(), x.bool("idle"))
            check(fail, "next/${x.s("name")}", x["expect"], got?.let { JsonPrimitive(it) } ?: JsonNull)
        }
        c.list("done").forEach { x ->
            check(fail, "done/${x.s("name")}", x["expect"], JsonPrimitive(HomeLoadWindow.done(x.strings("keys"), state(x))))
        }
        c.list("scenarios").forEach { sc ->
            val keys = sc.strings("keys")
            val cached = sc.strings("cached").toSet()
            val empty = sc.strings("empty").toSet()
            val st = keys.associateWithTo(HashMap()) { if (it in cached) HomeLoadWindow.Row.STALE else HomeLoadWindow.Row.UNKNOWN }
            sc.list("steps").forEachIndexed { i, step ->
                val loaded = ArrayList<String>()
                while (true) {
                    val key = HomeLoadWindow.next(keys, st, step.s("focus"), sc.l("visible")!!.toInt(), step.bool("idle")) ?: break
                    if (loaded.size > keys.size) { fail("scenarios/${sc.s("name")}/$i: no end"); break }
                    loaded += key
                    st[key] = if (key in empty) HomeLoadWindow.Row.EMPTY else HomeLoadWindow.Row.FILLED
                }
                check(fail, "scenarios/${sc.s("name")}/$i", step["expect"], JsonArray(loaded.map { JsonPrimitive(it) }))
            }
        }
    }

    @Test fun homeRows() = topic("home-rows") { c, fail ->
        c.list("continueWatching").forEach { k ->
            check(fail, "continueWatching/${k.s("name")}", k["expect"], groups(HomeRowsBuilder.continueWatching(perServer(k.a("perServer")), limit(k))))
        }
        c.list("upNext").forEach { k -> upNext(k, fail) }
        c.list("recentlyAdded").forEach { k ->
            check(fail, "recentlyAdded/${k.s("name")}", k["expect"], groups(HomeRowsBuilder.recentlyAdded(perServer(k.a("perServer")), limit(k))))
        }
        c.list("byRelease").forEach { k ->
            check(fail, "byRelease/${k.s("name")}", k["expect"], groups(HomeRowsBuilder.byRelease(perServer(k.a("perServer")), limit(k))))
        }
        c.list("continueRow").forEach { k ->
            val rows = k.list("rows").map { r -> HomeRow(r.s("key")!!, HomeRowKeys.kindOf(r.s("key")!!)!!, r.s("key")!!, null, CardStyle.LANDSCAPE, items(r.a("items")).map { MergedTitle(it) }) }
            val (got, pending) = ContinueRow.merge(rows, k.strings("pending").toCollection(LinkedHashSet()))
            check(fail, "continueRow/${k.s("name")}", k["expect"], buildJsonObject {
                put("rows", JsonArray(got.map { r -> buildJsonObject { put("key", JsonPrimitive(r.key)); put("items", JsonArray(r.items.map { JsonPrimitive(it.primary.id) })) } }))
                put("pending", JsonArray(pending.map(::JsonPrimitive)))
            })
        }
        c.list("library").forEach { k ->
            check(fail, "library/${k.s("name")}", k["expect"], groups(HomeRowsBuilder.library(items(k.a("items")), limit(k))))
        }
    }

    @Test fun progressSync() = topic("progress-sync") { c, fail ->
        c.list("plexState").forEach { k ->
            val event = ReportEvent.valueOf(k.s("event")!!.uppercase())
            val got = ProgressSync.plexState(event, k.bool("paused"), k.bool("buffering")).wire
            check(fail, "plexState/${k.s("event")}/paused=${k.bool("paused")}/buffering=${k.bool("buffering")}", k["expect"], JsonPrimitive(got))
        }
        c.list("finished").forEach { k ->
            check(fail, "finished/${k.l("positionMs")}/${k.l("durationMs")}", k["expect"], JsonPrimitive(ProgressSync.finished(k.l("positionMs")!!, k.l("durationMs"))))
        }
    }

    @Test fun quickConnectApprove() = topic("quick-connect-approve") { c, fail ->
        c.list("normalize").forEach { k ->
            check(fail, "normalize/${k.s("name")}", k["expect"], JsonPrimitive(QuickConnectApproval.normalize(k.s("raw")!!)))
        }
        c.list("classify").forEach { k ->
            val enabled = (k["enabled"] as? JsonPrimitive)?.booleanOrNull
            val got = QuickConnectApproval.classify(k.l("status")!!.toInt(), k.s("body").orEmpty(), enabled)
            check(fail, "classify/${k.s("name")}", k["expect"], JsonPrimitive(got.name.lowercase()))
        }
        c.list("messages").forEach { k ->
            val outcome = QuickConnectApproval.Outcome.valueOf(k.s("outcome")!!.uppercase())
            check(fail, "messages/${k.s("outcome")}", k["expect"], JsonPrimitive(QuickConnectApproval.message(outcome, k.l("status")?.toInt())))
        }
        c.list("hint").forEach { k ->
            check(fail, "hint/${k.s("name")}", k["expect"], JsonPrimitive(QuickConnectApproval.hint(k.s("user"))))
        }
        val copy = c.o("copy")
        mapOf(
            "action" to QuickConnectApproval.ACTION, "title" to QuickConnectApproval.TITLE, "hint" to QuickConnectApproval.HINT,
            "field" to QuickConnectApproval.FIELD, "placeholder" to QuickConnectApproval.PLACEHOLDER, "submit" to QuickConnectApproval.SUBMIT,
            "busy" to QuickConnectApproval.BUSY, "doneTitle" to QuickConnectApproval.DONE_TITLE, "doneText" to QuickConnectApproval.DONE_TEXT,
        ).forEach { (k, v) -> check(fail, "copy/$k", copy[k], JsonPrimitive(v)) }
    }

    @Test fun recentServers() = topic("recent-servers") { c, fail ->
        fun kind(s: String?) = ServerKind.valueOf(s!!.uppercase())
        fun server(o: JsonObject) = RecentServer(kind(o.s("kind")), o.s("url")!!, o.s("name").orEmpty(), o.s("id"))
        fun servers(e: JsonElement?) = (e as JsonArray).map { server(it as JsonObject) }
        fun json(list: List<RecentServer>): JsonElement = Json.parseToJsonElement(RecentServers.encode(list))
        c.list("add").forEach { k ->
            check(fail, "add/${k.s("name")}", k["expect"], json(RecentServers.add(servers(k["start"]), server(k.o("server")))))
        }
        c.list("remove").forEach { k ->
            check(fail, "remove/${k.s("name")}", k["expect"], json(RecentServers.remove(servers(k["start"]), kind(k.s("kind")), k.s("url")!!)))
        }
        c.list("decode").forEach { k ->
            check(fail, "decode/${k.s("name")}", k["expect"], json(RecentServers.decode(k.s("text"))))
        }
        val copy = c.o("copy")
        mapOf("tag" to RecentServers.TAG, "forget" to RecentServers.FORGET, "forgetTitle" to RecentServers.FORGET_TITLE, "forgetHint" to RecentServers.FORGET_HINT)
            .forEach { (k, v) -> check(fail, "copy/$k", copy[k], JsonPrimitive(v)) }
    }

    @Test fun castStream() = topic("cast-stream") { c, fail ->
        c.list("decide").forEach { k ->
            val sub = when (k.s("subtitle")) { "text" -> CastSubtitleKind.TEXT; "image" -> CastSubtitleKind.IMAGE; else -> CastSubtitleKind.NONE }
            val d = CastPlan.decide(CastInput(
                ServerKind.valueOf(k.s("server")!!.uppercase()), k.s("container"), k.s("video"), k.l("width")?.toInt(), k.l("height")?.toInt(),
                k.bool("tenBit"), k.bool("hdr"), k.s("audio"), sub,
            ))
            val got = buildJsonObject {
                put("method", d.method.wire)
                put("subtitle", d.subtitle.wire)
                put("copyAudio", d.copyAudio)
            }
            check(fail, "decide/${k.s("name")}", k["expect"], got)
        }
    }

    @Test fun identify() = topic("identify") { c, fail ->
        c.list("query").forEach { k ->
            val q = MatchQueryParser.parse(k.s("input")!!)
            val got = buildJsonObject {
                put("title", q.title)
                put("year", q.year)
                put("ids", ids(q.ids))
            }
            check(fail, "query/${k.s("input")}", k["expect"], got)
        }
        c.list("prefill").forEach { k ->
            check(fail, "prefill/${k.s("title")}", k["expect"], JsonPrimitive(MatchQueryParser.prefill(k.s("title")!!, k.l("year")?.toInt())))
        }
        c.list("plexCandidates").forEach { k ->
            val got = PlexMatchParser.candidates(k.o("input").toString(), SERVERS.getValue(k.s("server")!!))
            check(fail, "plexCandidates/${k.s("name")}", k["expect"], JsonArray(got.map { candidate(it, withRef = true) }))
        }
        c.list("jellyfinCandidates").forEach { k ->
            val got = JellyfinMatchParser.candidates(k.a("input").toString(), SERVERS.getValue(k.s("server")!!))
            check(fail, "jellyfinCandidates/${k.s("name")}", k["expect"], JsonArray(got.map { candidate(it, withRef = false) }))
        }
        c.list("targets").forEach { k ->
            val got = MatchPlanner.targets(items(k.a("versions"))).map { t ->
                buildJsonObject { put("server", serverKey(t.server)); put("ref", t.id); put("type", typeName(t.type)); put("title", t.title) }
            }
            check(fail, "targets/${k.s("name")}", k["expect"], JsonArray(got))
        }
        c.list("lead").forEach { k ->
            val editable = k.strings("editable").map { SERVERS.getValue(it) }.toSet()
            val got = MatchPlanner.lead(items(k.a("targets")), editable::contains)
            check(fail, "lead/${k.s("name")}", k["expect"], got?.let { JsonPrimitive(serverKey(it.server)) } ?: JsonNull)
        }
        c.list("pick").forEach { k ->
            val cands = k.list("candidates").map { MatchCandidate(SERVERS.getValue("plex:p"), it.s("name")!!, ids = idsOf(it), source = "x", ref = "") }
            val got = MatchPlanner.pick(idsOf(k, "wanted"), cands)
            check(fail, "pick/${k.s("name")}", k["expect"], got?.let { p -> JsonPrimitive(cands.indexOfFirst { it === p }) } ?: JsonNull)
        }
        c.list("plan").forEach { k ->
            val editable = k.strings("editable").map { SERVERS.getValue(it) }.toSet()
            val chosen = (k["chosen"] as? JsonObject)?.let { o ->
                MatchCandidate(SERVERS.getValue(o.s("server")!!), o.s("name")!!, ids = idsOf(o), source = "x", ref = "")
            }
            val action = MatchAction.valueOf(k.s("action")!!.uppercase())
            val got = MatchPlanner.plan(action, items(k.a("targets")), editable::contains, chosen).map { st ->
                buildJsonObject {
                    put("server", serverKey(st.target.server))
                    put("ref", st.target.id)
                    when (st) {
                        is PlanStep.Apply -> put("step", "apply")
                        is PlanStep.Lookup -> { put("step", "lookup"); put("ids", ids(st.ids)) }
                        is PlanStep.Refresh -> put("step", "refresh")
                        is PlanStep.Unmatch -> put("step", "unmatch")
                        is PlanStep.Skip -> { put("step", "skip"); put("reason", st.reason.wire) }
                    }
                }
            }
            check(fail, "plan/${k.s("name")}", k["expect"], JsonArray(got))
        }
        c.list("summary").forEach { k ->
            val results = k.list("results").map { ServerResult(SERVERS.getValue(it.s("server")!!), it.bool("ok")) }
            check(fail, "summary/${k["results"]}", k["expect"], JsonPrimitive(MatchPlanner.summary(results)))
        }
    }

    @Test fun delete() = topic("delete") { c, fail ->
        fun kind(k: JsonObject) = ServerKind.valueOf(k.s("kind")!!.uppercase())
        c.list("access").forEach { k ->
            val got = DeletePlanner.access(kind(k), k.bool("admin"), k.bool("deletion"), k.strings("folders"))
            check(fail, "access/${k.s("name")}", k["expect"], access(got))
        }
        c.list("plexPrefs").forEach { k ->
            check(fail, "plexPrefs/${k.s("name")}", k["expect"], JsonPrimitive(DeletePlanner.plexAllowsDeletion(k.o("input").toString())))
        }
        c.list("jellyfinUser").forEach { k ->
            check(fail, "jellyfinUser/${k.s("name")}", k["expect"], access(DeletePlanner.jellyfinAccess(kind(k), k.o("input").toString())))
        }
        c.list("reason").forEach { k ->
            val ids = (k["libraryIds"] as? JsonArray)?.map { it.jsonPrimitive.content }
            val got = DeletePlanner.reasonFor(accessOf(k.o("access")), ids)
            check(fail, "reason/${k.s("name")}", k["expect"], got?.let { JsonPrimitive(it.wire) } ?: JsonNull)
        }
        c.list("offer").forEach { k ->
            val got = DeletePlanner.mayOffer((k["access"] as? JsonObject)?.let(::accessOf), k.s("libraryId"))
            check(fail, "offer/${k.s("name")}", k["expect"], JsonPrimitive(got))
        }
        c.list("plan").forEach { k ->
            val copies = k.list("copies").map { o -> DeleteCopy(item(o), o.s("reason")?.let(::reasonOf)) }
            val ticked = k.strings("ticked").map { r -> copies.first { it.item.id == r }.item.key }.toSet()
            val got = DeletePlanner.plan(copies, ticked).map { st ->
                buildJsonObject {
                    put("server", serverKey(st.target.server))
                    put("ref", st.target.id)
                    when (st) {
                        is DeleteStep.Delete -> put("step", "delete")
                        is DeleteStep.Skip -> { put("step", "skip"); put("reason", st.reason.wire) }
                    }
                }
            }
            check(fail, "plan/${k.s("name")}", k["expect"], JsonArray(got))
        }
        c.list("label").forEach { k -> check(fail, "label/${k["item"]}", k["expect"], JsonPrimitive(DeletePlanner.label(item(k.o("item"))))) }
        c.list("name").forEach { k -> check(fail, "name/${k["item"]}", k["expect"], JsonPrimitive(DeletePlanner.name(item(k.o("item"))))) }
        c.list("total").forEach { k ->
            check(fail, "total/${k.s("name")}", k["expect"], DeletePlanner.total(items(k.a("items")))?.let { JsonPrimitive(it) } ?: JsonNull)
        }
        c.list("filesNote").forEach { k ->
            check(fail, "filesNote/${k.s("name")}", k["expect"], DeletePlanner.filesNote(items(k.a("items")), items(k.a("kept")))?.let { JsonPrimitive(it) } ?: JsonNull)
        }
        c.list("summary").forEach { k ->
            val results = k.list("results").map { DeleteResult(MediaItem(SERVERS.getValue(it.s("server")!!), "x", MediaType.MOVIE, "X"), it.bool("ok")) }
            check(fail, "summary/${k["results"]}", k["expect"], JsonPrimitive(DeletePlanner.summary(results)))
        }
        c.list("message").forEach { k ->
            check(fail, "message/${k.s("reason")}/${k.s("kind")}", k["expect"], JsonPrimitive(DeletePlanner.message(reasonOf(k.s("reason")!!), kind(k))))
        }
        c.list("edit").forEach { k ->
            val titles = k.a("titles").map { g -> items(g.jsonArray).let { MergedTitle(it.first(), it) } }
            check(fail, "edit/${k.s("name")}", k["expect"], groups(DeleteEdit.applyAll(items(k.a("deleted")), titles)))
        }
    }

    @Test fun favorites() = topic("favorites") { c, fail ->
        fun book(a: JsonArray) = items(a).fold(FavoritesBook.EMPTY) { b, i -> b.withServer(i.server, b.items.filter { it.server == i.server } + i) }
        c.list("ratingKey").forEach { k ->
            check(fail, "ratingKey/${k.s("guid")}", k["expect"], FavoritesPlan.plexRatingKey(k.s("guid"))?.let { JsonPrimitive(it) } ?: JsonNull)
        }
        c.list("targets").forEach { k ->
            val participating = k.strings("participating").map { FavoritesPlan.serverKey(SERVERS.getValue(it)) }.toSet()
            val got = FavoritesPlan.targets(items(k.a("copies")), participating).map { t ->
                buildJsonObject {
                    put("ref", t.item.id)
                    put("server", serverKey(t.item.server))
                    t.skip?.let { put("skip", it.wire) }
                }
            }
            check(fail, "targets/${k.s("name")}", k["expect"], JsonArray(got))
        }
        c.list("favorite").forEach { k ->
            check(fail, "favorite/${k.s("name")}", k["expect"], JsonPrimitive(book(k.a("book")).isFavorite(item(k.o("item")))))
        }
        c.list("toggle").forEach { k ->
            val b = k.list("steps").fold(book(k.a("book"))) { b, st -> b.set(item(st.o("item")), st.bool("on")) }
            check(fail, "toggle/${k.s("name")}", k["expect"], JsonArray(b.items.map { "${serverKey(it.server)}/${it.id}" }.sorted().map { JsonPrimitive(it) }))
        }
        c.list("titles").forEach { k ->
            check(fail, "titles/${k.s("name")}", k["expect"], groups(book(k.a("book")).titles()))
        }
        c.list("message").forEach { k ->
            val kinds = k.strings("failed").map { ServerKind.valueOf(it.uppercase()) }
            check(fail, "message/${k.strings("failed")}", k["expect"], FavoritesPlan.failureMessage(kinds)?.let { JsonPrimitive(it) } ?: JsonNull)
        }
    }

    private fun reasonOf(wire: String) = DeleteReason.entries.first { it.wire == wire }

    private fun accessOf(o: JsonObject): DeleteAccess = when (o.s("access")) {
        "everywhere" -> DeleteAccess.Everywhere
        "folders" -> DeleteAccess.Folders(o.strings("folders").toSet())
        else -> DeleteAccess.Denied(reasonOf(o.s("reason")!!))
    }

    private fun access(a: DeleteAccess): JsonElement = buildJsonObject {
        when (a) {
            DeleteAccess.Everywhere -> put("access", "everywhere")
            is DeleteAccess.Folders -> { put("access", "folders"); put("folders", JsonArray(a.ids.sorted().map { JsonPrimitive(it) })) }
            is DeleteAccess.Denied -> { put("access", "denied"); put("reason", a.reason.wire) }
        }
    }

    // ── helpers ─────────────────────────────────────────────────────────────────────────

    private fun upNext(k: JsonObject, fail: (String) -> Unit) {
        val inProgress = (k["inProgressPerServer"] as? JsonArray)?.let { perServer(it) }.orEmpty()
        check(fail, "upNext/${k.s("name")}", k["expect"], groups(HomeRowsBuilder.upNext(perServer(k.a("perServer")), inProgress, limit(k))))
    }

    private fun limit(k: JsonObject) = k.l("limit")?.toInt() ?: HomeRowsBuilder.ROW_LIMIT

    private fun topic(name: String, run: (JsonObject, (String) -> Unit) -> Unit) {
        val c = Json.parseToJsonElement(File(casesDir(), "$name.json").readText()).jsonObject
        val failures = ArrayList<String>()
        run(c) { failures += it }
        assertEquals("spec/cases/$name.json", emptyList<String>(), failures)
    }

    private fun check(fail: (String) -> Unit, name: String, expected: JsonElement?, got: JsonElement) {
        if ((expected ?: JsonNull) != got) fail("$name: expected $expected, got $got")
    }

    private fun groups(titles: List<MergedTitle>): JsonElement =
        JsonArray(titles.map { t -> JsonArray(t.versions.map { JsonPrimitive(it.id) }) })

    private fun idsOf(o: JsonObject, key: String = "ids"): ExternalIds =
        (o[key] as? JsonObject).let { ExternalIds(it?.s("imdb"), it?.s("tmdb"), it?.s("tvdb")) }

    private fun serverKey(s: Server) = "${s.kind.name.lowercase()}:${s.id}"

    private fun typeName(t: MediaType) = when (t) {
        MediaType.MOVIE -> "movie"; MediaType.SERIES -> "show"; MediaType.SEASON -> "season"
        MediaType.EPISODE -> "episode"; MediaType.COLLECTION -> "collection"; MediaType.OTHER -> "other"; MediaType.CHANNEL -> "channel"
    }

    /** A candidate as the cases write it: null fields left out; [withRef] = compare the ref (Plex guid). */
    private fun candidate(c: MatchCandidate, withRef: Boolean): JsonElement = buildJsonObject {
        put("name", c.name)
        c.year?.let { put("year", it) }
        c.overview?.let { put("overview", it) }
        c.posterUrl?.let { put("poster", it) }
        put("source", c.source)
        put("ids", ids(c.ids))
        if (withRef) put("ref", c.ref)
    }

    private fun ids(e: ExternalIds): JsonElement = JsonObject(buildMap {
        e.imdb?.let { put("imdb", JsonPrimitive(it)) }
        e.tmdb?.let { put("tmdb", JsonPrimitive(it)) }
        e.tvdb?.let { put("tvdb", JsonPrimitive(it)) }
    })

    private fun <T> index(list: List<T>, picked: T?): JsonElement =
        picked?.let { p -> JsonPrimitive(list.indexOfFirst { it === p }) } ?: JsonNull

    private fun perServer(a: JsonArray) = a.map { items(it.jsonArray) }
    private fun items(a: JsonArray) = a.map { item(it.jsonObject) }

    private fun item(o: JsonObject): MediaItem {
        val ids = o["ids"] as? JsonObject
        return MediaItem(
            server = SERVERS.getValue(o.s("server")!!),
            id = o.s("ref")!!,
            type = when (o.s("type") ?: "movie") {
                "movie" -> MediaType.MOVIE; "show" -> MediaType.SERIES; "season" -> MediaType.SEASON
                "episode" -> MediaType.EPISODE; "collection" -> MediaType.COLLECTION; else -> MediaType.OTHER
            },
            title = o.s("title") ?: "",
            year = o.l("year")?.toInt(),
            ids = ExternalIds(ids?.s("imdb"), ids?.s("tmdb"), ids?.s("tvdb")),
            resumePositionMs = o.l("resumeMs") ?: 0L,
            played = o.bool("played"),
            lastPlayedAtMs = o.l("lastPlayedAt"),
            addedAtMs = o.l("addedAt"),
            releaseDate = o.s("releaseDate"),
            seriesTitle = o.s("seriesTitle"),
            seriesId = o.s("seriesRef"),
            seasonId = o.s("seasonRef"),
            versions = o.list("files").map(::version).ifEmpty { listOfNotNull((o["version"] as? JsonObject)?.let { version(it) }) },
            seasonNumber = o.l("season")?.toInt(),
            episodeNumber = o.l("episode")?.toInt(),
            episodeNumberEnd = o.l("episodeEnd")?.toInt(),
            durationMs = o.l("durationMs"),
            plexGuid = o.s("plexGuid"),
            sortTitle = o.s("sortTitle"),
            unwatchedCount = o.l("unwatched")?.toInt(),
        )
    }

    private fun version(o: JsonObject) = MediaVersion(
        linked = o.bool("linked"),
        resolution = o.s("resolution"), hdr = o.s("hdr"), audio = o.s("audio"), container = o.s("container"), sizeBytes = o.l("sizeBytes"),
        id = o.s("id"), name = o.s("name"), height = o.l("height")?.toInt(), bitrateKbps = o.l("bitrateKbps")?.toInt(), durationMs = o.l("durationMs"),
    )

    private fun audio(o: JsonObject, i: Int) = AudioTrack(
        id = "$i", ordinal = i, codec = o.s("codec") ?: "aac", channels = o.l("channels")?.toInt(), language = o.s("language"), title = o.s("title"),
        isDefault = o.bool("isDefault"), isSelected = o.bool("isSelected"),
    )

    private fun subtitle(o: JsonObject, i: Int) = SubtitleTrack(
        id = "$i", ordinal = i, codec = o.s("codec") ?: "srt", language = o.s("language"), title = o.s("title"),
        isDefault = o.bool("isDefault"), isForced = o.bool("isForced"), isHearingImpaired = o.bool("isHearingImpaired"), isSelected = o.bool("isSelected"),
    )

    private fun JsonObject.o(k: String) = getValue(k).jsonObject
    private fun JsonObject.a(k: String) = getValue(k).jsonArray
    private fun JsonObject.list(k: String) = (this[k] as? JsonArray).orEmpty().map { it.jsonObject }
    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.l(k: String) = (this[k] as? JsonPrimitive)?.longOrNull
    private fun JsonObject.bool(k: String) = (this[k] as? JsonPrimitive)?.booleanOrNull ?: false
    private fun JsonObject.strings(k: String) = (this[k] as? JsonArray).orEmpty().map { it.jsonPrimitive.content }

    private fun casesDir(): File {
        var d: File? = File("").absoluteFile
        while (d != null && !File(d, "settings.gradle.kts").exists()) d = d.parentFile
        val dir = File(d ?: error("repo root not found"), "spec/cases")
        assertTrue("spec/cases missing at $dir", dir.isDirectory)
        return dir
    }

    private companion object {
        val TOPICS = listOf("cleartext-hosts", "title-identity", "title-normalisation", "provider-ids", "resume", "tracks", "version-ranking", "seek-ramp", "home-rows", "identify", "progress-sync", "delete", "episode-shelf", "title-logo", "similar", "favorites", "server-marks", "season-tabs", "server-offline", "sleep-timer", "missing-episodes", "playback-speed", "tap-seek", "theme-music", "weather", "subtitle-search", "home-load-window", "server-auth", "title-meta", "cast-stream", "quick-connect-approve", "recent-servers", "requests", "subtitle-timing", "kids", "live-guide", "live-tuner", "watch-together", "music-merge", "music-queue", "music-lyrics", "music-saved", "music-contrast", "music-failures", "music-folders", "mini-player", "now-row", "nav-sound", "phone-swipes", "screensaver", "playable-files", "seek-glide", "update-notice", "show-language", "still-watching", "player-quality", "extras", "library-filters", "profiles", "time-zone", "music-songs")
        val SERVERS = mapOf(
            "plex:p" to Server(ServerKind.PLEX, "p", "Plex"),
            "plex:q" to Server(ServerKind.PLEX, "q", "Plex 2"),
            "jellyfin:j" to Server(ServerKind.JELLYFIN, "j", "Jellyfin"),
            "emby:e" to Server(ServerKind.EMBY, "e", "Emby"),
        )
    }
}
