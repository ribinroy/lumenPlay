package com.ribin.lumenplay.core.watch

import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.net.HttpStatusException
import com.ribin.lumenplay.core.net.runSuspendCatching
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.min

/** The player, as the group drives it. */
interface PlayerPort {
    val item: MediaItem?

    /** (its `itemId` is filled in by the hub) */
    fun view(): PlayerView
    fun play()
    fun pause()
    fun seek(ms: Long)
    fun rate(r: Float)
    fun notice(text: String)

    /** The group's title changed: play that one instead. */
    fun open(item: MediaItem, startMs: Long)
    fun close()
}

enum class GroupLink { OFF, STARTING, ON, RECONNECTING }

data class OpenGroup(val serverId: String, val info: GroupInfo)

/** What the screens show. */
data class TogetherState(
    val link: GroupLink = GroupLink.OFF,
    val groups: List<OpenGroup> = emptyList(),
    val name: String = "",
    val people: List<String> = emptyList(),
    /** In a group with no title on (and no player). */
    val idle: Boolean = false,
    /** The queue's next title (its server id), null at the end. */
    val nextId: String? = null,
    /** What the user may do, per server id. */
    val access: Map<String, GroupAccess> = emptyMap(),
) {
    val active: Boolean get() = link != GroupLink.OFF

    /** The title's Jellyfin copy to watch together (the first of [copies] the user may), or null: not offered. */
    fun offer(copies: List<MediaItem>): MediaItem? = copies.firstOrNull { c ->
        val a = access[c.server.id]
        c.server.kind == ServerKind.JELLYFIN && (c.type == MediaType.MOVIE || c.type == MediaType.EPISODE) && a != null &&
            (a.create || (a.join && groupsOn(c.server.id).isNotEmpty()))
    }

    fun mayCreate(serverId: String): Boolean = access[serverId]?.create == true
    fun groupsOn(serverId: String): List<OpenGroup> = groups.filter { it.serverId == serverId }
}

/** What the hub needs from the app. */
interface TogetherHost {
    /** A client per connected Jellyfin server (not Emby). */
    suspend fun clients(): List<GroupClient>
    suspend fun item(serverId: String, id: String): MediaItem?
    fun openPlayer(item: MediaItem, startMs: Long)

    /** A notice while no player is up. */
    fun say(text: String)

    /** Kids is who's watching (or it isn't known yet): there is no Watch together. */
    fun blocked(): Boolean
}

/**
 * Watch together (web src/watchTogether/hub.ts): the one group this app is in — joined over
 * Jellyfin's SyncPlay ([SyncPlayClient]), kept in step by [GroupSession] — and the open groups it
 * can offer. Jellyfin only: Plex's Watch Together has no public API and Emby has nothing compatible.
 *
 * Leaving the player leaves the group (unless the group itself changes or ends the title); so
 * does the app going to the background. A dropped connection joins again by itself.
 *
 * THE Kids choke point: someone else picks what a group plays, so while [TogetherHost.blocked]
 * nothing here is offered, asked for, joined or kept ([shut]).
 *
 * Everything runs on [scope]'s one thread (the app: Main); [now] is this device's clock, ms.
 */
class WatchTogether(private val host: TogetherHost, private val scope: CoroutineScope, val now: () -> Double = ::deviceNow) {
    private val _state = MutableStateFlow(TogetherState())
    val state: StateFlow<TogetherState> = _state.asStateFlow()

    private class Run(val client: GroupClient) {
        val session = GroupSession()
        val sync = TimeSync()
        var socket: GroupSocket? = null
        var groupId = ""
        var joined: CompletableDeferred<Unit>? = null
        var tick: Job? = null
        var time: Job? = null
        var beat: Job? = null
        var silent: Job? = null
        var opening: String? = null

        /** The group has a title (or is getting one): what plays here isn't put to it. */
        var queued = false
        var creating = false
        val jobs = ArrayList<Job>()
    }

    private var run: Run? = null
    private var port: PlayerPort? = null
    private var swapping = false
    private var link = GroupLink.OFF
    private var groups: List<OpenGroup> = emptyList()
    private val known = HashMap<String, Pair<Double, GroupAccess>>()
    private var lastList = -1e12

