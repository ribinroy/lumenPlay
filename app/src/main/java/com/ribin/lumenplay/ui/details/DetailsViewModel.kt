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
import com.ribin.lumenplay.core.playback.PlayableFiles
import com.ribin.lumenplay.ui.player.TitleResolver
import com.ribin.lumenplay.ui.player.engine.DeviceCapsProbe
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
    /**
     * Every file of the title that can play, the opened copy's first: one entry per file of every
     * server's copy ([PlayableFiles]); a show: one per server.
     */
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
    /** Per episode key, its files when it has more than one (entries, [PlayableFiles]); every season loaded so far. */
    val episodeFiles: Map<String, List<MediaItem>> = emptyMap(),
    /** Per episode key: which of [episodeFiles] plays. */
    val episodePicks: Map<String, Int> = emptyMap(),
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

    /** How many files [e] can play (known before the files themselves are, where the listing counts them). */
    fun fileCount(e: MediaItem): Int = episodeFiles[e.key]?.size ?: e.fileCount

    /** What playing [e] plays: an episode card's chosen file, else [e] itself. */
    fun toPlay(e: MediaItem): MediaItem = episodeFiles[e.key]?.let { it.getOrNull(episodePicks[e.key] ?: 0) } ?: e

    /** A show whose episodes have more than one file somewhere (also in a season seen before: the row stays): its page has the episode version picker. */
    val episodeVersions: Boolean get() = item?.type == MediaType.SERIES && (episodeFiles.isNotEmpty() || episodes.any { fileCount(it) > 1 } || playEpisodes.any { fileCount(it) > 1 })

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
    /** What this device plays as it is, for the default pick (until the page's servers are read: everything). */
    private var fits: (MediaItem) -> Boolean = { true }
    private var filesJob: Job? = null
    /** The user picked a version on this page (then loads never change the selection): its [PlayableFiles.entryKey]. */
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
            entries(versions).let { all -> _state.update { it.copy(versions = all, selected = defaultIndex(all)) } }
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
                        episodeFiles = s.episodeFiles.mapValues { (_, l) -> l.map { WatchedEdit.apply(c, it) } },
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
        var playEpisodes = if (b.isEmpty) s.playEpisodes else s.playEpisodes.map(b::apply)
        // an episode with several library entries: as its newest-played one left it
        val files = s.episodeFiles.mapValues { (_, all) ->
            val copies = CrossResume.align(PlayableFiles.copies(all).map { if (b.isEmpty) it else b.apply(it) }).associateBy { it.key }
            all.map { e -> copies.getValue(e.key).let { c -> e.copy(resumePositionMs = c.resumePositionMs, played = c.played, lastPlayedAtMs = c.lastPlayedAtMs) } }
        }
        fun newest(e: MediaItem): MediaItem = files[e.key]?.firstOrNull { it.key == e.key }
            ?.let { c -> e.copy(resumePositionMs = c.resumePositionMs, played = c.played, lastPlayedAtMs = c.lastPlayedAtMs) } ?: e
        if (files.isNotEmpty()) { episodes = episodes.map(::newest); playEpisodes = playEpisodes.map(::newest) }
        // where each episode is watched: this server, and the same episode on the others
        val elsewhere = s.episodesElsewhere.filter { WatchedAnywhere.watched(it, b) }.groupBy({ it.episodeNumber }, { it.server.kind })
        val epWatchedOn = episodes.associate { e ->
            e.key to (listOfNotNull(e.server.kind.takeIf { WatchedAnywhere.watched(e, b) }) + elsewhere[e.episodeNumber].orEmpty())
                .distinct().sortedBy { it.name }
        }.filterValues { it.isNotEmpty() }
        if (anywhere && elsewhere.isNotEmpty()) episodes = episodes.map { e ->
            if (elsewhere.containsKey(e.episodeNumber) && !(e.played && e.resumePositionMs == 0L)) e.copy(played = true, resumePositionMs = 0L) else e
        }
        return s.copy(versions = versions, episodes = episodes, playEpisodes = playEpisodes, episodeFiles = files, watchedOn = watchedOn, episodeWatchedOn = epWatchedOn)
    }

    private suspend fun load() {
        val servers = graph.serverStore.read()
        sources = graph.sources(servers)
        val settings = graph.settings.read()
        val caps = DeviceCapsProbe.get(getApplication())
        val rules = sources.associate { it.server to TitleResolver.fits(it.session, settings, caps) }
        fits = { e -> rules[e.server]?.invoke(e) ?: true }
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
        _state.update { s ->
            val all = entries(listOf(primary) + s.versions.filter { it.key != primary.key })
            s.copy(versions = all, selected = keepOrDefault(all), writable = writable)
        }

        val all = graph.homeRepository.versionsOf(primary, merged, sources, duplicates = primary.type == MediaType.MOVIE)
            .let { v -> v.take(1) + ServerHealth.onlineVersions(v.drop(1), graph.serverHealth.unavailable.value) }
        // full metadata for the other versions too (resolution / size for the picker)
        val others = all.drop(1).map { v ->
            viewModelScope.async {
                sources.firstOrNull { it.server == v.server }?.details(v.id)?.getOrNull() ?: v
            }
        }.awaitAll()
        _state.update { s ->
            val all = graph.mediaDeletes.gone.value.let { d -> (listOf(primary) + others).filterNot { DeleteEdit.gone(d, it) } }.ifEmpty { listOf(primary) }
                .let(::entries)
            s.copy(versions = all, selected = keepOrDefault(all))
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
        val ownSeasons = showId?.let { src.children(it).getOrNull() }
        val tabs = ownSeasons?.let(SeasonTabs::tabs).orEmpty()
        val start = SeasonTabs.opened(tabs, item) { seasonEpisodes(src, item, it.id) }
        val (seasonId, label) = when {
            start >= 0 -> tabs[start].id to tabs[start].label
            item.type == MediaType.EPISODE -> item.seasonId to item.seasonNumber?.let { "Season $it" }
            else -> null to null
        }
        if (seasonId == null) return
        val eps = seasonEpisodes(src, item, seasonId) ?: emptyList()
        filesJob?.cancel()
        filesJob = null
        _state.update {
            it.copy(episodes = eps, seasonLabel = label, seasons = tabs, seasonIndex = start, playSeasonIndex = start, playEpisodes = eps, missing = emptyList())
        }
        missingCache.clear()
        loadMissing(item)
        if (showId != null) loadFiles(src, item, showId, ownSeasons.orEmpty())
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
    private fun copies(item: MediaItem): List<MediaItem> = PlayableFiles.copies(listOf(item) + _state.value.versions)

    /** A season's episodes (cached; GET once), in order, without deleted ones; null = the server failed. */
    private suspend fun seasonEpisodes(src: LibrarySource, item: MediaItem, seasonId: String): List<MediaItem>? {
        if (seasonId in missingSeasonIds) return emptyList()
        val eps = synchronized(seasonCache) { seasonCache[seasonId] } ?: src.children(seasonId).getOrNull()
            ?.filter { it.type == MediaType.EPISODE }
            ?.sortedBy { it.episodeNumber ?: Int.MAX_VALUE }
            ?.map { asShown(it, item) }
            ?.let { grouped(listOf(it), item) }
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
            addFiles(src, item, tab)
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

    /** [versions] as the picker lists them: a movie / an episode by file, a show by server. */
    private fun entries(versions: List<MediaItem>): List<MediaItem> =
        if (versions.firstOrNull()?.type == MediaType.SERIES) versions.distinctBy { it.server } else PlayableFiles.expand(versions)

    /** Remembered choice for this title (an episode: or its show), else the best file this device plays. */
    private fun defaultIndex(versions: List<MediaItem>): Int = graph.versionChoices.pick(versions, fits)

    private fun keepOrDefault(all: List<MediaItem>): Int =
        userPickedKey?.let { k -> all.indexOfFirst { PlayableFiles.entryKey(it) == k }.takeIf { it >= 0 } } ?: defaultIndex(all)

    private fun asShown(e: MediaItem, item: MediaItem) =
        e.copy(poster = item.poster ?: e.poster, seriesTitle = e.seriesTitle ?: item.seriesTitle ?: item.title.takeIf { item.type == MediaType.SERIES })

    // ---- an episode's files ------------------------------------------------------------------

    /** The show's other copies on its server (the same show in another library), and their seasons' ids by number. */
    private var otherShows: List<MediaItem> = emptyList()
    /** Per season number, every library entry of its episodes, grouped ([PlayableFiles.pair]). */
    private val groupCache = HashMap<Int, List<List<MediaItem>>>()
    /** Each season's own episodes as its server lists them (two files may be two episodes there). */
    private val rawEpisodes = HashMap<Int, List<MediaItem>>()

    /** One card per episode: the groups' first entries, each knowing how many files its episode has. */
    private fun grouped(lists: List<List<MediaItem>>, item: MediaItem): List<MediaItem> {
        val groups = PlayableFiles.pair(lists).map { g -> g.sortedBy { it.key != item.key } } // (an episode's page: its own entry stands for it)
        groups.firstOrNull()?.firstOrNull()?.seasonNumber?.let { n ->
            synchronized(seasonCache) {
                groupCache[n] = groups
                if (lists.size == 1) rawEpisodes[n] = lists[0]
            }
        }
        return groups.map { g -> PlayableFiles.shown(g).copy(fileCount = if (g.size == 1) g[0].fileCount else g.sumOf { PlayableFiles.count(it) }) }
    }

    /**
     * After the page's own episodes are up (so nothing waits for it): the seasons only the show's
     * other copies have, then the shown season's files.
     */
    private fun loadFiles(src: LibrarySource, item: MediaItem, showId: String, own: List<MediaItem>) {
        filesJob = viewModelScope.launch {
            otherShows = graph.episodeFiles.shows.otherCopies(src, showId)
            if (otherShows.isNotEmpty()) {
                val numbers = own.mapNotNull { it.seasonNumber }.toSet()
                val more = otherShows.flatMap { src.children(it.id).getOrNull().orEmpty() }
                    .filter { it.type == MediaType.SEASON && it.seasonNumber != null && it.seasonNumber !in numbers }.distinctBy { it.seasonNumber }
                if (more.isNotEmpty()) _state.update { s ->
                    val shown = s.seasonId
                    val play = s.seasons.getOrNull(s.playSeasonIndex)?.id
                    val tabs = SeasonTabs.ordered(s.seasons + SeasonTabs.tabs(more).filter { t -> s.seasons.none { it.id == t.id } })
                    if (shown == null) s else s.copy(seasons = tabs, seasonIndex = tabs.indexOfFirst { it.id == shown }, playSeasonIndex = tabs.indexOfFirst { it.id == play })
                }
            }
            val s = _state.value
            addFiles(src, item, s.seasons.getOrNull(s.seasonIndex))
        }
    }

    /**
     * [tab]'s episodes completed: the other copies of the show paired in by number, and every
     * episode's files. The row keeps its place (cards keep their keys), only what is new appears.
     */
    private suspend fun addFiles(src: LibrarySource, item: MediaItem, tab: SeasonTabs.Tab?) {
        val number = tab?.number ?: item.seasonNumber ?: return
        val raw = synchronized(seasonCache) { rawEpisodes[number] }.orEmpty()
        val others = graph.episodeFiles.shows.season(src, otherShows, number).map { l -> l.map { asShown(it, item) } }
        val eps = if (others.all { it.isEmpty() }) null else grouped(listOf(raw.filter { it.seriesId !in otherShows.map(MediaItem::id) }) + others, item)
        val groups = synchronized(seasonCache) {
            if (eps != null && tab != null) seasonCache[tab.id] = eps
            groupCache[number]
        } ?: return
        val gone = graph.mediaDeletes.gone.value
        val files = graph.episodeFiles.shows.files(src, groups.map { g -> g.filterNot { DeleteEdit.gone(gone, it) } }.filter { it.isNotEmpty() })
        _state.update { s ->
            val all = s.episodeFiles + files
            val shownEps = eps?.filterNot { DeleteEdit.gone(gone, it) }
            s.copy(
                episodeFiles = all, episodePicks = picks(all),
                episodes = if (shownEps != null && (tab == null || s.seasonId == tab.id)) shownEps else s.episodes,
                playEpisodes = if (shownEps != null && tab != null && s.seasons.getOrNull(s.playSeasonIndex)?.id == tab.id) shownEps else s.playEpisodes,
            )
        }
        // the player finds an episode's other entries there (newest position, watched marks)
        files.values.forEach { all ->
            val own = PlayableFiles.copies(all)
            if (own.size > 1) TitleIndex.put(MergedTitle(own[0], (own + TitleIndex.find(own[0].key)?.versions.orEmpty()).distinctBy { it.key }))
        }
        // an episode's own page: its other entries on this server join its picker
        if (item.type == MediaType.EPISODE) files[item.key]?.let { mine ->
            _state.update { s ->
                val all = s.versions.filter { it.key == item.key } + mine.filter { it.key != item.key } + s.versions.filter { v -> v.key != item.key && mine.none { it.key == v.key } }
                if (all.size == s.versions.size) s else s.copy(versions = all, selected = keepOrDefault(all))
            }
        }
    }

    private fun picks(files: Map<String, List<MediaItem>>): Map<String, Int> = files.mapValues { graph.versionChoices.pick(it.value, fits) }

    /** "Choose version…" / the show page's picker: [episode] plays its file [index] from now on, and the show's others follow. */
    fun chooseFile(episode: MediaItem, index: Int) {
        val files = _state.value.episodeFiles[episode.key] ?: return
        graph.versionChoices.remember(files, files.getOrNull(index) ?: return)
        _state.update { it.copy(episodePicks = picks(it.episodeFiles)) }
    }

    fun select(index: Int) {
        val old = _state.value.selected
        if (index == old || index !in _state.value.versions.indices) return
        val v = _state.value.versions[index]
        val before = _state.value.versions.getOrNull(old)
        userPickedKey = PlayableFiles.entryKey(v)
        graph.versionChoices.remember(_state.value.versions, v)
        if (before?.key == v.key) { // another file of the same entry: the page stays as it is
            _state.update { it.copy(selected = index, switchSeq = it.switchSeq + 1, switchDir = if (index > old) 1 else -1) }
            return
        }
        _state.update { it.copy(selected = index, trailerId = null, youtubeTrailerId = null, switchSeq = it.switchSeq + 1, switchDir = if (index > old) 1 else -1) }
        viewModelScope.launch { loadTrailer() }
        // a show / an episode: that server's episodes (its own ids, watched marks and resume points), as on web
        if (v.type == MediaType.SERIES || v.type == MediaType.EPISODE && v.server != before?.server) {
            val src = sources.firstOrNull { it.server == v.server } ?: return
            seasonJob?.cancel()
            seasonJob = viewModelScope.launch { loadEpisodes(src, v) }
        }
    }
}
