package com.ribin.lumenplay.core.music

import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.net.HttpStatusException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.float
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.longOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException

/** `spec/cases/music-*.json` and `mini-player.json`, `now-row.json`, `phone-swipes.json`, shared with the web app (tv/web/test/musicSpec.test.ts). */
class MusicSpecCasesTest {
    private val zero: () -> Double = { 0.0 }

    // ---- folders ----
    private val folders = load("music-folders")
    private fun at(id: String) = MusicRef(ServerKind.JELLYFIN, "s", id)
    private fun track(id: String) = Track(listOf(at(id)), id, "A", "B", 1000)

    @Test fun fileName() = folders.a("fileName").map { it.jsonArray }.forEach { assertEquals(it[1].s(), Folders.fileName(it[0].s()!!)) }
    @Test fun order() = each(folders, "order") { k -> assertEquals(k.name, k.a("expect").map { it.s() }, Folders.byName(k.a("in").map { it.s()!! }) { it }) }
    @Test fun arrange() = each(folders, "arrange") { k ->
        val l = Folders.arrange(
            at(k.s("id")!!), k.s("base"), k.a("folders").map { it.jsonArray }.map { Folder(at(it[0].s()!!), it[1].s()!!) },
            k.a("songs").map { it.jsonArray }.map { FolderPart.Song(track(it[0].s()!!), it[1].s()) },
        )
        assertEquals(k.name, k.a("expect").map { e -> e.jsonArray.map { it.s() } }, listOf(l.folders.map { "${it.ref.id}=${it.title}" }, l.songs.map { it.title }))
    }
    @Test fun path() = folders.a("path").map { it.jsonObject }.forEach { k ->
        val trail = k.a("trail").map { it.s()!! }
        val got = Folders.path(trail)
        assertEquals(k.s("expect"), got.joinToString(" / ") { it.title })
        for (c in got) if ((c.depth ?: 0) > 0) assertEquals(trail[c.depth!! - 1], c.title)
    }
    @Test fun roots() = each(folders, "roots") { k ->
        val got = Folders.roots(k.a("servers").mapIndexed { i, s ->
            val (kind, name, libs) = s.jsonArray
            Server(kind(kind.s()!!), "$i", name.s()!!) to if (libs is JsonNull) null else libs.jsonArray.map { Folder(at(it.s()!!), it.s()!!) }
        })
        assertEquals(k.name, k.a("expect").map { it.s() }, got.map { "${it.title}|${it.sub.orEmpty()}" })
    }
    @Test fun collect() = each(folders, "collect") { k ->
        val tree = k.o("tree")
        suspend fun read(f: MusicRef): Level {
            val n = tree.getValue(f.id) as? JsonArray ?: throw IOException("down")
            return Level(n[0].jsonArray.map { Folder(at(it.s()!!), it.s()!!) }, n[1].s()!!.map { track("$it") })
        }
        runTest {
            val want = k.s("expect")
            val got = runCatching { Folders.collect(at("r"), k.i("cap")!!, read = ::read) }
            if (want == null) { assertTrue(k.name, got.isFailure); return@runTest }
            assertEquals(k.name, want to k.getValue("more").jsonPrimitive.boolean, got.getOrThrow().songs.joinToString("") { it.title } to got.getOrThrow().more)
            if (!got.getOrThrow().more) assertEquals(k.name, want.toList().sorted(), Folders.collect(at("r"), k.i("cap")!!, zero, ::read).songs.map { it.title[0] }.sorted())
        }
    }
    @Test fun words() = folders.a("words").map { it.jsonObject }.forEach { k ->
        val code = k.i("status")!!
        assertEquals(k.s("expect"), Folders.failWords(if (code == 0) IOException("x") else HttpStatusException(code, "")))
    }

    // ---- merge ----
    private val merge = load("music-merge")

    private fun ref(s: String) = MusicRef(kind(s.substringBefore(':')), "s", s.substringAfter(':'))
    private fun kind(s: String) = ServerKind.valueOf(s.uppercase())
    private fun item(o: JsonObject): MusicItem {
        val refs = listOf(ref(o.s("ref")!!))
        val title = o.s("title")!!
        return when (o.s("type") ?: "album") {
            "artist" -> Artist(refs, title)
            "playlist" -> Playlist(refs, title)
            else -> Album(refs, title, o.s("artist").orEmpty(), year = o.i("year"), tracks = o.i("tracks"))
        }
    }