    val active: Boolean get() = link != GroupLink.OFF

    /** Not blocked, as last told by [blockChanged]: what [follow] and [primeWhenOpen] wait for. */
    private val open = MutableStateFlow(!host.blocked())

    /** Kids is on: out of the group and nothing known is kept. True = don't go on. Asked before anything is done. */
    private fun shut(): Boolean {
        if (!host.blocked()) return false
        val had = groups.isNotEmpty() || known.isNotEmpty() || active
        known.clear()
        groups = emptyList()
        if (active) leave()
        if (had) changed()
        return true
    }

    /** Kids was started or left (or is known now): out at once; back again only as an offer, never in the old group. */
    fun blockChanged() {
        lastList = -1e12
        open.value = !shut()
        changed()
    }

    private fun changed() {
        val s = run?.session
        _state.value = TogetherState(
            link, groups, s?.info?.name.orEmpty(), s?.info?.people.orEmpty(),
            idle = link == GroupLink.ON && port == null && s?.phase == GroupSession.Phase.IDLE,
            nextId = s?.next?.itemId, access = known.mapValues { it.value.second },
        )
    }

    // ── what may be offered ──────────────────────────────────────────────────────────────
    /** Ask every Jellyfin server what this user may do (remembered for half an hour). */
    suspend fun prime() {
        if (shut()) return
        host.clients().forEach { c ->
            val key = c.serverId
            val had = known[key]
            if (had != null && now() - had.first < ACCESS_TTL_MS) return@forEach
            runSuspendCatching { c.access() }.onSuccess { known[key] = now() to it }
        }
        if (!shut()) changed() // (started meanwhile)
    }

    /** [prime] now, or as soon as it isn't blocked. */
    suspend fun primeWhenOpen() { open.first { it }; prime() }

    /** Another user is signed in (a profile switch, a new sign-in): nothing known holds. */
    fun forget() { known.clear(); groups = emptyList(); lastList = -1e12; if (active) leave() else changed() }

    /** While a page that offers groups is in front: looks the open groups up now and then (until cancelled). */
    suspend fun follow() {
        delay((lastList + LIST_EVERY_MS / 3 - now()).toLong().coerceAtLeast(0))
        while (true) { open.first { it }; refresh(); delay(LIST_EVERY_MS) }
    }

    suspend fun refresh() {
        if (shut()) return
        lastList = now()
        prime()
        val clients = host.clients().filter { known[it.serverId]?.second?.join == true }
        groups = coroutineScope {
            clients.map { c ->
                async {
                    runSuspendCatching { c.groups().map { OpenGroup(c.serverId, it) } }
                        .onFailure { if ((it as? HttpStatusException)?.code == 403) known.remove(c.serverId) }.getOrDefault(emptyList())
                }
            }.awaitAll().flatten()
        }
        if (!shut()) changed() // (started meanwhile)
    }

    // ── starting, joining, leaving ───────────────────────────────────────────────────────
    /** Start a group on [item]'s server, playing [item] (and, an episode, the ones after it) from [startMs]. */
    fun create(item: MediaItem, startMs: () -> Long) = begin(item.server.id, FAILED) { r ->
        r.queued = true
        r.creating = true
        connect(r)
        joining(r) { r.client.create(groupName(r.client.userName, item)) }
        val ids = r.client.idsFrom(item)
        r.client.setQueue(ids, startMs().toDouble())
    }

    fun join(g: OpenGroup) = begin(g.serverId, JOIN_FAILED) { r ->
        r.groupId = g.info.id
        connect(r)
        joining(r) { r.client.join(g.info.id) }
        if (g.info.state == GroupState.Idle) say(IDLE)
    }

    private fun begin(serverId: String, failed: String, start: suspend (Run) -> Unit) {
        if (shut() || active) return
        link = GroupLink.STARTING
        changed()
        scope.launch {
            val client = runSuspendCatching { host.clients() }.getOrDefault(emptyList()).firstOrNull { it.serverId == serverId }
            if (shut() || client == null || link != GroupLink.STARTING || run != null) {
                if (run == null) { link = GroupLink.OFF; changed() }
                return@launch
            }
            val r = Run(client)
            run = r
            runSuspendCatching { start(r) }.onFailure { e ->
                if (run !== r) return@onFailure
                val denied = (e as? HttpStatusException)?.code == 403
                if (denied) known.remove(client.serverId)
                end(if (denied) DENIED else failed, tellServer = true)
            }
        }
    }

