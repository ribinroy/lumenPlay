package com.ribin.lumenplay.core.playback

import com.ribin.lumenplay.core.library.TitleIdentity
import com.ribin.lumenplay.core.library.label
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.prefs.PreferredSource
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.MediaVersion
import com.ribin.lumenplay.core.prefs.PlaybackSettings
import java.util.Locale

/**
 * Every file a title can play: each `MediaSource` (Jellyfin / Emby) or `Media` (Plex) of each
 * copy, including several entries of the title on one server. An *entry* is a [MediaItem] that
 * stands for one file: the copy it belongs to, [MediaItem.fileId] set when that copy has several,
 * the file first in [MediaItem.versions] and its length as the item's. Pure; shared cases in
 * spec/cases/playable-files.json (web: tv/web/src/playableFiles.ts).
 */
object PlayableFiles {
    /**
     * One entry per file of [copies], in order; a copy whose files aren't known (or has one) is one
     * entry. A file the server lists twice (Jellyfin: a version merged by hand is also an episode
     * of its own) is one. Idempotent.
     */
    fun expand(copies: List<MediaItem>): List<MediaItem> = copies.groupBy { it.key }.values.flatMap { same ->
        if (same.any { it.fileId != null }) return@flatMap same.distinctBy(::entryKey)
        val item = same.first()
        val files = item.versions.filter { it.id != null }.distinctBy { it.id }
        if (files.size < 2) listOf(item) else files.map { choose(item, it) }
    }.distinctBy { e -> e.versions.firstOrNull()?.id?.let { serverOf(e) + "#" + it } ?: entryKey(e) }

    /** The card for one episode's entries ([pair]): the first, with the watched state and position of the one played last. */
    fun shown(group: List<MediaItem>): MediaItem {
        val last = group.maxByOrNull { it.lastPlayedAtMs ?: 0L } ?: return group.first()
        return if (last === group[0] || last.lastPlayedAtMs == null) group[0]
        else group[0].copy(played = last.played, resumePositionMs = last.resumePositionMs, lastPlayedAtMs = last.lastPlayedAtMs)
    }

    /**
     * The entry an episode picked from the player's list goes on in: the one of its [group] played
     * last, when it is in progress; null = none is, so the choices decide.
     */
    fun started(group: List<MediaItem>): MediaItem? =
        group.maxWithOrNull(compareBy({ it.lastPlayedAtMs ?: 0L }, { it.resumePositionMs > 0L }))?.takeIf { it.resumePositionMs > 0L }

    /** [item] with [file] as the one to play. */
    fun choose(item: MediaItem, file: MediaVersion): MediaItem =
        item.copy(versions = listOf(file) + item.versions.filter { it !== file }, fileId = file.id, durationMs = file.durationMs ?: item.durationMs)

    /** [item] with the file [fileId] chosen (unchanged when it has no such file). */
    fun choose(item: MediaItem, fileId: String?): MediaItem =
        item.versions.takeIf { it.size > 1 && fileId != null }?.firstOrNull { it.id == fileId }?.let { choose(item, it) } ?: item

    /** Unique per file ([MediaItem.key] is unique per copy only). */
    fun entryKey(entry: MediaItem): String = entry.fileId?.let { "${entry.key}#$it" } ?: entry.key

    /** The copies (library entries) behind [entries], once each. */
    fun copies(entries: List<MediaItem>): List<MediaItem> = entries.distinctBy { it.key }

    /** How many files [item] has, by the files themselves or the listing's count. */
    fun count(item: MediaItem): Int = maxOf(item.versions.mapNotNull { it.id }.distinct().size, item.fileCount, 1)

    // ---- choices ---------------------------------------------------------------------------

    private fun serverOf(e: MediaItem) = "${e.server.kind}:${e.server.id}"

    /** What is remembered for a title: "KIND:server|item|file" (before: "KIND:server" alone, still read). */
    fun choice(entry: MediaItem): String =
        listOf(serverOf(entry), entry.id, entry.versions.firstOrNull()?.id.orEmpty()).joinToString("|")

    /** What is remembered for a show: "KIND:server|show|resolution|HDR|version name". */
    fun seriesChoice(entry: MediaItem): String {
        val v = entry.versions.firstOrNull()
        return listOf(serverOf(entry), entry.seriesId.orEmpty(), v?.resolution.orEmpty(), hdrOf(v), name(entry).orEmpty()).joinToString("|") { it.replace('|', ' ') }
    }

