package com.ribin.lumenplay.core.resume

import com.ribin.lumenplay.core.library.CardStyle
import com.ribin.lumenplay.core.library.HomeRow
import com.ribin.lumenplay.core.library.HomeRowKeys
import com.ribin.lumenplay.core.library.HomeRowKind
import com.ribin.lumenplay.core.library.HomeRowsBuilder
import com.ribin.lumenplay.core.library.HomeSnapshot
import com.ribin.lumenplay.core.library.MergedTitle
import com.ribin.lumenplay.core.model.Artwork
import com.ribin.lumenplay.core.model.ExternalIds
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.MediaVersion
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.playback.ProgressSync
import com.ribin.lumenplay.core.util.Js
import com.ribin.lumenplay.core.util.arr
import com.ribin.lumenplay.core.util.bool
import com.ribin.lumenplay.core.util.int
import com.ribin.lumenplay.core.util.long
import com.ribin.lumenplay.core.util.obj
import com.ribin.lumenplay.core.util.objects
import com.ribin.lumenplay.core.util.str
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * What LumenPlay's own player last saw for one title: where playback stopped, whether it was
 * finished, and when. It complements what the servers learn from progress reports (and is
 * the only record when Settings → Servers "Sync progress & watched" is off).
 *
 * [item] is a lean snapshot (no cast / extra versions) — enough to draw a Continue Watching
 * card and open the title again.
 */
data class ResumeEntry(
    val item: MediaItem,
    val positionMs: Long,
    val durationMs: Long?,
    val finished: Boolean,
    val updatedAtMs: Long,
) {
    val key: String get() = item.key
}

/**
 * Local resume memory: an immutable, LRU-capped set of [ResumeEntry] (newest first) plus
 * the rules that merge it with what the servers say. Pure Kotlin (JVM-tested).
 *
 * Rules:
 * - A local entry wins only when it is NEWER than the server's last-played time for that
 *   item (someone may have watched further on another device since).
 * - ≥ [FINISHED_FRACTION] of the runtime, or reaching the end, counts as finished.
 * - Under [MIN_POSITION_MS] counts as "not started" (position 0).
 */