    @Test fun same() = each(merge, "same") { k ->
        val a = item(k.o("a")); val b = item(k.o("b"))
        assertEquals(k.name, List(2) { k.getValue("expect").jsonPrimitive.boolean }, listOf(MusicMerge.same(a, b), MusicMerge.same(b, a)))
    }

    @Test fun songs() = each(merge, "songs") { k ->
        val got = MusicMerge.songs(k.a("songs").map { it.jsonArray }.map { song(it[1].s()!!, listOf(ref(it[0].s()!!)), it[2].jsonPrimitive.long) })
        assertEquals(k.name, k.a("expect").map { it.s() }, got.map { "${it.title}:${it.refs.size}" })
    }

    @Test fun pair() = each(merge, "pair") { k ->
        fun t(a: JsonArray) = song(a[0].s()!!, ms = a[1].jsonPrimitive.long).copy(disc = a[2].jsonPrimitive.intOrNull, index = a[3].jsonPrimitive.intOrNull)
        val other = k.a("other").map { t(it.jsonArray) }
        assertEquals(k.name, k.i("expect"), MusicMerge.pairOf(t(k.a("song")), other)?.let { hit -> other.indexOfFirst { it === hit } })
    }

    @Test fun onAlbum() = merge.a("onAlbum").map { it.jsonArray }.forEach { assertEquals(it.toString(), it[2].jsonPrimitive.boolean, MusicMerge.onAlbum(it[0].s()!!, it[1].s()!!)) }
    @Test fun sortName() = merge.a("sortName").map { it.jsonArray }.forEach { assertEquals(it[1].s(), MusicMerge.sortName(it[0].s()!!)) }

    @Test fun list() = each(merge, "list") { k ->
        val size = k.i("size")!!
        val l = MergedList(k.a("servers").mapIndexed { i, all ->
            { start: Int, n: Int ->
                if (all is JsonNull) throw IOException("down")
                val t = all.jsonArray.map { it.s()!! }
                MusicPage(t.drop(start).take(n).map { Album(listOf(MusicRef(ServerKind.entries[i], "s", it)), it, "N") }, (start + n).takeIf { it < t.size })
            }
        }, size)
        val got = ArrayList<String>()
        runTest { while (!l.done) { l.more(); got += l.items.joinToString("") { it.title } } }
        assertEquals(k.name, k.a("expect").map { it.s() }, got)
        assertEquals(k.name, k.a("copies").map { it.jsonPrimitive.int }, l.items.map { it.refs.size })
        assertEquals(k.name, k["failed"]?.jsonPrimitive?.boolean ?: false, l.failed)
    }

    // ---- queue ----
    @Test fun queue() = each(load("music-queue"), "cases") { k ->
        var q = PlayQueue()
        for (step in k.a("steps").map { it.jsonArray }) {
            val a = step.getOrNull(1)
            val b = step.getOrNull(2)
            q = when (val op = step[0].s()) {
                "load" -> q.load(songsOf(a!!.s()!!), b!!.jsonPrimitive.intOrNull, step[3].jsonPrimitive.boolean, rnd = zero)
                "shuffle" -> q.withShuffle(a!!.jsonPrimitive.boolean, zero)
                "repeat" -> q.cycleRepeat()
                "insert" -> q.insert(songsOf(a!!.s()!!), b!!.jsonPrimitive.boolean)
                "move" -> q.move(a!!.jsonPrimitive.int, b!!.jsonPrimitive.int)
                "next" -> q.move(a!!.jsonPrimitive.int, q.afterCurrent(a.jsonPrimitive.int))
                "remove" -> q.remove(a!!.jsonPrimitive.int)
                "only" -> q.keepOnly { it.id in a!!.s()!! }?.queue ?: PlayQueue()
                else -> error("$op")
            }
        }
        assertEquals(k.name, "${k.s("expect")}@${k.i("at")}", "${names(q)}@${q.at}")
        if ("ended" in k) assertEquals(k.name, k.i("ended"), q.nextAt(true))
        if ("after" in k) assertEquals(k.name, k.i("after"), q.nextAt(false))
        if ("before" in k) assertEquals(k.name, k.i("before"), q.prevAt())
    }

