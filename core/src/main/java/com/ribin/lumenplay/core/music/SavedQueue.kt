package com.ribin.lumenplay.core.music

import com.ribin.lumenplay.core.model.Artwork
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.util.Js
import com.ribin.lumenplay.core.util.arr
import com.ribin.lumenplay.core.util.int
import com.ribin.lumenplay.core.util.long
import com.ribin.lumenplay.core.util.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonArrayBuilder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonArray
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** A server and who is signed in there. */
data class MusicOwner(val kind: ServerKind, val serverId: String, val user: String) {
    val serverKey: String get() = "$kind:$serverId"
}

/**
 * The queue kept over a restart: what is written down and how it is read back. Only names, ids and
 * paths are kept, never an address or a sign-in. Each server is kept with its user, so nobody else gets
 * the queue. Web port: tv/web/src/music/saved.ts; shared cases: spec/cases/music-saved.json.
 */
object SavedQueue {
    const val MAX_SONGS = 500

    /** Of those, how many already played ones are kept at most. */
    private const val MAX_BEHIND = 100
    private const val VERSION = 1

    data class Restored(val queue: PlayQueue, val positionMs: Long, val stamp: String, /** Some songs were left out. */ val dropped: Boolean)

    /** Where the kept part of [q] starts: at most [MAX_SONGS] songs, around the playing one. */
    fun start(q: PlayQueue): Int = minOf(q.at - minOf(MAX_BEHIND, MAX_SONGS / 5), q.entries.size - MAX_SONGS).coerceAtLeast(0)

    /** [q] as text ([stamp] names this version of it); null = nothing worth keeping. */
    fun write(q: PlayQueue, positionMs: Long, stamp: String, owners: List<MusicOwner>): String? {
        val from = start(q)
        val entries = q.entries.drop(from).take(MAX_SONGS)
        if (entries.isEmpty() || q.at < 0) return null
        val servers = ArrayList<MusicOwner>()
        fun ref(r: MusicRef?): JsonElement {
            val o = r?.let { owners.firstOrNull { x -> x.kind == it.kind && x.serverId == it.serverId } } ?: return JsonNull
            if (o !in servers) servers += o
            return buildJsonArray { add(servers.indexOf(o)); add(r.id) }
        }
        val songs = buildJsonArray {
            for (e in entries) addJsonArray {
                val t = e.track
                addJsonArray { t.refs.map(::ref).filter { it !is JsonNull }.forEach(::add) }
                add(t.title); add(t.artist); add(t.album); add(t.durationMs)
                add(ref(t.albumRef)); add(ref(t.artistRef)); text(t.media)
                val p = t.pic
                if (p == null) add(JsonNull) else addJsonArray { add(p.serverKey); add(p.art.path); text(p.art.tag) }
                add(t.disc ?: 0); add(t.index ?: 0)
                e.fed.let { if (it == null) add(JsonNull) else add(it) }
            }
        }
        val begun = when (val f = q.from) { is QueueFrom.List -> ref(f.ref); QueueFrom.Favorites -> JsonPrimitive(FAVORITES); null -> JsonNull }
        val place = HashMap<Long, Int>().apply { entries.forEachIndexed { i, e -> put(e.id, i) } }
        return buildJsonObject {
            put("v", VERSION)
            put("stamp", stamp)
            put("at", q.at - from)
            put("ms", positionMs)
            put("shuffle", if (q.shuffle) 1 else 0)
            put("repeat", q.repeat.name)
            put("from", begun)
            q.feed?.let { f -> putJsonArray("feed") { add(if (f.mix) 1 else 0); add(ref(f.shelf)); add(f.order.name); add(f.next); add(if (f.stale) 1 else 0) } }
            if (q.shuffle) putJsonArray("order") { q.order.forEach { id -> place[id]?.let { add(it) } } }
            put("songs", songs)
            // (last: what is above may still name one)
            putJsonArray("servers") { servers.forEach { s -> addJsonObject { put("kind", s.kind.name); put("serverId", s.serverId); put("user", s.user) } } }
        }.toString()
    }

    private fun JsonArrayBuilder.text(s: String?) { if (s == null) add(JsonNull) else add(s) }

    /** Which song, and where in it: written often, so apart from the queue; [stamp] = the queue it belongs to. */
    fun writePlace(stamp: String, at: Int, ms: Long): String = buildJsonArray { add(stamp); add(at); add(ms) }.toString()

