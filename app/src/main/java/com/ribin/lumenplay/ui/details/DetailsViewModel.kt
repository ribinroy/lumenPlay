package com.ribin.lumenplay.ui.details

import com.ribin.lumenplay.core.kids.KidsBlockedException
import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.ribin.lumenplay.BuildConfig
import com.ribin.lumenplay.LumenPlayApp
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.playback.VersionRanking
import com.ribin.lumenplay.core.resume.CrossResume
import com.ribin.lumenplay.core.resume.ResumeBook
import com.ribin.lumenplay.core.delete.DeleteEdit
import com.ribin.lumenplay.data.MatchChange
import com.ribin.lumenplay.data.TitleIndex
import com.ribin.lumenplay.core.library.MergedTitle
import com.ribin.lumenplay.core.library.ServerHealth
import com.ribin.lumenplay.core.library.SimilarRepository
import com.ribin.lumenplay.core.library.SimilarTitles
import com.ribin.lumenplay.core.library.TitleIdentity
import com.ribin.lumenplay.core.library.LibrarySource
import com.ribin.lumenplay.core.library.MissingEpisode
import com.ribin.lumenplay.core.library.MissingEpisodesLoader
import com.ribin.lumenplay.core.library.SeasonTabs
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.ui.nav.Routes
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import com.ribin.lumenplay.core.resume.WatchedAnywhere
import com.ribin.lumenplay.core.library.WatchedEdit
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class DetailsUiState(
    /** Every version of the title (other servers), the opened one first. */
    val versions: List<MediaItem> = emptyList(),
    val selected: Int = 0,
    /** Episodes row (shows / episodes): the shown season's episodes. */
    val episodes: List<MediaItem> = emptyList(),
    val seasonLabel: String? = null,
    /** The show's seasons (core [SeasonTabs]): tabs over the row when more than one. */
    val seasons: List<SeasonTabs.Tab> = emptyList(),
    /** The shown tab in [seasons] (-1 = none). */
    val seasonIndex: Int = -1,
    /** The tab the page opened on: Play's season (its episodes stay in [playEpisodes]). */
    val playSeasonIndex: Int = -1,
    val playEpisodes: List<MediaItem> = emptyList(),
    /** A season switched to is loading (the row shows its skeleton). */
    val episodesLoading: Boolean = false,
    /** The shown season's episodes no server has (Settings → Display); display only, never in [episodes]. */
    val missing: List<MissingEpisode> = emptyList(),
    /** [missing] is being asked for (a season with nothing else shows its skeleton). */
    val missingLoading: Boolean = false,
    /** Trailer item id on the selected version's server, if any. */
    val trailerId: String? = null,
    /**
     * No server trailer: the selected version's best YouTube trailer (Jellyfin / Emby
     * `RemoteTrailers`), opened in the YouTube app — never our player. Null when [trailerId] is set.
     */
    val youtubeTrailerId: String? = null,
    val writable: Set<String> = emptySet(),
    val loading: Boolean = true,
    val error: Boolean = false,
    /** [error] because the Kids profile doesn't show this title. */
    val blocked: Boolean = false,
    /** Bumps on every version switch the user makes (drives the switch animation) … */
    val switchSeq: Int = 0,
    /** … and its direction: +1 = picked a version to the right (content moves left), -1 = left. */
    val switchDir: Int = 0,
    /** Servers where this title is watched (alphabetical), for "Watched on Plex · Jellyfin". */
    val watchedOn: List<ServerKind> = emptyList(),
    /** The same season's episodes on another server (watched there = watched here, when that setting is on). */
    val episodesElsewhere: List<MediaItem> = emptyList(),
    /** Per episode key: where it is watched (episode tiles' badge marks). */
    val episodeWatchedOn: Map<String, List<ServerKind>> = emptyMap(),
    /** Every copy of the title was deleted (Details closes once the result is read). */
    val gone: Boolean = false,
    /**
     * "More like this" (movies / shows): every server's similar titles, merged across servers;
     * loaded after the rest of the page. Empty = no row (also while it loads).
     */
    val similar: List<MergedTitle> = emptyList(),
) {
    val item: MediaItem? get() = versions.getOrNull(selected) ?: versions.firstOrNull()

    /** What the primary button plays: the title itself, or for a show its next episode. */
    val playTarget: MediaItem?
        get() {
            val it = item ?: return null
            if (it.type != MediaType.SERIES) return it
            // another season's tab is shown: Play still plays on from the season it opened on
            val eps = if (seasonIndex == playSeasonIndex) episodes else playEpisodes
            return SeasonTabs.playTarget(eps) // (core: in progress, else first unwatched, else first)
        }

    /** Season tabs show for more than one season. */
    val seasonTabs: Boolean get() = SeasonTabs.show(seasons)

    /** The shown tab's season id. */
    val seasonId: String? get() = seasons.getOrNull(seasonIndex)?.id
}