    /** Leave the group (the player plays on alone). */
    fun leave(text: String? = null) { if (run == null && link == GroupLink.STARTING) { link = GroupLink.OFF; changed() } else end(text, tellServer = true) }

    private fun end(text: String?, tellServer: Boolean) {
        val r = run ?: return
        run = null
        link = GroupLink.OFF
        listOfNotNull(r.tick, r.time, r.beat, r.silent).plus(r.jobs).forEach { it.cancel() }
        // (not one of the run's jobs: the last word goes out)
        if (tellServer) scope.launch { withTimeoutOrNull(LEAVE_MS) { runSuspendCatching { r.client.leave() } }; r.socket?.close() } else r.socket?.close()
        port?.rate(1f)
        text?.let(::say)
        lastList = -1e12
        changed()
    }

    /** A notice in the player, or over the page that is up. */
    fun say(text: String) { port?.notice(text) ?: host.say(text) }

    /** The socket up and the clocks compared. */
    private suspend fun connect(r: Run) {
        val up = CompletableDeferred<Unit>()
        r.socket = r.client.connect(object : SocketEvents {
            private fun on(block: () -> Unit) { scope.launch(start = CoroutineStart.DEFAULT) { if (run === r) block() } }
            override fun open(everyMs: Long) = on { beat(r, everyMs); up.complete(Unit) }
            override fun message(m: GroupMessage?) = on { r.silent?.cancel(); r.silent = null; if (m != null) message(r, m) }
            override fun down() = on {
                if (!up.completeExceptionally(NoConnection()) && link == GroupLink.ON) dropped(r)
            }
        })
        withTimeout(CONNECT_MS) { up.await() }
        r.sync.restart()
        measure(r)
        if (run !== r) throw NoConnection() // left meanwhile: [end] has been, nobody would stop the clock below
        r.time?.cancel()
        r.time = scope.launch {
            while (isActive) {
                delay(r.sync.nextMs)
                runSuspendCatching { measure(r) }.onFailure { delay(10_000) }
            }
        }
    }

    /** A KeepAlive now and then; no sign of life after one: the connection is dead. */
    private fun beat(r: Run, everyMs: Long) {
        r.beat?.cancel()
        r.beat = scope.launch {
            while (isActive) {
                delay(everyMs)
                if (r.silent == null) r.silent = scope.launch { delay(SILENT_MS); r.silent = null; if (run === r && link == GroupLink.ON) dropped(r) }
                r.socket?.keepAlive()
            }
        }
    }

    /** [ask] and wait until the server says we're in. */
    private suspend fun joining(r: Run, ask: suspend () -> Unit) {
        if (shut() || run !== r) throw NoConnection() // left while the socket came up
        val inside = CompletableDeferred<Unit>()
        r.joined = inside
        try {
            ask()
            withTimeout(JOIN_WAIT_MS) { inside.await() }
        } finally { r.joined = null }
    }

    private suspend fun measure(r: Run) {
        val sent = now()
        val (a, b) = r.client.time()
        r.sync.add(sent, a, b, now())
        r.session.offset = r.sync.offset
        if (run === r && link == GroupLink.ON) runSuspendCatching { r.client.ping(r.sync.ping) } // (only members may)
    }

    private fun dropped(r: Run) {
        link = GroupLink.RECONNECTING
        listOfNotNull(r.beat, r.time, r.silent).forEach { it.cancel() }
        r.silent = null
        r.socket?.close()
        r.socket = null
        r.session.lost()
        say(LOST)
        changed()
        r.jobs += scope.launch {
            val since = now()
            var i = 0
            while (run === r) {
                delay(BACKOFF_MS[min(i++, BACKOFF_MS.size - 1)])
                if (shut()) return@launch
                val again = runSuspendCatching { connect(r); joining(r) { r.client.join(r.groupId) } }
                if (run !== r) return@launch
                if (again.isSuccess) { say(BACK); return@launch }
                r.socket?.close()
                r.socket = null
                if (again.exceptionOrNull() is GroupGone || now() - since > GIVE_UP_MS) { end(ENDED, tellServer = false); return@launch }
            }
        }
    }