    /** The key a show's choice is remembered under: its name (the same show on another server included). */
    fun seriesKey(episode: MediaItem): String? {
        if (episode.type != MediaType.EPISODE) return null
        val name = TitleIdentity.normalize(episode.seriesTitle)
        return if (name.isNotEmpty()) "series:$name" else episode.seriesId?.let { "series:${serverOf(episode)}:$it" }
    }

    private fun hdrOf(v: MediaVersion?) = when (v?.hdr) { null -> ""; "Dolby Vision" -> "DV"; else -> v.hdr }

    /**
     * Index of the entry to play: [own] (this title's remembered choice: that file, else its
     * copy's best, else its server's best), else what matches [series] (an episode: same version
     * name, else same resolution + HDR; the same show copy, then the same server first), else the
     * best-ranked file that [fits] (the quality cap, what the device plays), else the best of all.
     * Nothing picked by the user: the entries that are [preferred] go before the others.
     */
    fun pick(entries: List<MediaItem>, own: String?, series: String? = null, preferred: (MediaItem) -> Boolean = { false }, fits: (MediaItem) -> Boolean = { true }): Int {
        if (entries.isEmpty()) return 0
        own?.split('|')?.let { o ->
            val server = entries.indices.filter { serverOf(entries[it]) == o[0] }
            val item = server.filter { entries[it].id == o.getOrNull(1) }
            item.firstOrNull { entries[it].versions.firstOrNull()?.id == o.getOrNull(2) && !o.getOrNull(2).isNullOrEmpty() }?.let { return it }
            best(entries, item.ifEmpty { server }, fits)?.let { return it }
        }
        series?.split('|')?.takeIf { it.size >= 5 }?.let { s ->
            val name = TitleIdentity.normalize(s[4])
            val named = if (name.isEmpty()) emptyList() else entries.indices.filter { TitleIdentity.normalize(name(entries[it])) == name }
            val alike = if (s[2].isEmpty()) emptyList() else entries.indices.filter { i ->
                entries[i].versions.firstOrNull().let { it?.resolution == s[2] && hdrOf(it) == s[3] }
            }
            val found = named.ifEmpty { alike }
            val near = found.filter { serverOf(entries[it]) == s[0] && entries[it].seriesId == s[1] }
                .ifEmpty { found.filter { serverOf(entries[it]) == s[0] } }.ifEmpty { found }
            best(entries, near, fits)?.let { return it }
        }
        return best(entries, entries.indices.filter { preferred(entries[it]) }.ifEmpty { entries.indices.toList() }, fits) ?: 0
    }

    /** Settings → Servers "Same title on both servers" ([source]) asks for [e]'s server, and it can be reached. */
    fun preferred(e: MediaItem, source: PreferredSource, online: Boolean): Boolean = online && when (source) {
        PreferredSource.BEST -> false
        PreferredSource.PLEX -> e.server.kind == ServerKind.PLEX
        PreferredSource.JELLYFIN -> e.server.kind == ServerKind.JELLYFIN
    }

    private fun best(entries: List<MediaItem>, among: List<Int>, fits: (MediaItem) -> Boolean): Int? =
        among.filter { fits(entries[it]) }.ifEmpty { among }.maxByOrNull { VersionRanking.score(entries[it].versions.firstOrNull()) }

    /** Whether the Settings quality cap lets [v] play as it is (unknown = yes). */
    fun withinCap(v: MediaVersion?, maxKbps: Int?, maxHeight: Int?): Boolean =
        !(maxKbps != null && (v?.bitrateKbps ?: 0) > maxKbps) && !(maxHeight != null && (v?.height ?: 0) > maxHeight + CAP_SLACK_PX)

    fun withinCap(v: MediaVersion?, s: PlaybackSettings, local: Boolean): Boolean =
        (if (local) s.qualityLocal else s.qualityRemote).let { q -> withinCap(v, q.maxBitrateKbps, listOfNotNull(q.maxHeight, s.maxResolution.maxHeight).minOrNull()) }

    private const val CAP_SLACK_PX = 8 // 1088-line files

    // ---- what the picker says ----------------------------------------------------------------

    data class Label(val title: String, val sub: String)

    /** "4K HDR10 · Atmos", "1080p · 5.1". */
    fun title(v: MediaVersion?): String {
        v ?: return "Original"
        val video = listOfNotNull(v.resolution, v.hdr).joinToString(" ")
        return listOfNotNull(video.ifBlank { null }, v.audio).joinToString(" · ").ifBlank { v.container?.uppercase(Locale.ROOT) ?: "Original" }
    }