/**
 * Details for `details/{server}/{id}`: shows Home's cached item instantly, then loads full
 * metadata (versions, people, trailer) from its server, every other version of the same
 * title (Home's merge + provider-id search on the other servers) and, for shows /
 * episodes, the season's episodes. GETs only.
 */
class DetailsViewModel(app: Application, handle: SavedStateHandle) : AndroidViewModel(app) {
    private val graph = (app as LumenPlayApp).graph
    private val serverKey: String = handle[Routes.ARG_SERVER] ?: ""
    private val itemId: String = handle[Routes.ARG_ID] ?: ""
    private val _state = MutableStateFlow(DetailsUiState())
    private var sources: List<LibrarySource> = emptyList()
    /** The user picked a version on this page (then loads never change the selection). */
    private var userPickedKey: String? = null
    /** The last match fix of this title: Home's merge predates it, so its copies come from here. */
    private var fixed: MatchChange? = null
    private val similarRepo = SimilarRepository()
    /** Where the row's seasons come from (the opened copy's server) and the item they belong to. */
    private var episodesFrom: Pair<LibrarySource, MediaItem>? = null
    /** Seasons already loaded (by season id): switching back to one is instant. */
    private val seasonCache = HashMap<String, List<MediaItem>>()
    private var seasonJob: Job? = null
    /** Missing episodes by season number (every server's, so a version switch keeps them). */
    private val missingCache = HashMap<Int, List<MissingEpisode>>()
    /** Season tabs without a single episode on any server: nothing to ask the shown server for. */
    private var missingSeasonIds: Set<String> = emptySet()
    private var missingJob: Job? = null

    init {
        val known = graph.snapshot.value?.find("$serverKey:$itemId") ?: TitleIndex.find("$serverKey:$itemId")
        // Kids: opened by a link or a stale card, nothing of a blocked title shows even before the load refuses it
        known?.let { t -> graph.kids.gateNow().let { g -> if (g == null) t else g.title(t) } }?.let { t ->
            val opened = t.versions.firstOrNull { "${it.server.kind}:${it.server.id}" == serverKey && it.id == itemId } ?: t.primary
            // (copies on an offline server aren't offered: as if it weren't connected)
            val versions = listOf(opened) + ServerHealth.onlineVersions(t.versions.filter { v -> v.key != opened.key }, graph.serverHealth.unavailable.value)
            _state.update { it.copy(versions = versions, selected = defaultIndex(versions)) }
        }
        viewModelScope.launch { load() }
        // Settings → Show missing episodes switched while this page is open
        viewModelScope.launch { showMissing().drop(1).collect { episodesFrom?.let { (_, item) -> loadMissing(item) } } }
        graph.matchFixes.prime()
        graph.mediaDeletes.prime()
        // copies deleted here or from a card menu: they leave the page at once
        viewModelScope.launch {
            graph.mediaDeletes.changes.collect { d ->
                _state.update { s ->
                    val n = DetailsDeletes.apply(s, d)
                    val sim = DeleteEdit.applyAll(d, n.similar)
                    if (sim === n.similar) n else n.copy(similar = sim)
                }
            }
        }
        // a match fixed here or from a card menu: re-read the title and find its copies afresh
        viewModelScope.launch {
            graph.matchFixes.changes.collect { c ->
                if (_state.value.versions.none(c::touches)) return@collect
                fixed = c
                load()
            }
        }
        // a watched state written from a card menu (an episode card here): the row updates in place
        viewModelScope.launch {
            graph.watched.changes.collect { c ->
                _state.update { s ->
                    s.copy(
                        episodes = s.episodes.map { WatchedEdit.apply(c, it) },
                        playEpisodes = s.playEpisodes.map { WatchedEdit.apply(c, it) },
                        versions = s.versions.map { WatchedEdit.apply(c, it) },
                        similar = WatchedEdit.applyAll(c, s.similar),
                    )
                }
                synchronized(seasonCache) { seasonCache.replaceAll { _, eps -> eps.map { WatchedEdit.apply(c, it) } } }
            }
        }
    }