    private fun message(r: Run, m: GroupMessage) {
        if (shut()) return
        if (m is GroupMessage.Error || m == GroupMessage.Left) {
            if (r.joined?.completeExceptionally(GroupGone()) != true) end(ENDED, tellServer = false)
            return
        }
        r.session.message(m, now())
        when (m) {
            is GroupMessage.Queue -> { r.queued = true; r.creating = false }
            is GroupMessage.Joined -> if (!r.creating) r.queued = m.info.state != GroupState.Idle
            is GroupMessage.Command -> if (m.command.name == CommandName.Stop && r.session.current != null && r.session.phase == GroupSession.Phase.IDLE) r.queued = false
            else -> Unit
        }
        if (m is GroupMessage.Joined) { r.groupId = m.info.id; link = GroupLink.ON; r.joined?.complete(Unit) }
        changed()
        tick(r)
    }

    // ── the player ───────────────────────────────────────────────────────────────────────
    fun attach(p: PlayerPort) { port = p; swapping = false; run?.let { it.opening = null; tick(it) }; changed() }

    /** The player closed: out of the group, unless the group itself ended the title. */
    fun detach(p: PlayerPort) {
        if (port !== p) return
        port = null
        if (!swapping) leave()
        swapping = false
        changed()
    }

    private fun tick(r: Run) {
        if (run !== r) return
        r.tick?.cancel()
        r.tick = scope.launch {
            while (!shut() && run === r) {
                val at = now()
                val p = port
                val item = p?.item
                val v = if (p == null) PlayerView() else p.view().copy(itemId = item?.takeIf { it.server.id == r.client.serverId }?.let { SyncProtocol.guid(it.id) } ?: "")
                if (item != null && v.ready && !r.queued && link == GroupLink.ON && r.session.phase == GroupSession.Phase.IDLE &&
                    item.server.id == r.client.serverId && (item.type == MediaType.MOVIE || item.type == MediaType.EPISODE)
                ) {
                    // a group without a title: what is opened here is what everyone watches
                    r.queued = true
                    r.session.asked(GroupSession.Asked.Next, at)
                    send(r) { setQueue(idsFrom(item), v.posMs) }
                }
                r.session.step(v, at).forEach { if (run === r) perform(r, it) }
                val wake = r.session.wakeAt()
                delay(if (wake != null && wake > at) min(TICK_MS, (wake - at).toLong()).coerceAtLeast(1) else TICK_MS)
            }
        }
    }

    private fun perform(r: Run, e: GroupEffect) {
        val p = port
        when (e) {
            is GroupEffect.Open -> open(r, e.itemId, e.startMs.toLong())
            GroupEffect.Play -> p?.play()
            GroupEffect.Pause -> p?.pause()
            is GroupEffect.Seek -> p?.seek(e.posMs.toLong())
            is GroupEffect.Rate -> p?.rate(e.rate.toFloat())
            is GroupEffect.Ready -> { val t = now() + r.session.offset; send(r) { report(true, t, e.posMs, e.playing, e.playlistItemId) } }
            is GroupEffect.Buffering -> { val t = now() + r.session.offset; send(r) { report(false, t, e.posMs, e.playing, e.playlistItemId) } }
            is GroupEffect.Ask -> send(r) { if (e.pause) pause() else unpause() }
            GroupEffect.Close -> if (p != null) { swapping = true; p.close() }
            is GroupEffect.Notice -> say(e.text)
        }
    }