    /** "58.2 GB". */
    fun size(bytes: Long?): String? {
        val b = bytes ?: return null
        val gb = b / 1_000_000_000.0
        return if (gb >= 1) String.format(Locale.US, "%.1f GB", gb) else String.format(Locale.US, "%d MB", b / 1_000_000)
    }

    /**
     * What each entry is called: resolution + HDR · audio, then server · container · size. Two of
     * one server that would read the same get their file's version / edition name; still the same:
     * "Copy 2".
     */
    fun labels(entries: List<MediaItem>): List<Label> {
        val titles = entries.map { title(it.versions.firstOrNull()) }
        val seen = HashMap<Label, Int>()
        return entries.mapIndexed { i, e ->
            val v = e.versions.firstOrNull()
            val twin = entries.indices.any { it != i && titles[it] == titles[i] && serverOf(entries[it]) == serverOf(e) }
            val name = if (twin) name(e) else null
            val label = Label(
                listOfNotNull(titles[i], name).joinToString(" · "),
                listOfNotNull(e.server.kind.label(), v?.container?.uppercase(Locale.ROOT), size(v?.sizeBytes)).joinToString(" · "),
            )
            val n = (seen[label] ?: 0) + 1
            seen[label] = n
            if (n == 1) label else label.copy(title = "${label.title} · Copy $n")
        }
    }

    /** What the file's own name says beyond the title, the numbers and the quality already shown ("Directors Cut"); null = nothing. */
    fun name(entry: MediaItem): String? {
        val v = entry.versions.firstOrNull() ?: return null
        val raw = v.name?.trim().orEmpty().substringAfterLast('/').substringAfterLast('\\').replace(EXTENSION, "")
        EDITION.find(raw)?.let { return it.groupValues[1].trim().take(NAME_MAX).ifEmpty { null } }
        var s = raw.replace(ID_TAG, " ").trim()
        if (' ' !in s) s = s.replace('.', ' ').replace('_', ' ')
        val show = entry.type == MediaType.EPISODE
        val rest = afterTitle(s, if (show) entry.seriesTitle else entry.title)
        if (rest != null) s = rest.replace(YEAR, "")
        if (show) { s = s.replace(EPISODE, ""); afterTitle(s, entry.title)?.let { s = it } }
        val shown = TOKEN_SPLIT.split(title(v)).map { it.lowercase(Locale.ROOT) }.toSet() + RESOLUTION_WORDS[v.resolution?.lowercase(Locale.ROOT)].orEmpty()
        val words = s.split(' ').filter { w -> w.isNotEmpty() && w.trim(*EDGES).lowercase(Locale.ROOT) !in shown }
        val out = words.joinToString(" ").trim(*EDGES)
        if (out.none { it.isLetterOrDigit() }) return null
        return if (out.length > NAME_MAX) out.take(NAME_MAX - 1).trimEnd() + "…" else out
    }

    /** [s] after [title] at its start (letters and digits compared only); null when it doesn't start with it. */
    private fun afterTitle(s: String, title: String?): String? {
        val want = TitleIdentity.normalize(title).ifEmpty { return null }
        var n = 0
        for (i in s.indices) {
            val c = TitleIdentity.normalize(s[i].toString())
            if (c.isEmpty()) continue
            if (!want.startsWith(c, n)) return null
            n += c.length
            if (n == want.length) return s.substring(i + 1).takeIf { r -> r.isEmpty() || !r[0].isLetterOrDigit() }
        }
        return null
    }

    private const val NAME_MAX = 36
    private val EDGES = charArrayOf(' ', '-', '–', '—', '·', '_', '.', ',', ':', '[', ']', '(', ')', '{', '}')
    private val EXTENSION = Regex("\\.(mkv|mp4|m4v|avi|mov|ts|m2ts|webm|wmv|iso|mpg|mpeg|flv|ogv|strm)$", RegexOption.IGNORE_CASE)
    private val EDITION = Regex("\\{edition-([^}]+)\\}", RegexOption.IGNORE_CASE)
    private val ID_TAG = Regex("[\\[{(](imdb|tmdb|tvdb)(id)?[-=][^\\]})]*[\\]})]", RegexOption.IGNORE_CASE)
    private val YEAR = Regex("^[ ._-]*[(\\[]?(19|20)[0-9]{2}[)\\]]?(?![0-9a-zA-Z])")
    private val EPISODE = Regex("^[ ._-]*s[0-9]{1,4}[ ._-]?e[0-9]{1,4}(-?e[0-9]{1,4})?(?![0-9a-zA-Z])", RegexOption.IGNORE_CASE)
    private val TOKEN_SPLIT = Regex("[ ·]+")
    private val RESOLUTION_WORDS = mapOf(
        "4k" to setOf("4k", "2160p", "uhd"), "1080p" to setOf("1080p", "1080i"), "720p" to setOf("720p"), "sd" to setOf("576p", "576i", "480p", "480i", "sd"),
    )