    /** Card menu "Mark as watched / unwatched" (every server that has the title); [onFailed] = the server refused it. */
    fun setWatched(item: MediaItem, played: Boolean, onFailed: () -> Unit) = graph.watched.request(item, played, onFailed)

    /** Server data with LumenPlay's local resume memory applied (Play → Resume at the newer position). */
    val state: StateFlow<DetailsUiState> = combine(_state, graph.resume.book, anywhere(), ::withResume)
        .stateIn(viewModelScope, SharingStarted.Eagerly, withResume(_state.value, graph.resume.book.value, graph.settingsStore.state.value.home.watchedAnywhere))

    private fun showMissing() = graph.settingsStore.state.map { it.display.missingEpisodes }.distinctUntilChanged()

    private fun anywhere() = graph.settingsStore.state.map { it.home.watchedAnywhere }.distinctUntilChanged()

    private fun withResume(s: DetailsUiState, b: ResumeBook, anywhere: Boolean): DetailsUiState {
        // local memory first, then every copy follows the one played most recently (cross-server resume)
        val own = if (b.isEmpty) s.versions else s.versions.map(b::apply)
        val watchedOn = WatchedAnywhere.watchedOn(own, b)
        val aligned = CrossResume.align(own)
        // "Watched on any server counts as watched": one watched copy = watched, no resume offered
        val versions = if (anywhere && watchedOn.isNotEmpty()) WatchedAnywhere.markWatched(aligned) else aligned
        var episodes = if (b.isEmpty) s.episodes else s.episodes.map(b::apply)
        val playEpisodes = if (b.isEmpty) s.playEpisodes else s.playEpisodes.map(b::apply)
        // where each episode is watched: this server, and the same episode on the others
        val elsewhere = s.episodesElsewhere.filter { WatchedAnywhere.watched(it, b) }.groupBy({ it.episodeNumber }, { it.server.kind })
        val epWatchedOn = episodes.associate { e ->
            e.key to (listOfNotNull(e.server.kind.takeIf { WatchedAnywhere.watched(e, b) }) + elsewhere[e.episodeNumber].orEmpty())
                .distinct().sortedBy { it.name }
        }.filterValues { it.isNotEmpty() }
        if (anywhere && elsewhere.isNotEmpty()) episodes = episodes.map { e ->
            if (elsewhere.containsKey(e.episodeNumber) && !(e.played && e.resumePositionMs == 0L)) e.copy(played = true, resumePositionMs = 0L) else e
        }
        return s.copy(versions = versions, episodes = episodes, playEpisodes = playEpisodes, watchedOn = watchedOn, episodeWatchedOn = epWatchedOn)
    }

