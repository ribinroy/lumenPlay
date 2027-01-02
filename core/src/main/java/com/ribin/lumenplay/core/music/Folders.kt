package com.ribin.lumenplay.core.music

import com.ribin.lumenplay.core.library.label
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.net.HttpStatusException
import com.ribin.lumenplay.core.net.runSuspendCatching
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.text.Normalizer

/** A folder, or a music library ([sub] says more: its server). */
data class Folder(val ref: MusicRef, val title: String, val sub: String? = null)

/** What a folder shows: [folders], then [songs]; [cut] = there are more than are read. */
data class Level(val folders: List<Folder>, val songs: List<Track>, val cut: Boolean = false) {
    val isEmpty: Boolean get() = folders.isEmpty() && songs.isEmpty()
}

/** One page of a folder as its server lists it. */
class FolderPart(val folders: List<Folder>, val songs: List<Song>, val next: Int?, val total: Int? = null) {
    /** [path]: the song's file on the server, if it says so. */
    class Song(val track: Track, val path: String?)
}

/** A server's music as it lies there. All throw when it doesn't answer. */
interface MusicFolders {
    /** The music libraries this user can see. */
    suspend fun roots(): List<Folder>
    /** What lies directly in [ref] (a library or a folder), in the server's order. */
    suspend fun list(ref: MusicRef, start: Int, size: Int): FolderPart
    /** Only where [list] may name the songs of subfolders too: [ref]'s own path; null = it has none. */
    suspend fun where(ref: MusicRef): String? = null
    /** There too: what was listed last, for the subfolders in it. */
    val listings: Listings? get() = null
}

/** The last folders whose subfolders only show in their songs' paths, as listed: those open without asking again. */
class Listings(private val now: () -> Long = { System.nanoTime() / 1_000_000 }) {
    internal class Listing(val id: String, val base: String, val folders: List<Folder>, val songs: List<FolderPart.Song>, val cut: Boolean, val at: Long)
    private var kept = emptyList<Listing>()

    @Synchronized internal fun of(id: String): Listing? { kept = kept.filter { now() - it.at < FOR_MS }; return kept.firstOrNull { it.id == id } }
    @Synchronized internal fun keep(id: String, base: String, folders: List<Folder>, songs: List<FolderPart.Song>, cut: Boolean) {
        kept = (listOf(Listing(id, base, folders, songs, cut, now())) + kept.filter { it.id != id }).take(MAX)
    }
    @Synchronized internal fun drop(id: String) { kept = kept.filter { it.id != id } }

    private companion object {
        const val MAX = 2
        const val FOR_MS = 10 * 60_000L
    }
}

/**
 * The music folders as they lie on the server: what one shows and in which order, the path on top, the
 * first level, and what Play takes. Shared cases: spec/cases/music-folders.json; web port:
 * tv/web/src/music/folders.ts.
 */
object Folders {
    private const val PAGE = 500
    /** Entries read of one folder. */
    const val MAX_ENTRIES = 5_000
    /** Songs Play and Shuffle take from a folder and everything under it. */
    const val MAX_SONGS = 1_000
    /** Folders asked for them: a huge tree with hardly a song in it ends somewhere. */
    private const val MAX_FOLDERS = 400
    private const val AT_ONCE = 4
    /** In an id: what follows is a subfolder that the server itself doesn't list. */
    private const val SUB = "//"

    private fun separator(path: String) = if ('/' in path) '/' else '\\'
    /** The last part of [path]. */
    fun fileName(path: String): String = path.split(separator(path)).lastOrNull { it.isNotEmpty() } ?: path

