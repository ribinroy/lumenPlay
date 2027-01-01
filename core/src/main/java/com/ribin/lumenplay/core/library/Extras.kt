package com.ribin.lumenplay.core.library

import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.util.CoreLog
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

/** What an extra is; the order here is the row's order (trailers last: Details has a button for one). */
enum class ExtraKind(val label: String) {
    BEHIND_THE_SCENES("Behind the scenes"),
    FEATURETTE("Featurette"),
    DELETED_SCENE("Deleted scene"),
    SCENE("Scene"),
    INTERVIEW("Interview"),
    SHORT("Short"),
    CLIP("Clip"),
    MUSIC_VIDEO("Music video"),
    OTHER("Extra"),
    TRAILER("Trailer"),
}

/**
 * One extra of a movie / show. [item] plays like a trailer (type [MediaType.OTHER], always from the
 * start): no progress, watched mark or resume point — for it or for the title.
 */
data class Extra(val item: MediaItem, val kind: ExtraKind) {
    val key: String get() = item.key

    /** The card's first line: its own name, else what it is. */
    val title: String get() = item.title.trim().ifEmpty { kind.label }

    /** The card's second line: "Behind the scenes · 4:12" (the kind only once, when it is the name too). */
    val line: String get() = listOfNotNull(kind.label.takeIf { it != title }, Extras.length(item.durationMs)).joinToString(" · ")
}

/**
 * Details' "Extras" row (behind the scenes, deleted scenes, interviews, featurettes, further
 * trailers): every server that has the title is asked (Plex `/library/metadata/{id}/extras`,
 * Jellyfin / Emby `SpecialFeatures` + `LocalTrailers`), the answers are merged without doubles.
 * Pure; the web port (`tv/web/src/extras.ts`, spec/cases/extras.json) mirrors it case for case.
 */
object Extras {
    /** The most cards the row shows. */
    const val LIMIT = 40

    fun supports(type: MediaType): Boolean = type == MediaType.MOVIE || type == MediaType.SERIES

    /** Plex's `subtype` of an extra (`extraType` 1 is a trailer even without one). */
    fun plexKind(subtype: String?, extraType: Int?): ExtraKind = when (subtype?.lowercase()) {
        "trailer" -> ExtraKind.TRAILER
        "behindthescenes" -> ExtraKind.BEHIND_THE_SCENES
        "featurette" -> ExtraKind.FEATURETTE
        "deletedscene" -> ExtraKind.DELETED_SCENE
        "scene", "sceneorsample" -> ExtraKind.SCENE
        "interview" -> ExtraKind.INTERVIEW
        "short" -> ExtraKind.SHORT
        "musicvideo", "lyricmusicvideo", "livemusicvideo" -> ExtraKind.MUSIC_VIDEO
        else -> if (extraType == 1) ExtraKind.TRAILER else ExtraKind.OTHER
    }

    /** Jellyfin / Emby `ExtraType`; null = nothing to show in the row (samples, theme music / videos). */
    fun jellyfinKind(extraType: String?): ExtraKind? = when (extraType?.lowercase()) {
        "trailer" -> ExtraKind.TRAILER
        "behindthescenes" -> ExtraKind.BEHIND_THE_SCENES
        "featurette" -> ExtraKind.FEATURETTE
        "deletedscene" -> ExtraKind.DELETED_SCENE
        "scene" -> ExtraKind.SCENE
        "interview" -> ExtraKind.INTERVIEW
        "short" -> ExtraKind.SHORT
        "clip" -> ExtraKind.CLIP
        "sample", "themesong", "themevideo" -> null
        else -> ExtraKind.OTHER
    }

    /**
     * [item] as an extra of [of] (same server): plays from the start, with its own picture (else the
     * title's), and nothing a card would mark (watched, new, in progress).
     */
    fun of(item: MediaItem, kind: ExtraKind, of: MediaItem): Extra = Extra(
        item.copy(
            type = MediaType.OTHER, poster = item.poster ?: of.backdrop ?: of.poster, backdrop = null, still = null, logo = null,
            resumePositionMs = 0L, played = false, addedAtMs = null, lastPlayedAtMs = null, remoteTrailerYoutubeIds = emptyList(),
        ),
        kind,
    )

    /**
     * [perServer] = each server's extras in its own order, the shown copy's server first. An id
     * counts once; on two servers the same name with about the same length (or one unknown) is one
     * extra — the first server's, with the clearer kind. Sorted by kind. A lone trailer is no row:
     * the Trailer button plays it.
     */
    fun build(perServer: List<List<Extra>>, limit: Int = LIMIT): List<Extra> {
        val out = ArrayList<Extra>()
        perServer.forEach { list ->
            val before = out.size // only another server's can be the same one: a server lists each once
            val taken = HashSet<Int>()
            list.distinctBy { it.key }.forEach next@{ e ->
                if (out.any { it.key == e.key }) return@next
                val twin = (0 until before).firstOrNull { it !in taken && same(out[it], e) }
                if (twin == null) { out += e; return@next }
                taken += twin
                if (out[twin].kind == ExtraKind.OTHER) out[twin] = out[twin].copy(kind = e.kind)
            }
        }
        if (out.size == 1 && out[0].kind == ExtraKind.TRAILER) return emptyList()
        return out.sortedBy { it.kind.ordinal }.take(limit)
    }

    private fun same(a: Extra, b: Extra): Boolean {
        if (!TitleIdentity.sameName(a.title, b.title)) return false
        val x = a.item.durationMs ?: return true
        val y = b.item.durationMs ?: return true
        return TitleIdentity.closeLength(x, y)
    }

    /** "4:12", "1:02:05"; null when unknown. */
    fun length(ms: Long?): String? {
        val s = (ms ?: return null) / 1000
        if (s <= 0) return null
        val two = { n: Long -> n.toString().padStart(2, '0') }
        return if (s >= 3600) "${s / 3600}:${two(s / 60 % 60)}:${two(s % 60)}" else "${s / 60}:${two(s % 60)}"
    }
}

/** Fetches [Extras] from the servers that have the title; a slow / failing server is skipped quietly. */
class ExtrasRepository(private val perCallTimeoutMs: Long = 6_000L) {

    /** One call per server among [versions] (its first copy there); empty = no row. */
    suspend fun extras(versions: List<MediaItem>, sources: List<LibrarySource>): List<Extra> = coroutineScope {
        val first = versions.firstOrNull() ?: return@coroutineScope emptyList()
        if (!Extras.supports(first.type)) return@coroutineScope emptyList()
        Extras.build(versions.distinctBy { it.server }.mapNotNull { v ->
            val src = sources.firstOrNull { it.server == v.server } ?: return@mapNotNull null
            async {
                val r = withTimeoutOrNull(perCallTimeoutMs) { src.extras(v) }
                r?.exceptionOrNull()?.let { CoreLog.w(TAG, "${src.server.kind} extras failed", it) }
                r?.getOrNull().orEmpty()
            }
        }.awaitAll())
    }

    private companion object {
        const val TAG = "ExtrasRepository"
    }
}