    private suspend fun load() {
        val servers = graph.serverStore.read()
        sources = graph.sources(servers)
        val writable = servers.writable.map { Routes.serverKey(it) }.toSet()
        val src = sources.firstOrNull { Routes.serverKey(it.server) == serverKey }
        if (src == null) { _state.update { it.copy(loading = false, error = it.versions.isEmpty(), writable = writable) }; return }
        val loaded = src.details(itemId)
        if (loaded.exceptionOrNull() is KidsBlockedException) {
            _state.update { DetailsUiState(loading = false, error = true, blocked = true, writable = writable) }
            return
        }
        val detail = loaded.getOrNull()
        if (detail == null) { _state.update { it.copy(loading = false, error = it.versions.isEmpty(), writable = writable) }; return }
        val cached = _state.value.versions.firstOrNull()
        val merged = fixed?.let { c -> MergedTitle(detail, listOf(detail) + c.refreshed.filter { it.key != detail.key && TitleIdentity.same(detail, it) }) }
            ?: graph.snapshot.value?.find(detail.key) ?: TitleIndex.find(detail.key)
        // keep any list-only fields the details response lacks (e.g. folded show art)
        val primary = detail.copy(
            poster = detail.poster ?: cached?.poster,
            backdrop = detail.backdrop ?: cached?.backdrop,
        )
        _state.update { it.copy(versions = listOf(primary) + it.versions.drop(1), writable = writable) }

        val all = graph.homeRepository.versionsOf(primary, merged, sources)
            .let { v -> v.take(1) + ServerHealth.onlineVersions(v.drop(1), graph.serverHealth.unavailable.value) }
        // full metadata for the other versions too (resolution / size for the picker)
        val others = all.drop(1).map { v ->
            viewModelScope.async {
                sources.firstOrNull { it.server == v.server }?.details(v.id)?.getOrNull() ?: v
            }
        }.awaitAll()
        _state.update { s ->
            val all = graph.mediaDeletes.gone.value.let { d -> (listOf(primary) + others).filterNot { DeleteEdit.gone(d, it) } }.ifEmpty { listOf(primary) }
            val keep = userPickedKey?.let { k -> all.indexOfFirst { it.key == k }.takeIf { it >= 0 } }
            s.copy(versions = all, selected = keep ?: defaultIndex(all))
        }
        if (BuildConfig.DEV_LOGS) Log.i("LumenDetails", "versions=${(listOf(primary) + others).map { it.server.kind }} people=${primary.people.size}")

        loadEpisodes(src, primary)
        loadTrailer()
        _state.update { it.copy(loading = false) }
        // last, once the page is complete: it never slows the rest down
        loadSimilar()
    }

    /** "More like this": asked of every server that has the title (GETs); nothing back → no row. */
    private suspend fun loadSimilar() {
        val versions = _state.value.versions
        if (versions.isEmpty() || !SimilarTitles.supports(versions.first().type)) return
        val found = similarRepo.similar(versions, sources)
        _state.update { it.copy(similar = DeleteEdit.applyAll(graph.mediaDeletes.gone.value, found)) }
        if (BuildConfig.DEV_LOGS) Log.i("LumenDetails", "similar=${found.size}")
    }

    private suspend fun loadEpisodes(src: LibrarySource, item: MediaItem) {
        episodesFrom = src to item
        // the show's seasons (one GET): tabs when there is more than one
        val showId = when (item.type) {
            MediaType.SERIES -> item.id
            MediaType.EPISODE -> item.seriesId
            else -> null
        }
        val tabs = showId?.let { src.children(it).getOrNull() }?.let(SeasonTabs::tabs).orEmpty()
        val start = SeasonTabs.opened(tabs, item) { seasonEpisodes(src, item, it.id) }
        val (seasonId, label) = when {
            start >= 0 -> tabs[start].id to tabs[start].label
            item.type == MediaType.EPISODE -> item.seasonId to item.seasonNumber?.let { "Season $it" }
            else -> null to null
        }
        if (seasonId == null) return
        val eps = seasonEpisodes(src, item, seasonId) ?: emptyList()
        _state.update {
            it.copy(episodes = eps, seasonLabel = label, seasons = tabs, seasonIndex = start, playSeasonIndex = start, playEpisodes = eps, missing = emptyList())
        }
        missingCache.clear()
        loadMissing(item)
        if (graph.settingsStore.state.value.home.watchedAnywhere) {
            val season = eps.firstOrNull()?.seasonNumber ?: item.seasonNumber
            if (season != null) loadEpisodesElsewhere(item, season)
        }
    }