    // ---- songs, shuffle all ----
    private val long = load("music-songs")
    private fun JsonElement.n() = jsonPrimitive.int

    @Test fun songPages() = each(long, "pages") { k ->
        val asked = ArrayList<Int>()
        var now = 0L
        val size = k.i("size")!!
        val p = SongPages<Int>(size, k.i("keep")!!, { now }) { asked += it }
        for (st in k.a("steps").map { it.jsonArray }) {
            val a = st[1].n()
            when (st[0].s()) {
                "want" -> p.want(a, st[2].n())
                "got" -> p.got(a, (a * size until minOf((a + 1) * size, st[2].n())).toList(), st[2].n())
                "lost" -> p.lost(a)
                else -> now += a
            }
        }
        assertEquals(k.name, k.a("asked").map { it.n() }, asked)
        k["has"]?.jsonArray?.forEach { assertEquals(k.name, it.n(), p[it.n()]) }
        k["hasNot"]?.jsonArray?.forEach { assertNull(k.name, p[it.n()]) }
        if ("total" in k) assertEquals(k.name, k.i("total"), p.total)
        assertEquals(k.name, "down" in k, p.down)
    }

    private fun sort(k: JsonObject) = TitleSort.valueOf(k.s("names")!!.uppercase())
    private fun where(all: List<String>, before: (String) -> Boolean): Pair<Int, Int> {
        var asked = 0
        var at = -1
        runTest { at = com.ribin.lumenplay.core.library.LetterJump.startOf({ s, n -> asked++; all.drop(s).take(n) to all.size }, before) }
        return at to asked
    }
    @Test fun songLetters() = each(long, "letters") { k ->
        for ((l, at) in k.o("at")) assertEquals("${k.name} $l", at.n(), where(k.a("titles").map { it.s()!! }) { sort(k).beforeLetter(it, l) }.first)
    }
    @Test fun songLettersFar() {
        val k = long.o("far")
        val (at, asked) = where(('A'..'Z').flatMap { l -> List(k.i("each")!!) { "$l ${it.toString().padStart(5, '0')}" } }) { TitleSort.PLAIN.beforeLetter(it, k.s("letter")!!) }
        assertEquals(k.i("expect"), at)
        assertTrue("$asked", asked <= k.i("requests")!!)
    }
    @Test fun songTitles() = each(long, "titles") { k -> assertEquals(k.name, k.i("expect"), where(k.a("titles").map { it.s()!! }) { sort(k).before(it, k.s("title")!!) }.first) }

    @Test fun songMix() = each(long, "mix") { k ->
        fun on(i: Int, s: String) = s.map { song(it.toString(), listOf(MusicRef(ServerKind.entries[i], "s", it.toString()))) }
        val shelves = k.a("shelves").map { it.jsonArray }
        val m = SongMix()
        m.shelves(shelves.indices.map { MusicRef(ServerKind.entries[it], "s", "1") })
        shelves.forEachIndexed { i, (s, total) -> total.jsonPrimitive.intOrNull?.let { m.offer(i, on(i, s.s()!!), it) } }
        val rnd = k.a("rnd").map { it.jsonPrimitive.content.toDouble() }
        var r = 0
        val next = { rnd[minOf(r++, rnd.lastIndex)] }
        val got = ArrayList(m.take(k.i("take")!!, next))
        k.s("back")?.let { b -> m.back(got.filter { it.title in b }) }
        k.s("again")?.let { b -> m.again(got.filter { it.title in b }) }
        k["more"]?.jsonArray?.map { it.jsonArray }?.forEach { (i, s, total) -> m.offer(i.n(), on(i.n(), s.s()!!), total.n()) }
        if ("more" in k) got += m.take(k.i("then") ?: k.i("take")!!, next)
        assertEquals(k.name, k.s("expect"), got.joinToString("") { it.title })
        assertEquals(k.name, k.a("left").map { it.n() }, shelves.indices.map(m::left))
        k["dry"]?.jsonArray?.let { d -> assertEquals(k.name, d.map { it.n() }, m.dry()) }
    }

