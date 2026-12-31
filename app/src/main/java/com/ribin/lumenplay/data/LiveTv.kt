package com.ribin.lumenplay.data

import com.ribin.lumenplay.core.livetv.GuideStore
import com.ribin.lumenplay.core.livetv.LiveCaps
import com.ribin.lumenplay.core.livetv.LiveChannel
import com.ribin.lumenplay.core.livetv.LiveGuide
import com.ribin.lumenplay.core.livetv.LiveProgram
import com.ribin.lumenplay.core.livetv.LiveStream
import com.ribin.lumenplay.core.livetv.LiveTuner
import com.ribin.lumenplay.core.livetv.LiveTvClient
import com.ribin.lumenplay.core.model.JellyfinSession
import com.ribin.lumenplay.core.net.runSuspendCatching
import com.ribin.lumenplay.data.demo.DemoLive
import com.ribin.lumenplay.data.demo.DemoMode
import com.ribin.lumenplay.ui.player.engine.DeviceCapsProbe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.TimeZone

/**
 * Live TV across the Jellyfin / Emby servers: who offers it ([active] — the tab, the Home row's
 * switch), the channels, the guide, and the one tuner. Lives as long as the process: the tuner
 * has to be given back after the player's screen is gone. Rules: core `livetv`; the web's
 * counterpart is tv/web/src/live/store.ts.
 *
 * Main thread only.
 */
