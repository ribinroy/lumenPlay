package com.ribin.lumenplay.ui.phone

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ribin.lumenplay.LumenPlayApp
import com.ribin.lumenplay.core.music.MusicHits
import com.ribin.lumenplay.core.net.runSuspendCatching
import com.ribin.lumenplay.ui.components.HeaderUser
import com.ribin.lumenplay.ui.components.NavTab
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.music.MusicUi
import com.ribin.lumenplay.ui.music.PhoneTunes
import com.ribin.lumenplay.ui.music.Tunes
import com.ribin.lumenplay.ui.music.rememberPageFocus
import com.ribin.lumenplay.ui.music.watchHearts
import com.ribin.lumenplay.ui.search.RecentSearches
import com.ribin.lumenplay.ui.search.SearchViewModel
import com.ribin.lumenplay.ui.settings.Spinner
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** [hits]: null while nothing was asked or the answer isn't there yet; [searching] tells which. */
data class MusicSearchState(val query: String = "", val hits: MusicHits? = null, val searching: Boolean = false, val recent: List<String> = emptyList())

/** LumenMusic's Search: the music part of [SearchViewModel], which asks the servers for films first. */
class MusicSearchViewModel(app: Application) : AndroidViewModel(app) {
    private val music = (app as LumenPlayApp).graph.music
    private val recents = RecentSearches(app)
    private val _state = MutableStateFlow(MusicSearchState(recent = recents.read()))
    val state: StateFlow<MusicSearchState> = _state.asStateFlow()
    private var job: Job? = null

    init {
        // another server came or went: what stands there is asked again
        viewModelScope.launch { combine(music.active, music.epoch) { on, e -> on to e }.collect { search(0L) } }
    }

    fun setQuery(raw: String) {
        val q = raw.take(SearchViewModel.MAX_LEN)
        if (q == _state.value.query) return
        _state.update { it.copy(query = q) }
        search(SearchViewModel.DEBOUNCE_MS)
    }

    private fun search(waitMs: Long) {
        job?.cancel()
        val q = _state.value.query.trim()
        val ask = q.length >= SearchViewModel.MIN_LEN && music.active.value
        val known = if (ask) music.found(q) else null
        _state.update { it.copy(hits = known, searching = ask && known == null) }
        if (!ask || known != null) return
        job = viewModelScope.launch {
            delay(waitMs)
            val hits = runSuspendCatching { music.search(q) }.getOrNull() ?: MusicHits()
            _state.update { it.copy(hits = hits, searching = false) }
        }
    }

    /** The query led somewhere. */
    fun used() {
        val q = _state.value.query.trim()
        if (q.length >= SearchViewModel.MIN_LEN) _state.update { it.copy(recent = recents.add(q)) }
    }
}

@Composable
internal fun MusicSearchScreen(vm: MusicSearchViewModel, ui: MusicUi, users: List<HeaderUser>) {
    val s by vm.state.collectAsState()
    ui.watchHearts()
    val gutter = rememberDims().gutter
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val amb = rememberBackdrop()
    val screen = rememberBackdrop()
    val list = rememberLazyListState()
    val field = remember { FocusRequester() }
    ScrollToTopOnReselect(NavTab.SEARCH) { list.animateScrollToItem(0) }
    LaunchedEffect(Unit) { if (s.query.isEmpty()) runCatching { field.requestFocus() } }
    LaunchedEffect(list) { list.interactionSource.interactions.collect { if (it is DragInteraction.Start) { keyboard?.hide(); focus.clearFocus() } } }
    Box(Modifier.fillMaxSize().background(LumenColors.Bg)) {
        CompositionLocalProvider(LocalPageBackdrop provides amb, LocalScreenBackdrop provides screen) {
            Box(Modifier.fillMaxSize().backdropSource(screen)) {
                PhoneAmbient(LumenColors.DefaultAmbient, Modifier.backdropSource(amb))
                LazyColumn(Modifier.fillMaxSize().imePadding(), list, contentPadding = PaddingValues(bottom = 16.dp + LocalTabBarSpace.current)) {
                    item("field") {
                        Spacer(Modifier.windowInsetsPadding(WindowInsets.statusBars).height(TOP_BAR_H + FIELD_H)) // its place: it stays over the list, as in PhoneSearch
                        if (s.query.isEmpty() && s.recent.isNotEmpty()) LazyRow(
                            Modifier.padding(top = 12.dp), contentPadding = PaddingValues(horizontal = gutter), horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) { items(s.recent, key = { it }) { q -> Recent(q) { vm.setQuery(q) } } }
                    }
                    val hits = s.hits
                    when {
                        hits != null && hits.isEmpty -> item("none") { Txt("Nothing matches “${s.query.trim()}”", PT.Body, Modifier.padding(start = gutter, top = 28.dp), maxLines = 2) }
                        hits != null -> Tunes.of(hits).forEach { row ->
                            item("music-${row.id}") { PhoneTunes(ui, row, rememberPageFocus(""), gutter) { focus.clearFocus(); vm.used() } }
                        }
                        s.searching -> item("searching") { Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) { Spinner(size = 20.dp) } }
                        else -> item("intro") {
                            Column(Modifier.padding(start = gutter, end = gutter, top = 30.dp)) {
                                Txt("Search your music", LumenType.style(TvScale.sp(15f), FontWeight.ExtraBold, Color.White))
                                Txt("Artists · Albums · Songs · Playlists — on every server", PT.HeroMeta, Modifier.padding(top = 6.dp), maxLines = 2)
                            }
                        }
                    }
                }
            }
            TopBar(users, list::scrolled, below = FIELD_H)
            SearchField(
                s.query, "Songs, albums, artists", vm::setQuery,
                Modifier.windowInsetsPadding(WindowInsets.statusBars).padding(top = TOP_BAR_H, start = gutter, end = gutter).focusRequester(field),
                onDone = { focus.clearFocus() },
            )
        }
    }
}

@Composable
private fun Recent(query: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Row(
        Modifier.press(0.96f, onClick = onClick).background(LumenColors.Card, shape).border(1.dp, LumenColors.Border, shape).padding(start = 12.dp, end = 14.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlyphIcon(Glyph.REPLAY, LumenColors.Muted, size = 14.dp)
        Txt(query, PT.Button.copy(color = LumenColors.Text2, fontWeight = FontWeight.SemiBold), Modifier.padding(start = 8.dp).widthIn(max = 200.dp))
    }
}