    /**
     * The episodes no server has, once the page's own are up (GETs; nothing for Plex-only titles):
     * first the season tabs — empty seasons go, entirely missing ones join when the setting is on —
     * then the shown season's cards.
     */
    private fun loadMissing(item: MediaItem) {
        missingJob?.cancel()
        missingJob = viewModelScope.launch {
            val show = graph.settingsStore.state.value.display.missingEpisodes
            _state.update { it.copy(missing = emptyList(), missingLoading = show) }
            val seasons = MissingEpisodesLoader.seasons(copies(item), sources)
            missingSeasonIds = seasons.missing.map { it.id }.toSet()
            _state.update { s ->
                val play = s.seasons.getOrNull(s.playSeasonIndex)?.id
                val tabs = seasons.tabs(s.seasons, show)
                val at = tabs.indexOfFirst { it.id == s.seasonId }
                val playAt = tabs.indexOfFirst { it.id == play }
                when {
                    at >= 0 -> s.copy(seasons = tabs, seasonIndex = at, playSeasonIndex = playAt)
                    // the shown season itself went (nothing in it): back to Play's
                    playAt >= 0 -> s.copy(
                        seasons = tabs, seasonIndex = playAt, playSeasonIndex = playAt, seasonLabel = tabs[playAt].label,
                        episodes = s.playEpisodes, episodesLoading = false, episodesElsewhere = emptyList(),
                    )
                    else -> s
                }
            }
            loadMissingOfShown(item)
        }
    }

    private suspend fun loadMissingOfShown(item: MediaItem): Unit {
        val s = _state.value
        val id = s.seasonId
        val season = s.seasons.getOrNull(s.seasonIndex)?.number ?: item.seasonNumber
        val found = if (season == null || !graph.settingsStore.state.value.display.missingEpisodes) emptyList()
        else missingCache[season] ?: MissingEpisodesLoader.episodes(season, copies(item), sources).also { missingCache[season] = it }
        _state.update { if (it.seasonId == id) it.copy(missing = found, missingLoading = false) else it }
        // another tab was picked meanwhile: its cards
        if (_state.value.seasonId != id) loadMissingOfShown(item)
    }

    /** Every server's copy of the title, [item]'s first. */
    private fun copies(item: MediaItem): List<MediaItem> = listOf(item) + _state.value.versions.filter { it.key != item.key }

    /** A season's episodes (cached; GET once), in order, without deleted ones; null = the server failed. */
    private suspend fun seasonEpisodes(src: LibrarySource, item: MediaItem, seasonId: String): List<MediaItem>? {
        if (seasonId in missingSeasonIds) return emptyList()
        val eps = synchronized(seasonCache) { seasonCache[seasonId] } ?: src.children(seasonId).getOrNull()
            ?.filter { it.type == MediaType.EPISODE }
            ?.sortedBy { it.episodeNumber ?: Int.MAX_VALUE }
            ?.map { e -> e.copy(poster = item.poster ?: e.poster, seriesTitle = e.seriesTitle ?: item.seriesTitle ?: item.title.takeIf { item.type == MediaType.SERIES }) }
            ?.also { synchronized(seasonCache) { seasonCache[seasonId] = it } }
            ?: return null
        return eps.filterNot { e -> DeleteEdit.gone(graph.mediaDeletes.gone.value, e) }
    }