    private val MARKS = Regex("[\\u0300-\\u036f]")
    private val PARTS = Regex("[0-9]+|[^0-9]+")
    private fun parts(s: String) = PARTS.findAll(Normalizer.normalize(s, Normalizer.Form.NFD).replace(MARKS, "").lowercase())
        .map { m -> if (m.value[0] in '0'..'9') m.value.trimStart('0').ifEmpty { "0" } else m.value }.toList()
    private fun compare(x: List<String>, y: List<String>): Int {
        for (i in 0 until minOf(x.size, y.size)) {
            val p = x[i]; val q = y[i]
            if (p[0] in '0'..'9' && q[0] in '0'..'9' && p.length != q.length) return p.length - q.length
            if (p != q) return p.compareTo(q)
        }
        return x.size - y.size
    }
    /** As a file list has them: numbers by their value, case and accents don't count. */
    fun <T> byName(all: List<T>, name: (T) -> String): List<T> = all.map { it to parts(name(it)) }.sortedWith { a, b -> compare(a.second, b.second) }.map { it.first }

    /** What [ref] shows of what its server listed. [base]: the listed folder's own path, if it has one. */
    fun arrange(ref: MusicRef, base: String?, folders: List<Folder>, songs: List<FolderPart.Song>): Level {
        val sub = ref.id.substringAfter(SUB, "")
        val out = if (sub.isEmpty()) folders.toMutableList() else mutableListOf()
        var own = songs
        if (base != null) {
            val sep = separator(base)
            val under = base.trimEnd('/', '\\') + sep + if (sub.isEmpty()) "" else sub.replace('/', sep) + sep
            val made = out.mapTo(HashSet()) { it.title }
            own = songs.filter { s ->
                if (s.path == null || !s.path.startsWith(under)) return@filter sub.isEmpty()
                val rest = s.path.substring(under.length)
                val i = rest.indexOf(sep)
                if (i < 0) return@filter true
                val title = rest.substring(0, i)
                if (made.add(title)) out += Folder(ref.copy(id = ref.id + (if (sub.isEmpty()) SUB else "/") + title), title)
                false
            }
        }
        val sorted = if (songs.all { !it.path.isNullOrEmpty() }) byName(own) { fileName(it.path!!) } else own
        return Level(byName(out) { it.title }, sorted.map { it.track })
    }

    /**
     * Everything in [ref], read page by page; [read] hears how far it is. Throws when the server doesn't answer.
     * A folder the server lists is always asked for; a subfolder it doesn't comes out of that one's last listing.
     */
    suspend fun read(source: MusicSource, ref: MusicRef, read: (n: Int, total: Int) -> Unit = { _, _ -> }): Level {
        val from = source.folders ?: error("no folders")
        val id = ref.copy(id = ref.id.substringBefore(SUB))
        if (SUB in ref.id) from.listings?.of(id.id)?.let { return arrange(ref, it.base, it.folders, it.songs).copy(cut = it.cut) }
        val folders = ArrayList<Folder>()
        val songs = ArrayList<FolderPart.Song>()
        var next: Int? = 0
        try {
            while (next != null && next < MAX_ENTRIES) {
                val at: Int = next
                val p = from.list(id, at, PAGE)
                folders += p.folders
                songs += p.songs
                next = p.next?.takeIf { it > at }
                next?.let { read(it, p.total ?: 0) }
            }
            val base = if (songs.isEmpty()) null else from.where(id)
            val level = arrange(ref, base, folders, songs).copy(cut = next != null)
            from.listings?.let { l -> if (base != null && (SUB in ref.id || level.folders.any { SUB in it.ref.id })) l.keep(id.id, base, folders, songs, level.cut) else l.drop(id.id) }
            return level
        } catch (e: HttpStatusException) {
            // Jellyfin answers 401 for a library this user may not see, as for a sign-in it doesn't know: this asks which
            if (e.code == 401) source.available()
            throw e
        }
    }

    /** A part of the line on top. [depth]: how many of the trail lead there; null = some are left out here. */
    data class Crumb(val title: String, val depth: Int?)
    /** "Music / Mixes / 2010". */
    fun path(trail: List<String>): List<Crumb> {
        // (a library of that name isn't said twice)
        val all = (if (trail.firstOrNull() == "Music") emptyList() else listOf(Crumb("Music", 0))) + trail.mapIndexed { i, t -> Crumb(t, i + 1) }
        return if (all.size <= 5) all else listOf(all[0], Crumb("…", null)) + all.takeLast(3)
    }

