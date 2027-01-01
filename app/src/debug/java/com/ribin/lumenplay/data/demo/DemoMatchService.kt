package com.ribin.lumenplay.data.demo

import com.ribin.lumenplay.core.identify.MatchCandidate
import com.ribin.lumenplay.core.identify.MatchQuery
import com.ribin.lumenplay.core.identify.MatchService
import com.ribin.lumenplay.core.model.ExternalIds
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.model.Server
import kotlinx.coroutines.delay

/**
 * Debug demo mode: Identify / Refresh / Unmatch against a fake server, for screenshots of the
 * whole flow. Every call succeeds after a short pause; nothing is sent anywhere and the demo
 * catalog doesn't change. Candidates are the title itself plus two look-alikes, with demo
 * posters ([DemoArt] draws `http://media.local/demo/poster/<slug>`).
 */
internal class DemoMatchService(override val server: Server) : MatchService {
    private val data = DemoCatalog.data[server.kind]

    override suspend fun canEdit() = true

    override suspend fun search(target: MediaItem, query: MatchQuery): Result<List<MatchCandidate>> {
        delay(SEARCH_MS)
        val item = data?.byId?.get(target.id) ?: target
        val name = query.title?.takeIf { it.isNotBlank() } ?: item.title
        val year = query.year ?: item.year
        val others = data?.all.orEmpty().filter { it.type == item.type && it.id != item.id }
        val lookAlike = others.getOrNull(Math.floorMod(item.id.hashCode(), others.size.coerceAtLeast(1)))
        return Result.success(listOfNotNull(
            candidate(name, year, item.overview, slugOf(item), item.ids),
            candidate("$name: Redux", year?.plus(3), "A re-imagining of the original, retold from the other side.", lookAlike?.let(::slugOf), ExternalIds(tmdb = "990999")),
            lookAlike?.let { candidate(it.title, it.year, it.overview, slugOf(it), it.ids) },
        ))
    }

    override suspend fun apply(target: MediaItem, candidate: MatchCandidate) = done()
    override suspend fun refresh(target: MediaItem) = done()
    override suspend fun unmatch(target: MediaItem) = done()

    override suspend fun reload(target: MediaItem): Result<MediaItem> =
        Result.success(data?.byId?.get(target.id) ?: target)

    private suspend fun done(): Result<Unit> { delay(APPLY_MS); return Result.success(Unit) }

    private fun candidate(name: String, year: Int?, overview: String?, slug: String?, ids: ExternalIds) = MatchCandidate(
        server = server,
        name = name,
        year = year,
        overview = overview,
        posterUrl = slug?.let { "http://${DemoCatalog.HOST}/demo/poster/$it?width=180&height=270" },
        ids = ids,
        source = if (server.kind == ServerKind.PLEX) "Plex" else "TheMovieDb",
        ref = "demo:$name",
    )

    private fun slugOf(item: MediaItem): String? = item.poster?.path?.substringAfterLast('/')

    private companion object {
        const val SEARCH_MS = 450L
        const val APPLY_MS = 700L
    }
}
