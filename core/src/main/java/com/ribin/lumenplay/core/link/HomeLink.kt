package com.ribin.lumenplay.core.link

import com.ribin.lumenplay.core.library.HomeRowKeys
import com.ribin.lumenplay.core.library.HomeRowsConfig
import com.ribin.lumenplay.core.library.HomeSnapshot
import com.ribin.lumenplay.core.library.MergedTitle
import com.ribin.lumenplay.core.library.RowSetting
import com.ribin.lumenplay.core.model.Artwork
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * "Home link": LumenTV's Home shows LumenPlay's own Continue Watching and Recently Added —
 * the same merged titles, order, local resume progress and watched state as LumenPlay's Home
 * (answered by `ServerLinkProvider` for [METHOD_GET_HOME], same caller pin as the server link).
 *
 * No credentials cross: artwork goes as plain URLs ([artUrl] strips tokens), and LumenTV adds
 * the token it already holds for that server (from [LinkContract.METHOD_GET_SERVERS]).
 */
object HomeLink {
    const val METHOD_GET_HOME = "getHome"
    /** Bundle extra (Long): reuse LumenPlay's saved Home if it is at most this old. */
    const val EXTRA_MAX_AGE_MS = "maxAgeMs"
    const val KEY_PAYLOAD = "home"
    const val VERSION = 1
    const val DEFAULT_MAX_AGE_MS = 5 * 60_000L

    /** Wire names of the two rows. */
    const val ROW_CONTINUE = "continue"
    const val ROW_RECENT = "recent"

    /** A live load for LumenTV fetches just these rows (cheap; never written to Home's cache). */
    val LIVE_CONFIG = HomeRowsConfig(
        HomeRowKeys.BUILT_IN.map { RowSetting(it, it == HomeRowKeys.CONTINUE_WATCHING || it == HomeRowKeys.RECENTLY_ADDED) },
    )

    /** At most this many titles per row go over the link. */
    const val ROW_MAX = 24

    /**
     * Continue Watching + Recently Added of [snapshot] (already composed: resume memory,
     * watched-anywhere, hidden servers) as the link's JSON. [artUrl] turns one item's artwork
     * into a credential-free URL of the given size, or null.
     */
    fun encode(
        snapshot: HomeSnapshot,
        artUrl: (MediaItem, Artwork, Int, Int) -> String?,
    ): String {
        fun row(key: String) = snapshot.rows.firstOrNull { it.key == key }?.items.orEmpty().take(ROW_MAX)
        return buildJsonObject {
            put("v", VERSION)
            put("loadedAt", snapshot.loadedAtMs)
            put(ROW_CONTINUE, buildJsonArray { row(HomeRowKeys.CONTINUE_WATCHING).forEach { add(title(it, artUrl)) } })
            put(ROW_RECENT, buildJsonArray { row(HomeRowKeys.RECENTLY_ADDED).forEach { add(title(it, artUrl)) } })
        }.toString()
    }

    private fun title(t: MergedTitle, artUrl: (MediaItem, Artwork, Int, Int) -> String?): JsonObject {
        val p = t.primary
        val episode = p.type == MediaType.EPISODE
        return buildJsonObject {
            put("kind", p.server.kind.name.lowercase())
            put("serverId", p.server.id)
            put("id", p.id)
            put("type", p.type.name.lowercase())
            // the card shows the show for an episode; the detail line "Episode · S1E5"
            put("title", if (episode) p.seriesTitle ?: p.title else p.title)
            put("subtitle", if (episode) episodeLine(p) else p.type.name.lowercase())
            p.year?.let { put("year", it) }
            put("progress", progress(p))
            put("positionMs", p.resumePositionMs)
            put("played", t.watchedOn.isNotEmpty())
            p.lastPlayedAtMs?.let { put("lastPlayedAt", it) }
            p.addedAtMs?.let { put("addedAt", it) }
            (p.backdrop ?: p.still ?: p.poster)?.let { a -> artUrl(p, a, 960, 540)?.let { put("backdrop", it) } }
            p.poster?.let { a -> artUrl(p, a, 320, 480)?.let { put("poster", it) } }
            put("ids", buildJsonArray {
                p.ids.imdb?.let { add(kotlinx.serialization.json.JsonPrimitive("imdb:${it.lowercase()}")) }
                p.ids.tmdb?.let { add(kotlinx.serialization.json.JsonPrimitive("tmdb:${it.lowercase()}")) }
                p.ids.tvdb?.let { add(kotlinx.serialization.json.JsonPrimitive("tvdb:${it.lowercase()}")) }
            })
            // the same title on the other servers (source marks; open fallbacks)
            put("alsoOn", buildJsonArray {
                t.versions.drop(1).forEach { v ->
                    add(buildJsonObject {
                        put("kind", v.server.kind.name.lowercase())
                        put("serverId", v.server.id)
                        put("id", v.id)
                        put("positionMs", v.resumePositionMs)
                    })
                }
            })
        }
    }

    private fun progress(i: MediaItem): Double {
        val d = i.durationMs ?: return 0.0
        if (d <= 0L || i.resumePositionMs <= 0L) return 0.0
        return (i.resumePositionMs.toDouble() / d).coerceIn(0.0, 1.0)
    }

    private fun episodeLine(i: MediaItem): String {
        val s = i.seasonNumber
        val e = i.episodeNumber
        val marker = when {
            s != null && e != null -> "S${s}E$e"
            e != null -> "E$e"
            else -> null
        }
        return listOfNotNull(i.title.takeIf { it.isNotBlank() && it != i.seriesTitle }, marker).joinToString(" · ").ifEmpty { "Episode" }
    }
}