    @Test fun songFeed() = each(long, "feed") { k ->
        val (s, at, mix) = k.a("start")
        val random = mix.jsonPrimitive.boolean
        val all = songsOf(s.s()!!)
        var q = PlayQueue().loadFed(all, at.n(), Feed(random, if (random) null else ref("plex:1"), next = if (random) -1 else all.size), if (random) -1 else 0)
        for (st in k.a("steps").map { it.jsonArray }) {
            val a = st[1]
            q = when (val op = st[0].s()) {
                "top" -> q.feed!!.let { f -> songsOf(a.s()!!).let { q.topUp(it, if (f.mix) f else f.copy(next = f.next + it.size), if (f.mix) -1 else f.next) } }
                "shuffle" -> q.withShuffle(a.jsonPrimitive.boolean, zero)
                "insert" -> q.insert(songsOf(a.s()!!), st[2].jsonPrimitive.boolean)
                "move" -> q.move(a.n(), st[2].n())
                "at" -> q.copy(at = a.n())
                "load" -> q.load(songsOf(a.s()!!), st[2].n(), false)
                else -> error("$op")
            }
        }
        assertEquals(k.name, "${k.s("expect")}@${k.i("at")}", "${names(q)}@${q.at}")
        if ("next" in k) assertEquals(k.name, k.i("next"), q.feed?.next)
        if ("stale" in k) assertEquals(k.name, k.getValue("stale").jsonPrimitive.boolean, q.feed!!.stale)
        val back = SavedQueue.read(SavedQueue.write(q, 0, "S", both), null, both)!!.queue
        assertEquals(k.name, listOf(names(q), q.at, q.feed, q.entries.map { it.fed }), listOf(names(back), back.at, back.feed, back.entries.map { it.fed }))
    }

    // ---- lyrics ----
    private val lyrics = load("music-lyrics")
    private fun flat(l: Lyrics?) = if (l == null) "none" else "${if (l.timed) "timed" else "plain"} ${l.lines.joinToString("|") { "${it.at}:${it.text}" }}"

    @Test fun lyricsText() = each(lyrics, "text") { k -> assertEquals(k.name, k.s("expect"), flat(LyricsParser.fromText(k.s("in")!!))) }
    @Test fun lyricsJellyfin() = each(lyrics, "jellyfin") { k -> assertEquals(k.name, k.s("expect"), flat(LyricsParser.fromJellyfin(k.o("in").toString()))) }
    @Test fun lyricsPlex() = each(lyrics, "plex") { k -> assertEquals(k.name, k.s("expect"), flat(LyricsParser.fromPlex(k.s("in")!!))) }
    @Test fun lyricsFollow() = each(lyrics, "follow") { k ->
        val l = LyricsParser.fromText(k.s("text")!!)!!
        val at = k.a("at").map { it.jsonPrimitive.long }
        assertEquals(k.name, k.a("line").map { it.jsonPrimitive.int }, at.map(l::lineAt))
        assertEquals(k.name, k.a("next").map { it.jsonPrimitive.longOrNull }, at.map(l::untilNext))
    }

    // ---- saved ----
    private fun owners(o: JsonObject) = listOf("plex", "jellyfin").mapNotNull { k -> o.s(k)?.let { MusicOwner(kind(k), "s", it) } }
    private val both = listOf(MusicOwner(ServerKind.PLEX, "s", "ann"), MusicOwner(ServerKind.JELLYFIN, "s", "ann"))

    @Test fun saved() = each(load("music-saved"), "cases") { k ->
        val q = PlayQueue().load(songsOf(k.s("songs")!!), k.i("at"), k["shuffled"] != null, rnd = zero)
        val place = (k["place"] as? JsonArray)?.let { SavedQueue.writePlace(if (it[0].jsonPrimitive.boolean) "S" else "other", it[1].jsonPrimitive.int, it[2].jsonPrimitive.long) }
        val r = SavedQueue.read(SavedQueue.write(q, k.i("ms")!!.toLong(), "S", both), place, (k["users"] as? JsonObject)?.let(::owners) ?: both)
        if (k["expect"] is JsonNull) return@each assertNull(k.name, r)
        assertEquals(k.name, "${k.s("expect")}@${k.i("backAt")} ${k.i("backMs")} ${k["dropped"]}", r?.let { "${names(it.queue)}@${it.queue.at} ${it.positionMs} ${it.dropped}" })
        k.s("unshuffled")?.let { assertEquals(k.name, it, names(r!!.queue.withShuffle(false))) }
    }