    /** The music libraries of every server, null = it didn't answer. */
    fun roots(servers: List<Pair<Server, List<Folder>?>>): List<Folder> {
        val there = servers.filter { !it.second.isNullOrEmpty() }
        return there.flatMap { (s, libs) ->
            val name = if (there.count { it.first.name == s.name } > 1) "${s.name} (${s.kind.label()})" else s.name
            libs!!.map { l ->
                when {
                    there.size < 2 -> l.copy(sub = s.name)
                    libs.size < 2 -> l.copy(title = name, sub = l.title)
                    else -> l.copy(title = "$name · ${l.title}")
                }
            }
        }
    }

    class Songs(val songs: List<Track>, /** There are others. */ val more: Boolean)

    /**
     * The songs of [start] and of everything under it, as they are shown: a folder's subfolders before its
     * own songs. At most [cap]. [mix]: the folders in any order, so a mix of a large library isn't only its
     * first letters.
     */
    suspend fun collect(start: MusicRef, cap: Int = MAX_SONGS, mix: (() -> Double)? = null, read: suspend (MusicRef) -> Level): Songs {
        /** A folder still to be opened, or a song. */
        class Step(val folder: MusicRef?, val track: Track?)
        var line = listOf(Step(start, null))
        var asked = 0
        var failure: Throwable? = null
        var more = false
        val seen = hashSetOf(start.id)
        while (true) {
            val open = line.filter { it.folder != null }.take(AT_ONCE)
            val sure = if (open.isEmpty() || mix != null) line.count { it.track != null } else line.indexOf(open[0])
            if (open.isEmpty() || sure > cap || asked >= MAX_FOLDERS) break
            asked += open.size
            val got = coroutineScope { open.map { s -> async { runSuspendCatching { read(s.folder!!) } } }.awaitAll() }
            got.firstNotNullOfOrNull { it.exceptionOrNull() }?.let { failure = it; if (asked == 1) throw it }
            line = line.flatMap { s ->
                val i = open.indexOf(s)
                if (i < 0) return@flatMap listOf(s)
                val l = got[i].getOrNull() ?: return@flatMap emptyList()
                if (l.cut) more = true
                val inside = l.folders.filter { seen.add(it.ref.id) }.toMutableList()
                if (mix != null) for (k in inside.indices.reversed()) { val j = (mix() * (k + 1)).toInt(); val x = inside[k]; inside[k] = inside[j]; inside[j] = x }
                inside.map { Step(it.ref, null) } + l.songs.map { Step(null, it) }
            }
        }
        val songs = line.mapNotNull { it.track }
        if (songs.isEmpty()) failure?.let { throw it }
        return Songs(songs.take(cap), more || songs.size > cap || line.any { it.folder != null })
    }

    /** What to say when a folder couldn't be read. */
    fun failWords(e: Throwable?): String = when ((e as? HttpStatusException)?.code) {
        401, 403 -> "You have no access to this folder."
        404, 400 -> "This folder isn't there any more."
        else -> "The server didn't answer."
    }

    fun thousands(n: Int): String = n.toString().reversed().chunked(3).joinToString(",").reversed()
    private fun count(n: Int, one: String) = "${thousands(n)} $one${if (n == 1) "" else "s"}"
    /** "3 folders · 12 songs · 48 min". */
    fun facts(l: Level): String = listOfNotNull(
        if (l.folders.isNotEmpty()) count(l.folders.size, "folder") else null,
        if (l.songs.isNotEmpty()) count(l.songs.size, "song") else null,
        l.songs.sumOf { it.durationMs }.takeIf { it > 0 }?.let(MusicText::longTime),
        if (l.cut) "only the first ${thousands(MAX_ENTRIES)} are shown" else null,
    ).joinToString(" · ")
}