    /**
     * Read both back for [owners], the servers signed in and shown now; songs of any other are left
     * out. Null = nothing (left), or not readable.
     */
    fun read(text: String?, place: String?, owners: List<MusicOwner>): Restored? = runCatching {
        val o = Js.parseObject(text ?: return null)
        if (o.int("v") != VERSION) return null
        val servers = (o.arr("servers") ?: return null).map { s ->
            val kind = (s as? JsonObject)?.str("kind")
            owners.firstOrNull { it.kind.name == kind && it.serverId == s.str("serverId") && it.user == s.str("user").orEmpty() }
        }
        fun ref(r: JsonElement?): MusicRef? {
            val a = r as? JsonArray ?: return null
            val s = servers.getOrNull(num(a.getOrNull(0))?.toInt() ?: return null) ?: return null
            return MusicRef(s.kind, s.serverId, str(a.getOrNull(1)) ?: return null)
        }
        val stamp = o.str("stamp").orEmpty()
        var at = (o.int("at") ?: 0).coerceAtLeast(0)
        var ms = (o.long("ms") ?: 0).coerceAtLeast(0)
        runCatching { place?.let(Js::parseArray) }.getOrNull()?.let { p ->
            if (str(p.getOrNull(0)) == stamp) { at = (num(p.getOrNull(1)) ?: 0).toInt().coerceAtLeast(0); ms = (num(p.getOrNull(2)) ?: 0).coerceAtLeast(0) }
        }
        val made = (o.arr("songs") ?: return null).take(MAX_SONGS).map { row ->
            val r = row as? JsonArray ?: return@map null
            val refs = (r.getOrNull(0) as? JsonArray)?.mapNotNull(::ref).orEmpty()
            val title = str(r.getOrNull(1))
            if (refs.isEmpty() || title == null) return@map null
            QueueEntry(PlayQueue.newId(), Track(
                refs = refs, title = title, artist = str(r.getOrNull(2)).orEmpty(), album = str(r.getOrNull(3)).orEmpty(),
                durationMs = (num(r.getOrNull(4)) ?: 0).coerceAtLeast(0), albumRef = ref(r.getOrNull(5)), artistRef = ref(r.getOrNull(6)), media = str(r.getOrNull(7)),
                pic = (r.getOrNull(8) as? JsonArray)?.let { p -> str(p.getOrNull(0))?.let { k -> str(p.getOrNull(1))?.let { MusicPic(k, Artwork(it, str(p.getOrNull(2)))) } } },
                disc = num(r.getOrNull(9))?.toInt()?.takeIf { it > 0 }, index = num(r.getOrNull(10))?.toInt()?.takeIf { it > 0 },
            ), fed = num(r.getOrNull(11))?.toInt())
        }
        val entries = made.filterNotNull()
        if (entries.isEmpty()) return null
        val same = made.getOrNull(at)
        // its song is gone: the next one that is left, from its start
        val now = same ?: made.drop(at + 1).firstNotNullOfOrNull { it } ?: entries.first()
        val shuffle = o.int("shuffle") == 1
        val mixed = if (shuffle) o.arr("order").orEmpty().mapNotNull { i -> num(i)?.toInt()?.let(made::getOrNull)?.id } else emptyList()
        Restored(
            PlayQueue(
                entries, entries.indexOf(now), shuffle, Repeat.entries.firstOrNull { it.name == o.str("repeat") } ?: Repeat.OFF,
                (mixed + entries.map { it.id }).distinct(),
                if (o.str("from") == FAVORITES) QueueFrom.Favorites else ref(o["from"])?.let(QueueFrom::List),
                o.arr("feed")?.let { f ->
                    Feed(num(f.getOrNull(0)) == 1L, ref(f.getOrNull(1)), SongOrder.entries.firstOrNull { it.name == str(f.getOrNull(2)) } ?: SongOrder.TITLE, (num(f.getOrNull(3)) ?: -1).toInt().coerceAtLeast(-1), num(f.getOrNull(4)) == 1L)
                }?.takeIf { it.mix || it.shelf != null || it.next < 0 },
            ),
            positionMs = if (same != null && (same.track.durationMs == 0L || ms < same.track.durationMs - 1000)) ms else 0,
            stamp = stamp, dropped = entries.size < made.size,
        )
    }.getOrNull()

    private const val FAVORITES = "favorites"
    private fun str(e: JsonElement?): String? = (e as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull?.take(1000)?.takeIf { it.isNotEmpty() }
    private fun num(e: JsonElement?): Long? = (e as? JsonPrimitive)?.takeIf { it !is JsonNull }?.longOrNull
}