    @Test fun savedCut() = load("music-saved").a("cut").map { c -> c.jsonArray.map { it.jsonPrimitive.int } }.forEach { (all, at, first) ->
        val r = SavedQueue.read(SavedQueue.write(PlayQueue().load(List(all) { song("t$it") }, at), 0, "S", both), null, both)!!
        assertEquals("$all/$at", listOf("t$first", minOf(all, 500), at - first), listOf(r.queue.entries[0].track.title, r.queue.entries.size, r.queue.at))
    }

    // ---- contrast ----
    @Test fun contrast() = load("music-contrast").a("cases").map { it.jsonObject }.forEach { k ->
        fun hex(key: String) = k.s(key)!!.drop(1).toInt(16)
        assertEquals(k.s("cover"), listOf(hex("glow"), hex("bar")).map(Int::toHexString), listOf(CoverContrast.tame(hex("cover"), CoverContrast.GLOW), CoverContrast.tame(hex("cover"), CoverContrast.BAR)).map(Int::toHexString))
        assertTrue(CoverContrast.onGround(hex("glow"), CoverContrast.GLOW) > 4.5 && CoverContrast.onGround(hex("bar"), CoverContrast.BAR) > 4.5)
    }

    @Test fun cardColour() = each(load("music-contrast"), "cards") { k ->
        val inks = k.o("inks")
        val zoom = k["zoom"]?.jsonPrimitive?.int ?: 1
        val tile = k["tile"]?.jsonPrimitive?.int ?: 1
        val rows = List(tile) { k.a("rows").map { r -> r.s()!!.repeat(tile).flatMap { c -> List(zoom) { inks.s("$c")!!.drop(1).toInt(16) } } } }.flatten().flatMap { r -> List(zoom) { r } }
        val got = CoverContrast.card(rows.flatten().toIntArray(), rows[0].size, rows.size)
        assertEquals(k.name, k.s("expect"), "#%06x".format(got))
        assertTrue(k.name, CoverContrast.onGround(got, CoverContrast.CARD) > 4.5)
    }

    // ---- Back and the mini player ----
    @Test fun miniPlayer() = each(load("mini-player"), "cases") { k ->
        fun b(key: String) = k[key]?.jsonPrimitive?.boolean ?: false
        assertEquals(k.name, k.s("expect"), MiniPlayerBack.to(b("tab"), b("shown"), b("held"), b("open"), b("row"), b("inRow")).name.lowercase())
    }

    // ---- the "Now playing" row ----
    @Test fun nowRow() {
        val all = load("now-row")
        fun rule(section: String, run: (JsonObject) -> Any) = each(all, section) { assertEquals("$section: ${it.name}", it.s("expect"), run(it).toString()) }
        fun JsonObject.b(key: String) = getValue(key).jsonPrimitive.boolean
        rule("shows") { NowRow.shows(it.b("tv"), it.b("forYou"), it.b("song")) }
        rule("onScreen") { NowRow.onScreen(it.i("top")!!, it.i("height")!!, it.i("scroll")!!, it.i("view")!!) }
        rule("mini") { NowRow.mini(it.b("song"), it.b("room"), it.b("row")) }
        rule("still") { NowRow.still(it.b("below"), it.b("scrolled"), it.b("seen")) }
        each(all, "count") { assertEquals(it.name, it.i("expect"), NowRow.count(it.i("loaded")!!, it.b("endless"))) }
        rule("words") { NowRow.words(it.i("at")!!, it.i("count"), it.s("next")!!) }
        rule("asks") { NowRow.asks(it.b("row"), it.b("asked")) }
        rule("moves") { NowRow.moves(it.i("was")!!, it.i("now")!!, it.b("jumped")).name.lowercase() }
        rule("large") { NowRow.large(it["timed"]?.jsonPrimitive?.booleanOrNull, NowRow.Large.valueOf(it.s("was")!!.uppercase()), it.b("waited")).name.lowercase() }
        each(all, "lines") { k ->
            val l = k.s("text")?.let(LyricsParser::fromText)
            assertEquals(k.name, k.a("expect").map { p -> p.jsonArray.map { it.s() } }, k.a("at").map { NowRow.lines(l, it.s()!!.toLong()).toList() })
        }
    }