    // ---- shows ---------------------------------------------------------------------------------

    /**
     * The episodes of one show from [lists] (the shown copy first, then other copies of it on the
     * same server), one group per season + episode number: two files the server lists as two
     * episodes, or the same episode of another copy, are one. Ids that contradict keep them apart,
     * and one file with two episodes (S1E1-E2) is neither of them.
     * Order: the first list's; episodes only another copy has go where their number belongs.
     */
    fun pair(lists: List<List<MediaItem>>): List<List<MediaItem>> {
        val groups = ArrayList<MutableList<MediaItem>>()
        val keys = HashSet<String>()
        lists.forEachIndexed { l, eps ->
            for (e in eps) {
                if (!keys.add(e.key)) continue
                val twin = groups.firstOrNull { g -> sameNumber(g[0], e) && TitleIdentity.sameEpisodes(listOf(e), g[0]).isNotEmpty() }
                if (twin != null) { twin += e; continue }
                if (l == 0 || e.seasonNumber == null || e.episodeNumber == null) { groups += mutableListOf(e); continue }
                val at = groups.indexOfLast { g -> g[0].seasonNumber == e.seasonNumber && (g[0].episodeNumber ?: 0) < e.episodeNumber }
                    .takeIf { it >= 0 }?.plus(1)
                    ?: groups.indexOfFirst { g -> number(g[0])?.let { it > number(e)!! } == true }.takeIf { it >= 0 } ?: groups.size
                groups.add(at, mutableListOf(e))
            }
        }
        return groups
    }

    /** The same season and episode number(s), both known. */
    fun sameNumber(a: MediaItem, b: MediaItem): Boolean =
        a.seasonNumber != null && a.episodeNumber != null && a.seasonNumber == b.seasonNumber && a.episodeNumber == b.episodeNumber && TitleIdentity.sameSpan(a, b)

    /** Specials (season 0) after everything else. */
    private fun number(e: MediaItem, episode: Int? = e.episodeNumber): Long? {
        val s = e.seasonNumber ?: return null
        return (if (s == 0) 100_000L else s.toLong()) * 100_000 + (episode ?: return null)
    }

    /** [e] is one of the episodes [current]'s file holds. */
    private fun within(e: MediaItem, current: MediaItem): Boolean {
        val n = number(e) ?: return false
        return n >= (number(current) ?: return false) && n <= number(current, TitleIdentity.lastNumber(current))!!
    }

    /**
     * The files of the episode after [current]: [own] is what its server says comes next in its
     * own show copy (possibly the same episode's other file: skipped), [others] are the following
     * episodes of the show's other copies. Empty = it was the last.
     */
    fun next(current: MediaItem, own: List<MediaItem>, others: List<MediaItem>): List<MediaItem> {
        val following = own.filter { it.key != current.key && !within(it, current) }
        val first = following.firstOrNull()
        val at = number(current, TitleIdentity.lastNumber(current)) // (past the last one its file holds)
        val earlier = if (at == null || current.seasonNumber == 0) emptyList()
        else others.filter { it.seasonNumber != 0 && (number(it) ?: 0) > at && (first == null || first.seasonNumber == 0 || (number(it) ?: 0) < (number(first) ?: 0)) }
        val pick = earlier.minByOrNull { number(it)!! } ?: first ?: return emptyList()
        return (listOf(pick) + following + others).filter { it === pick || sameNumber(it, pick) && TitleIdentity.sameEpisodes(listOf(it), pick).isNotEmpty() }
            .distinctBy { it.key }
    }

    /** Whether two files run equally long (3 s / 1 %): the same cut, so chapters and skip markers of one fit the other. */
    fun sameCut(aMs: Long?, bMs: Long?): Boolean {
        if (aMs == null || bMs == null) return true
        return TitleIdentity.closeLength(aMs, bMs)
    }
}