    /**
     * A season tab picked (the screen debounces focus moves): the row shows that season — at once
     * from the cache, else its skeleton until the GET lands. A later pick wins over a slower one.
     */
    fun selectSeason(index: Int) {
        val s = _state.value
        if (index == s.seasonIndex || index !in s.seasons.indices) return
        val (src, item) = episodesFrom ?: return
        val tab = s.seasons[index]
        seasonJob?.cancel()
        val cached = synchronized(seasonCache) { seasonCache[tab.id] }?.filterNot { e -> DeleteEdit.gone(graph.mediaDeletes.gone.value, e) }
        _state.update {
            it.copy(
                seasonIndex = index, seasonLabel = tab.label,
                episodes = cached ?: emptyList(),
                episodesLoading = cached == null, episodesElsewhere = emptyList(),
                missing = emptyList(), missingLoading = true,
            )
        }
        // (the tabs' own load, still under way, goes on to the season shown by then)
        if (missingJob?.isActive != true) missingJob = viewModelScope.launch { loadMissingOfShown(item) }
        seasonJob = viewModelScope.launch {
            val eps = cached ?: (seasonEpisodes(src, item, tab.id) ?: emptyList()).also { loaded ->
                _state.update { if (it.seasonId == tab.id) it.copy(episodes = loaded, episodesLoading = false) else it }
            }
            val season = eps.firstOrNull()?.seasonNumber ?: tab.number
            if (season != null && graph.settingsStore.state.value.home.watchedAnywhere) loadEpisodesElsewhere(item, season, tab.id)
        }
    }

    /** The same season on the other servers' copies (GETs), so episodes watched there count here. */
    private suspend fun loadEpisodesElsewhere(item: MediaItem, season: Int, tab: String? = _state.value.seasonId) {
        val others = _state.value.versions.filter { it.server != item.server }.distinctBy { it.server }
        val found = others.map { v ->
            viewModelScope.async {
                val src = sources.firstOrNull { it.server == v.server } ?: return@async emptyList()
                val seasonId = when (v.type) {
                    MediaType.EPISODE -> v.seasonId.takeIf { v.seasonNumber == season }
                    MediaType.SERIES -> src.children(v.id).getOrNull().orEmpty()
                        .firstOrNull { it.type == MediaType.SEASON && it.seasonNumber == season }?.id
                    else -> null
                } ?: return@async emptyList()
                src.children(seasonId).getOrNull().orEmpty().filter { it.type == MediaType.EPISODE }
            }
        }.awaitAll().flatten()
        // (only for the season still shown: episode numbers repeat across seasons)
        if (found.isNotEmpty()) _state.update { if (it.seasonId == tab) it.copy(episodesElsewhere = found) else it }
    }

    private suspend fun loadTrailer() {
        val v = _state.value.item ?: return
        val src = sources.firstOrNull { it.server == v.server } ?: return
        val id = src.trailer(v).getOrNull()
        // the server's own trailer always wins over a YouTube one
        _state.update { it.copy(trailerId = id, youtubeTrailerId = if (id == null) v.remoteTrailerYoutubeId else null) }
    }

    /** Remembered choice for this title, else the best-quality copy. */
    private fun defaultIndex(versions: List<MediaItem>): Int {
        if (versions.size < 2) return 0
        val remembered = VersionRanking.titleKey(versions)?.let(graph.versionChoices::get)
        return VersionRanking.pick(versions, remembered)
    }

    fun select(index: Int) {
        val old = _state.value.selected
        if (index == old || index !in _state.value.versions.indices) return
        val v = _state.value.versions[index]
        userPickedKey = v.key
        VersionRanking.titleKey(_state.value.versions)?.let { graph.versionChoices.put(it, "${v.server.kind}:${v.server.id}") }
        _state.update { it.copy(selected = index, trailerId = null, youtubeTrailerId = null, switchSeq = it.switchSeq + 1, switchDir = if (index > old) 1 else -1) }
        viewModelScope.launch { loadTrailer() }
        // a show / an episode: that server's episodes (its own ids, watched marks and resume points), as on web
        if (v.type == MediaType.SERIES || v.type == MediaType.EPISODE) {
            val src = sources.firstOrNull { it.server == v.server } ?: return
            seasonJob?.cancel()
            seasonJob = viewModelScope.launch { loadEpisodes(src, v) }
        }
    }
}