    // ---- by finger ----
    private val swipes = load("phone-swipes")
    private fun JsonObject.f(k: String) = getValue(k).jsonPrimitive.float
    private fun JsonObject.pairOf(k: String) = a(k).map { it.jsonPrimitive.float }
    private fun JsonObject.there(k: String) = s("there") == "both" || s("there") == k

    @Test fun swipeAxis() = each(swipes, "axis") { k -> val (x, y) = k.pairOf("move"); assertEquals(k.name, k.s("expect"), PhoneSwipes.axis(x, y)?.name?.lowercase()) }
    @Test fun swipeEdge() = each(swipes, "edge") { k -> val (x, w) = k.pairOf("at"); assertEquals(k.name, k.getValue("expect").jsonPrimitive.boolean, PhoneSwipes.atEdge(x, w)) }
    @Test fun swipeNeighbour() = each(swipes, "neighbour") { k ->
        val q = PlayQueue().load(songsOf(k.s("songs")!!), k.i("at")!!.coerceAtLeast(0), false).copy(repeat = Repeat.valueOf(k.s("repeat")!!.uppercase()))
        assertEquals(k.name, listOf(k.i("at"), k.i("next"), k.i("previous")), listOf(q.at, PhoneSwipes.neighbour(q, 1), PhoneSwipes.neighbour(q, -1)))
    }
    @Test fun swipeCover() = each(swipes, "cover") { k -> assertEquals(k.name, k.i("expect"), PhoneSwipes.cover(k.f("dx"), k.f("speed"), k.f("width"), k.there("next"), k.there("previous"))) }
    @Test fun swipePull() = each(swipes, "pull") { k -> assertEquals(k.name, k.f("expect"), PhoneSwipes.pull(k.f("offset"), k.f("width"), k.there("next"), k.there("previous")), 0.01f) }
    @Test fun swipeBar() = each(swipes, "bar") { k -> assertEquals(k.name, k.getValue("expect").jsonPrimitive.boolean, PhoneSwipes.opens(k.f("dy"), k.f("speed"))) }
    @Test fun swipeFollow() = each(swipes, "follow") { k -> assertEquals(k.name, k.f("expect"), PhoneSwipes.follow(k.f("dy"), k.f("travel")), 0.001f) }

    // ---- a song that names nobody ----
    @Test fun byline() {
        val album = Album(listOf(MusicRef(ServerKind.PLEX, "s", "al")), "B", "The Band", MusicRef(ServerKind.PLEX, "s", "ar"), null, null, null)
        val blank = song("x").copy(artist = " ")
        assertEquals("", MusicText.by(blank))
        assertEquals("", MusicText.subtitle(album.copy(artist = "  ")))
        assertEquals(listOf("The Band", "A"), MusicText.credited(listOf(blank, song("y")), album).map { it.artist })
        assertEquals("ar", MusicText.credited(listOf(blank), album)[0].artistRef?.id)
        assertEquals(" ", MusicText.credited(listOf(blank), album.copy(artist = ""))[0].artist)
    }

    private fun song(title: String, refs: List<MusicRef> = listOf(MusicRef(if (title[0].isUpperCase()) ServerKind.JELLYFIN else ServerKind.PLEX, "s", title)), ms: Long = 100_000) =
        Track(refs, title, "A", "B", ms)
    private fun songsOf(s: String) = s.map { song(it.toString()) }
    private fun names(q: PlayQueue) = q.entries.joinToString("") { it.track.title }

    private fun each(o: JsonObject, section: String, run: (JsonObject) -> Unit) = o.a(section).forEach { run(it.jsonObject) }
    private val JsonObject.name get() = s("name")
    private fun JsonObject.o(k: String) = getValue(k).jsonObject
    private fun JsonObject.a(k: String) = getValue(k).jsonArray
    private fun JsonObject.s(k: String) = this[k]?.s()
    private fun JsonObject.i(k: String) = this[k]?.jsonPrimitive?.intOrNull
    private fun JsonElement.s() = jsonPrimitive.contentOrNull

    private fun load(topic: String): JsonObject {
        var d: File? = File("").absoluteFile
        while (d != null && !File(d, "settings.gradle.kts").exists()) d = d.parentFile
        return Json.parseToJsonElement(File(d, "spec/cases/$topic.json").readText()).jsonObject
    }
}