class ResumeBook private constructor(
    /** Newest first; at most [capacity]. */
    val entries: List<ResumeEntry>,
    val capacity: Int,
) {
    private val byKey: Map<String, ResumeEntry> = entries.associateBy { it.key }

    val isEmpty: Boolean get() = entries.isEmpty()

    operator fun get(key: String): ResumeEntry? = byKey[key]

    /** Record playback of [item] stopped at [positionMs]; [ended] = playback reached the end. */
    fun record(item: MediaItem, positionMs: Long, durationMs: Long?, nowMs: Long, ended: Boolean = false): ResumeBook {
        val d = durationMs?.takeIf { it > 0 } ?: item.durationMs?.takeIf { it > 0 }
        val finished = ended || ProgressSync.finished(positionMs, d)
        val pos = when {
            finished -> 0L
            positionMs < MIN_POSITION_MS -> 0L
            else -> positionMs
        }
        val e = ResumeEntry(lean(item), pos, d, finished, nowMs)
        return copyWith(listOf(e) + entries.filter { it.key != e.key })
    }

    fun remove(key: String): ResumeBook = if (key !in byKey) this else copyWith(entries.filter { it.key != key })

    /** Without the records [drop] matches (the same instance when none does). */
    fun removeWhere(drop: (ResumeEntry) -> Boolean): ResumeBook =
        if (entries.none(drop)) this else copyWith(entries.filterNot(drop))

    private fun copyWith(list: List<ResumeEntry>) =
        ResumeBook(list.sortedByDescending { it.updatedAtMs }.take(capacity), capacity)

    /** [item] with the local position / finished state applied when the local record is newer. */
    fun apply(item: MediaItem): MediaItem {
        val e = byKey[item.key] ?: return item
        if (!isNewer(e, item)) return item
        return item.copy(
            resumePositionMs = e.positionMs,
            played = if (e.finished) true else item.played && e.positionMs == 0L,
            lastPlayedAtMs = e.updatedAtMs,
            durationMs = item.durationMs ?: e.durationMs,
        )
    }

    /** A merged title: local memory per copy, then every copy follows the most recently played one ([CrossResume]). */
    fun apply(t: MergedTitle): MergedTitle {
        val own = if (entries.isEmpty()) t.versions else t.versions.map(::apply)
        val versions = CrossResume.align(own)
        val primary = versions.firstOrNull { it.key == t.primary.key } ?: apply(t.primary)
        if (primary == t.primary && versions == t.versions) return t
        // where it is really watched (before alignment copies one copy's state onto the others)
        val watched = t.watched ?: own.filter { it.played }.map { it.server.kind }.distinct()
        return MergedTitle(primary, versions, watched)
    }

    /**
     * Home with local resume memory applied: every card's progress follows the newer record.
     * Continue Watching holds movies (and other non-episodes) in progress: it drops titles
     * finished here and gains titles started here, newest first. Shows live in Up Next: its
     * episodes in progress (from the servers or started here) lead it, newest first, one per
     * show, then the rest of its cards minus finished episodes and shows already led by one in
     * progress. When a row is enabled ([continueWatchingAt] / [upNextAt] = its index among the
     * rows, by configured order) but the servers had nothing for it, the row is created; when
     * both are created at the same index, [upNextFirst] (Up Next configured above Continue
     * Watching) decides which goes on top.
     */
    fun overlay(snapshot: HomeSnapshot, continueWatchingAt: Int?, upNextAt: Int? = null, upNextFirst: Boolean = false): HomeSnapshot {
        if (entries.isEmpty()) return aligned(snapshot)
        val rows = snapshot.rows.map { r -> r.copy(items = r.items.map(::apply)) }.toMutableList()
        val cwIndex = rows.indexOfFirst { it.kind == HomeRowKind.CONTINUE_WATCHING }
        val upIndex = rows.indexOfFirst { it.kind == HomeRowKind.UP_NEXT }
        val serverCw = rows.getOrNull(cwIndex)?.items.orEmpty()
        val serverUp = rows.getOrNull(upIndex)?.items.orEmpty()
        val inProgress = inProgressNewestFirst(serverCw + serverUp)
        val cw = inProgress.filter { it.primary.type != MediaType.EPISODE }.take(CW_LIMIT)
        val up = upNext(inProgress, serverUp)

        // rows the servers sent keep their place; missing ones that now have cards are created
        if (cwIndex >= 0) rows[cwIndex] = rows[cwIndex].copy(items = cw)
        if (upIndex >= 0) rows[upIndex] = rows[upIndex].copy(items = up)
        val createdUp = upNextAt?.takeIf { upIndex < 0 && up.isNotEmpty() }?.let { it to upNextRow(up) }
        val createdCw = continueWatchingAt?.takeIf { cwIndex < 0 && cw.isNotEmpty() }?.let { it to continueWatchingRow(cw) }
        // the lower row of a tie is listed (and so inserted) first, the upper one then goes above it
        val created = if (upNextFirst) listOfNotNull(createdCw, createdUp) else listOfNotNull(createdUp, createdCw)
        // highest index first (stable sort), so every index still counts only the servers' rows
        for ((at, row) in created.sortedByDescending { it.first }) rows.add(at.coerceIn(0, rows.size), row)
        return snapshot.copy(rows = rows.filter { it.items.isNotEmpty() })
    }

    /** [snapshot] with only cross-server alignment applied; the same instance when nothing changes. */
    private fun aligned(snapshot: HomeSnapshot): HomeSnapshot {
        val rows = snapshot.rows.map { r ->
            val items = r.items.map(::apply)
            if (items.indices.all { items[it] === r.items[it] }) r else r.copy(items = items)
        }
        return if (rows.indices.all { rows[it] === snapshot.rows[it] }) snapshot else snapshot.copy(rows = rows)
    }

    /**
     * [shown] (Continue Watching + Up Next cards, local memory already applied) plus the titles
     * started here that neither row has: those in progress, most recently played first.
     */
    private fun inProgressNewestFirst(shown: List<MergedTitle>): List<MergedTitle> {
        val present = shown.versionKeys()
        val startedHere = entries.filter { !it.finished && it.positionMs > 0L && it.key !in present }
            .map { MergedTitle(apply(it.item)) }
        return (shown + startedHere)
            .filter { HomeRowsBuilder.isInProgress(it.primary) }
            .sortedByDescending { it.primary.lastPlayedAtMs ?: Long.MIN_VALUE }
    }

    /**
     * Up Next: the episodes in [inProgress] first (one per show), then the servers' cards
     * ([serverUp]) of other shows, minus finished ones.
     */
    private fun upNext(inProgress: List<MergedTitle>, serverUp: List<MergedTitle>): List<MergedTitle> {
        val episodes = inProgress.filter { it.primary.type == MediaType.EPISODE }
        val leads = HomeRowsBuilder.onePerShow(episodes)
        val ledShows = HomeRowsBuilder.Shows(episodes + serverUp).apply { leads.forEach(::add) }
        val ledKeys = leads.versionKeys()
        val rest = serverUp.filter { t ->
            !t.primary.played && t.versions.none { it.key in ledKeys } && !ledShows.contains(t)
        }
        return (leads + rest).take(HomeRowsBuilder.ROW_LIMIT)
    }

    fun encode(): String = buildJsonObject {
        put("v", 1)
        putJsonArray("entries") {
            entries.forEach { e ->
                add(buildJsonObject {
                    put("pos", e.positionMs)
                    e.durationMs?.let { put("dur", it) }
                    put("fin", e.finished)
                    put("at", e.updatedAtMs)
                    put("item", encodeItem(e.item))
                })
            }
        }
    }.toString()

    companion object {
        const val FINISHED_FRACTION = 0.90
        const val MIN_POSITION_MS = 15_000L
        const val CAPACITY = 300
        private const val CW_LIMIT = 40

        val EMPTY = ResumeBook(emptyList(), CAPACITY)

        fun of(entries: List<ResumeEntry>, capacity: Int = CAPACITY) =
            ResumeBook(entries.distinctBy { it.key }.sortedByDescending { it.updatedAtMs }.take(capacity), capacity)

        /**
         * The local entry beats the server's state unless the server was played clearly later.
         * The two times come from different clocks (this device vs the server), and when we
         * report progress ourselves the server stamps our own session a moment after the
         * local entry — a server clock a few seconds ahead must not make that echo "newer"
         * and roll back the precise local position. Hence [CLOCK_SKEW_MS] of slack.
         */
        fun isNewer(e: ResumeEntry, server: MediaItem): Boolean {
            val serverAt = server.lastPlayedAtMs ?: return true
            return e.updatedAtMs > serverAt - CLOCK_SKEW_MS
        }

        /** Tolerated clock difference between this device and a server. */
        const val CLOCK_SKEW_MS = 60_000L

        /** Lenient: anything unreadable is skipped, a broken file is an empty book. */
        fun decode(text: String?, capacity: Int = CAPACITY): ResumeBook {
            if (text.isNullOrBlank()) return EMPTY
            val root = runCatching { Js.parseObject(text) }.getOrNull() ?: return EMPTY
            val list = root.arr("entries")?.objects().orEmpty().mapNotNull { o ->
                val item = o.obj("item")?.let(::decodeItem) ?: return@mapNotNull null
                ResumeEntry(
                    item = item,
                    positionMs = o.long("pos")?.coerceAtLeast(0L) ?: 0L,
                    durationMs = o.long("dur"),
                    finished = o.bool("fin") ?: false,
                    updatedAtMs = o.long("at") ?: return@mapNotNull null,
                )
            }
            return of(list, capacity)
        }

        private fun continueWatchingRow(items: List<MergedTitle>) =
            HomeRow(HomeRowKeys.CONTINUE_WATCHING, HomeRowKind.CONTINUE_WATCHING, "Continue Watching", null, CardStyle.LANDSCAPE, items)

        private fun upNextRow(items: List<MergedTitle>) =
            HomeRow(HomeRowKeys.UP_NEXT, HomeRowKind.UP_NEXT, "Up Next", "Next episodes", CardStyle.LANDSCAPE, items)

        /** The item keys of every version of every title. */
        private fun List<MergedTitle>.versionKeys(): Set<String> = flatMapTo(HashSet()) { t -> t.versions.map { it.key } }

        /** What a resume record keeps of an item (no cast, one version). */
        private fun lean(i: MediaItem) = i.copy(people = emptyList(), versions = i.versions.take(1))

        private fun JsonObjectBuilder.putArt(name: String, a: Artwork?) {
            a ?: return
            put(name, buildJsonObject { put("p", a.path); a.tag?.let { put("t", it) } })
        }

        private fun art(o: JsonObject?): Artwork? = o?.str("p")?.let { Artwork(it, o.str("t")) }

        private fun encodeItem(i: MediaItem): JsonObject = buildJsonObject {
            put("sk", i.server.kind.name); put("sid", i.server.id); put("sn", i.server.name)
            put("id", i.id); put("type", i.type.name); put("title", i.title)
            i.year?.let { put("year", it) }
            i.overview?.let { put("ov", it) }
            i.durationMs?.let { put("dur", it) }
            putArt("poster", i.poster); putArt("backdrop", i.backdrop); putArt("still", i.still)
            i.seriesTitle?.let { put("st", it) }
            i.seriesId?.let { put("sid2", it) }
            i.seasonNumber?.let { put("sn2", it) }
            i.episodeNumber?.let { put("en", it) }
            i.seasonId?.let { put("seid", it) }
            if (i.genres.isNotEmpty()) put("genres", buildJsonArray { i.genres.take(3).forEach { add(it) } })
            i.contentRating?.let { put("cr", it) }
            i.libraryId?.let { put("lib", it) }
            i.ids.imdb?.let { put("imdb", it) }
            i.ids.tmdb?.let { put("tmdb", it) }
            i.ids.tvdb?.let { put("tvdb", it) }
            i.versions.firstOrNull()?.let { v ->
                put("ver", buildJsonObject {
                    v.resolution?.let { put("res", it) }; v.hdr?.let { put("hdr", it) }; v.audio?.let { put("au", it) }
                })
            }
        }

        private fun decodeItem(o: JsonObject): MediaItem? {
            val kind = o.str("sk")?.let { k -> ServerKind.entries.firstOrNull { it.name == k } } ?: return null
            val server = Server(kind, o.str("sid") ?: return null, o.str("sn") ?: kind.name)
            val type = o.str("type")?.let { t -> MediaType.entries.firstOrNull { it.name == t } } ?: return null
            return MediaItem(
                server = server,
                id = o.str("id") ?: return null,
                type = type,
                title = o.str("title") ?: "",
                year = o.int("year"),
                overview = o.str("ov"),
                ids = ExternalIds(o.str("imdb"), o.str("tmdb"), o.str("tvdb")),
                durationMs = o.long("dur"),
                poster = art(o.obj("poster")),
                backdrop = art(o.obj("backdrop")),
                still = art(o.obj("still")),
                seriesTitle = o.str("st"),
                seriesId = o.str("sid2"),
                seasonNumber = o.int("sn2"),
                episodeNumber = o.int("en"),
                seasonId = o.str("seid"),
                genres = o.arr("genres")?.mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }.orEmpty(),
                contentRating = o.str("cr"),
                libraryId = o.str("lib"),
                versions = o.obj("ver")?.let { v -> listOf(MediaVersion(resolution = v.str("res"), hdr = v.str("hdr"), audio = v.str("au"))) }.orEmpty(),
            )
        }
    }
}
