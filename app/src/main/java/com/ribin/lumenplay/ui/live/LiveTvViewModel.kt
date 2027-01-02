package com.ribin.lumenplay.ui.live

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ribin.lumenplay.LumenPlayApp
import com.ribin.lumenplay.core.livetv.GuideCell
import com.ribin.lumenplay.core.livetv.GuideFocus
import com.ribin.lumenplay.core.livetv.GuideMove
import com.ribin.lumenplay.core.livetv.LiveGuide
import com.ribin.lumenplay.core.livetv.LiveProgram
import com.ribin.lumenplay.data.LiveTv
import com.ribin.lumenplay.ui.AppShown
import com.ribin.lumenplay.ui.components.HeaderUser
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** The Live TV screen's two views of the same channels. */
enum class LiveView(val label: String) { CHANNELS("Channels"), GUIDE("Guide") }

/**
 * The Live TV screen (TV and phone): which view, where its focus is, and what the guide has to
 * load for it. The channels and the guide themselves are the app's ([LiveTv]).
 */
class LiveTvViewModel(app: Application) : AndroidViewModel(app) {
    private val graph = (app as LumenPlayApp).graph
    val live: LiveTv = graph.liveTv

    val users: StateFlow<List<HeaderUser>> = graph.serverStore.servers
        .map { s -> s.users.map { (server, user) -> HeaderUser(server, user) } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    var view by mutableStateOf(LiveView.CHANNELS)

    /** Every 15 s: moves the now line, the progress bars and what is on. */
    var nowMs by mutableLongStateOf(System.currentTimeMillis())
        private set

    /** The guide's left end: positions are drawn from here. */
    val baseMs: Long = LiveTv.guideStart(System.currentTimeMillis())
    var focus by mutableStateOf(GuideFocus(0, System.currentTimeMillis(), baseMs))
    /** The first row in view (both views share the focused channel). */
    var topRow by mutableIntStateOf(0)

    /** The guide can't go back before now (on the half hour). */
    val minMs: Long get() = LiveTv.guideStart(nowMs).coerceAtLeast(baseMs)
    val maxMs: Long get() = live.guideEndMs.coerceAtLeast(minMs + LiveGuide.BLOCK_MS)

    init {
        viewModelScope.launch {
            while (true) {
                delay(15_000L)
                AppShown.await()
                nowMs = System.currentTimeMillis()
                // the hours behind us leave the guide
                if (focus.anchorMs < minMs) focus = focus.copy(anchorMs = nowMs)
                if (focus.viewMs < minMs) focus = focus.copy(viewMs = minMs)
                live.refresh()
            }
        }
        // a server came or went, or the tab opened before the servers were asked
        viewModelScope.launch { live.active.collect { live.refresh() } }
        viewModelScope.launch {
            // open on the channel watched last
            live.channels.collect { list ->
                if (list == null) return@collect
                val at = list.indexOfFirst { it.key == live.current }
                if (at >= 0 && focus.row == 0) focus = focus.copy(row = at)
                if (focus.row >= list.size) focus = focus.copy(row = (list.size - 1).coerceAtLeast(0))
            }
        }
    }

    /** A new look at the time (the screen came back). */
    fun wake() {
        nowMs = System.currentTimeMillis()
        live.refresh()
        val at = live.channels.value?.indexOfFirst { it.key == live.current } ?: -1
        if (at >= 0) focus = focus.copy(row = at, anchorMs = if (focus.viewMs <= minMs) nowMs else focus.anchorMs)
    }

    fun cells(row: Int, fromMs: Long, toMs: Long): List<GuideCell> = LiveGuide.cells(live.guide.programs(row), fromMs, toMs)

    fun move(m: GuideMove, spanMs: Long): Boolean {
        val rows = live.channels.value?.size ?: 0
        val next = LiveGuide.move(m, focus, { row -> cells(row, minMs, maxMs) }, rows, minMs, maxMs, spanMs) ?: return false
        focus = next
        return true
    }

    /** The programme the focus is on (guide), or what the focused channel shows now (channels). */
    fun focusedProgram(): LiveProgram? {
        val at = if (view == LiveView.CHANNELS) nowMs else focus.anchorMs
        return LiveGuide.nowNext(live.guide.programs(focus.row), at).now
    }

    /** Load what [first]..[last] × [fromMs]..[toMs] needs. */
    fun need(first: Int, last: Int, fromMs: Long, toMs: Long) =
        live.guide.need(LiveGuide.windows(first, last, fromMs, toMs, live.channels.value?.size ?: 0))
}