    private fun send(r: Run, what: suspend GroupClient.() -> Unit) {
        // (undispatched: requests leave in the order they were made)
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            runSuspendCatching { r.client.what() }.onFailure { if (run === r && link == GroupLink.ON) say(UNREACHABLE) }
        }
    }

    private fun open(r: Run, itemId: String, startMs: Long) {
        r.opening = itemId
        r.jobs += scope.launch {
            val item = runSuspendCatching { host.item(r.client.serverId, itemId) }.getOrNull()
            if (shut() || run !== r || r.opening != itemId) return@launch // left, or the group moved on
            if (item == null) { leave(NO_TITLE); return@launch }
            port?.open(item, startMs) ?: host.openPlayer(item, startMs)
        }
    }

    // ── what the user does in the player acts on the group (true: handled here) ──────────
    private fun request(what: GroupSession.Asked, go: suspend GroupClient.() -> Unit): Boolean {
        if (shut()) return false
        val r = run ?: return false
        // (no title in the group: this player is on its own)
        if (link == GroupLink.STARTING || r.session.phase == GroupSession.Phase.IDLE) return false
        if (link == GroupLink.RECONNECTING) { say(LOST); return true }
        r.session.asked(what, now())
        send(r, go)
        return true
    }

    /** Play / pause for everyone. While the group waits for someone, play starts it without them. */
    fun toggle(): Boolean {
        val p = port ?: return false
        if (p.view().playing) return request(GroupSession.Asked.Pause) { pause() }.also { if (it && link == GroupLink.ON) p.pause() }
        return request(GroupSession.Asked.Unpause) { unpause() }
    }

    fun seek(ms: Long): Boolean = request(GroupSession.Asked.Seek) { seek(ms.toDouble()) }

    fun next(): Boolean {
        val r = run?.takeIf { link != GroupLink.STARTING && it.session.phase != GroupSession.Phase.IDLE } ?: return false
        val cur = r.session.current
        if (cur == null || r.session.next == null) return true
        return request(GroupSession.Asked.Next) { next(cur.playlistItemId) }
    }

    /** Another title (the episode shelf): the queue's own entry, else a new queue from there. */
    fun playItem(item: MediaItem, startMs: Long): Boolean = request(GroupSession.Asked.Next) {
        val hit = run?.session?.queue?.items?.firstOrNull { it.itemId == SyncProtocol.guid(item.id) }
        if (hit != null) setItem(hit.playlistItemId)
        else setQueue(idsFrom(item), startMs.toDouble())
    }

    /** What is queued for [item]: itself, or (an episode) it and the ones after it. */
    private suspend fun GroupClient.idsFrom(item: MediaItem): List<String> {
        val series = item.seriesId
        return if (item.type == MediaType.EPISODE && series != null) episodesFrom(series, item.id) else listOf(item.id)
    }

    /** The server says the group is no more (or not for us). */
    private class GroupGone : IllegalStateException("gone")
    private class NoConnection : IllegalStateException("no connection")

    companion object {
        const val TITLE = "Watch together"
        const val ENDED = "Watch together has ended"
        const val LEFT = "You left the group"
        const val LOST = "Connection to the group lost. Reconnecting…"
        const val BACK = "Back in the group"
        const val FAILED = "Couldn't start watching together"
        const val JOIN_FAILED = "Couldn't join the group"
        const val DENIED = "Your Jellyfin user may not do this"
        const val NO_TITLE = "Can't open the title the group is watching"
        const val UNREACHABLE = "Couldn't reach the group"
        const val IDLE = "The group hasn't picked a title yet"

        private const val TICK_MS = 200L
        private const val LIST_EVERY_MS = 30_000L
        private const val ACCESS_TTL_MS = 30 * 60_000.0
        private const val JOIN_WAIT_MS = 8000L
        private const val CONNECT_MS = 12_000L
        private const val SILENT_MS = 10_000L
        private const val LEAVE_MS = 5000L
        private const val GIVE_UP_MS = 120_000.0
        private val BACKOFF_MS = longArrayOf(500, 1000, 2000, 4000, 8000, 15_000)

        /** The group's name in every client's list: who, and what ("anna · Paper Lanterns"). */
        fun groupName(user: String, item: MediaItem): String {
            val t = if (item.type == MediaType.EPISODE) item.seriesTitle ?: item.title else item.title
            val s = "${user.ifBlank { "LumenPlay" }} · $t"
            return if (s.length > 60) s.take(59) + "…" else s
        }

        fun watching(n: Int): String = "${n.coerceAtLeast(1)} watching"

        private val bootMs = System.currentTimeMillis() - System.nanoTime() / 1e6
        private fun deviceNow(): Double = bootMs + System.nanoTime() / 1e6
    }
}