class LiveTv(
    private val scope: CoroutineScope,
    /** The signed-in, reachable Jellyfin / Emby servers. */
    servers: Flow<List<JellyfinSession>>,
    /**
     * THE Live TV switch ([com.ribin.lumenplay.core.kids.KidsManager.liveTv]: off in Kids). Off =
     * nothing is offered, listed or tuned, and what is on ends; the screens only reflect it.
     */
    val allowed: StateFlow<Boolean>,
    private val client: suspend () -> LiveTvClient,
    private val caps: suspend () -> LiveCaps,
) {
    constructor(graph: AppGraph) : this(
        CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
        combine(graph.serverStore.servers, graph.serverHealth.unavailable) { s, off ->
            s.sessions.filterIsInstance<JellyfinSession>().filter { it.server.key !in off }
        },
        graph.kids.liveTv,
        { graph.jellyfinClient().live },
        {
            val caps = DeviceCapsProbe.get(graph.appContext)
            val audio = caps.audioDecoders + caps.passthrough
            LiveCaps(hevc = caps.decoder("hevc") != null, eac3 = "eac3" in audio, ac3 = "ac3" in audio)
        },
    )

    /** The servers that offer Live TV to their signed-in user. */
    private val sessions = MutableStateFlow<List<JellyfinSession>>(emptyList())
    val active: StateFlow<Boolean> = combine(sessions, allowed) { s, ok -> ok && s.isNotEmpty() }.stateIn(scope, SharingStarted.Eagerly, false)

    /** null = not loaded yet. */
    private val _channels = MutableStateFlow<List<LiveChannel>?>(null)
    val channels: StateFlow<List<LiveChannel>?> = _channels.asStateFlow()
    private val _failed = MutableStateFlow(false)
    /** The last read of the channels failed, and there are none to show. */
    val failed: StateFlow<Boolean> = _failed.asStateFlow()

    /** Where the guide ends. */
    var guideEndMs: Long = 0L
        private set

    val guide = GuideStore(scope, System::currentTimeMillis, ::loadWindow)

    /** The one live stream; the player only ever says what it wants. */
    val tuner = LiveTuner<LiveChannel, LiveStream>(scope, ::openStream, ::closeStream)

    /** The channel on now and the one before it ("last channel"), by [LiveChannel.key]; kept while the app runs. */
    var current: String? = null
        private set
    var previous: String? = null
        private set

    /** The player holding the tuner: one that closes late can't take it from the next. */
    private var owner: Any? = null

    private var loadJob: Job? = null
    private var loadedAt = 0L

    init {
        scope.launch { allowed.collect { if (!it) shut() } }
        scope.launch {
            combine(servers, allowed) { list, ok -> if (ok) list else emptyList() }.distinctUntilChanged().collectLatest { list ->
                // a server that left takes its channels with it at once
                sessions.value = sessions.value.filter { it in list }
                _channels.value = _channels.value?.filter { c -> list.any { it.server == c.server } }?.takeIf { it.isNotEmpty() }
                loadedAt = 0L
                var waitMs = RETRY_MS
                while (true) {
                    val answers = coroutineScope { list.map { s -> async { s to offers(s) } }.awaitAll() }
                    sessions.value = answers.filter { (s, r) -> r ?: (s in sessions.value) }.map { it.first }
                    if (answers.none { it.second == null }) break
                    delay(waitMs)
                    waitMs = (waitMs * 2).coerceAtMost(RETRY_MAX_MS)
                }
            }
        }
    }

    /** Live TV went away: what plays gives its tuner back, and nothing of it is remembered. */
    private fun shut() {
        owner = null
        tuner.want(null)
        loadJob?.cancel()
        sessions.value = emptyList()
        _channels.value = null
        _failed.value = false
        guide.setChannels(emptyList())
        current = null
        previous = null
    }

    private suspend fun offers(s: JellyfinSession): Boolean? =
        if (DemoMode.active) DemoLive.on(s.server) else client().available(s).getOrNull()

    /** Read the channels (again, when they are older than a few minutes or [force]). */
    fun refresh(force: Boolean = false) {
        if (!allowed.value || loadJob?.isActive == true) return
        if (!force && _channels.value != null && System.currentTimeMillis() - loadedAt < CHANNELS_FRESH_MS) return
        loadJob = scope.launch {
            _failed.value = false
            val now = System.currentTimeMillis()
            val from = sessions.value
            if (from.isEmpty()) return@launch
            val lists = coroutineScope {
                from.map { s -> async { if (DemoMode.active) DemoLive.channels(s.server) else client().channels(s).getOrNull() } }.awaitAll()
            }
            val ends = coroutineScope { from.map { s -> async { if (DemoMode.active) now + MAX_AHEAD_MS else client().guideEnd(s) } }.awaitAll() }
            guideEndMs = (ends.filterNotNull().maxOrNull() ?: (now + DEFAULT_AHEAD_MS)).coerceIn(now + MIN_AHEAD_MS, now + MAX_AHEAD_MS)
            val all = LiveGuide.sortChannels(lists.filterNotNull().flatten())
            if (all.isEmpty() && lists.any { it == null }) {
                _failed.value = _channels.value.isNullOrEmpty()
                return@launch
            }
            // (a server came or went meanwhile: read again next time)
            loadedAt = if (from == sessions.value) now else 0L
            guide.setChannels(all)
            _channels.value = all
        }
    }

    private suspend fun loadWindow(channels: List<LiveChannel>, fromMs: Long, toMs: Long): Map<String, List<LiveProgram>>? {
        val answers = coroutineScope {
            channels.groupBy { it.server }.map { (server, list) ->
                async {
                    if (DemoMode.active) return@async list.associate { it.key to DemoLive.programs(it.id, fromMs, toMs) }
                    val s = sessions.value.firstOrNull { it.server == server } ?: return@async null
                    val byId = client().programs(s, list.map { it.id }, fromMs, toMs).getOrNull()?.groupBy { it.channelId } ?: return@async null
                    list.associate { it.key to byId[it.id].orEmpty() }
                }
            }.awaitAll()
        }.filterNotNull()
        return if (answers.isEmpty()) null else answers.fold(emptyMap()) { a, b -> a + b }
    }

    /** One channel's programmes around [atMs] (the player's banner; also without the guide open). */
    fun needAround(row: Int, atMs: Long) {
        if (row >= 0) guide.need(LiveGuide.windows(row, row, atMs, atMs + LiveGuide.PAGE_MS, guide.channels.size))
    }

    /** [key] is being watched: it becomes the current channel, the one before it the last. */
    fun watching(key: String) {
        if (key == current) return
        previous = current
        current = key
    }

    fun tune(by: Any, c: LiveChannel) {
        if (!allowed.value) return
        owner = by
        tuner.want(c)
    }

    fun release(by: Any) {
        if (owner !== by) return
        owner = null
        tuner.want(null)
    }

    private suspend fun openStream(c: LiveChannel): Result<LiveStream> = runSuspendCatching {
        val s = sessions.value.firstOrNull { it.server == c.server } ?: error("This server isn't set up any more.")
        val can = caps()
        check(allowed.value)
        client().open(s, c, can).getOrThrow()
    }

    private suspend fun closeStream(s: LiveStream) = client().release(s)

    /** The server's sign of life while a stream is watched (from the player's scope: it ends with the screen). */
    suspend fun progress(s: LiveStream) = client().progress(s)

    suspend fun switchTracks(s: LiveStream, audio: Int?, subtitle: Int?, session: String): LiveStream = client().switchTracks(s, audio, subtitle, session)

    /** End the conversion of a playlist that was replaced (outlives the screen). */
    fun endEncoding(s: LiveStream) { scope.launch { client().endEncoding(s) } }

    companion object {
        private const val RETRY_MS = 30_000L
        private const val RETRY_MAX_MS = 10 * 60_000L
        private const val CHANNELS_FRESH_MS = 10 * 60_000L
        private const val DAY_MS = 24 * 60 * 60_000L
        private const val DEFAULT_AHEAD_MS = 3 * DAY_MS
        private const val MIN_AHEAD_MS = DAY_MS / 2
        private const val MAX_AHEAD_MS = 7 * DAY_MS

        /** The half hour the guide starts with at [nowMs], on this device's clock. */
        fun guideStart(nowMs: Long): Long = LiveGuide.floorStep(nowMs, TimeZone.getDefault().getOffset(nowMs).toLong())
    }
}
