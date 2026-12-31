package com.ribin.lumenplay.core.watch

import com.ribin.lumenplay.core.util.Js
import com.ribin.lumenplay.core.util.obj
import com.ribin.lumenplay.core.util.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import java.time.Instant
import kotlin.math.roundToLong

/*
 * Jellyfin SyncPlay on the wire (web src/watchTogether/protocol.ts, the same
 * spec/cases/watch-together.json): the WebSocket messages and the times in them. Read from the
 * server's source (10.10.7 and 12.4: Emby.Server.Implementations/SyncPlay,
 * MediaBrowser.Model/SyncPlay) and checked against a 10.10.7 server. Pure.
 */

const val SYNC_TICKS_PER_MS = 10_000L

enum class GroupState { Idle, Waiting, Paused, Playing }

/** [people] = user names as the server lists them; [updatedAt] = server time (epoch ms). */
data class GroupInfo(val id: String, val name: String, val state: GroupState, val people: List<String>, val updatedAt: Double)

data class GroupQueueItem(val itemId: String, val playlistItemId: String)

data class GroupQueue(val reason: String, val updatedAt: Double, val items: List<GroupQueueItem>, val index: Int, val startMs: Double)

enum class CommandName { Unpause, Pause, Stop, Seek }

/** "Do [name] at server time [whenMs], at [posMs]". */
data class GroupCommand(val groupId: String, val playlistItemId: String, val whenMs: Double, val posMs: Double, val name: CommandName, val emittedAt: Double)

enum class GroupError { Gone, Library, Denied }

sealed interface GroupMessage {
    data class KeepAlive(val timeoutSec: Int) : GroupMessage
    data class Command(val command: GroupCommand) : GroupMessage
    data class Joined(val info: GroupInfo) : GroupMessage
    data object Left : GroupMessage
    data class UserJoined(val user: String) : GroupMessage
    data class UserLeft(val user: String) : GroupMessage
    data class State(val state: GroupState, val reason: String) : GroupMessage
    data class Queue(val queue: GroupQueue) : GroupMessage
    data class Error(val error: GroupError) : GroupMessage
}

/** The user's `Policy.SyncPlayAccess`: what the feature may offer. */
data class GroupAccess(val create: Boolean = false, val join: Boolean = false)

object SyncProtocol {
    /** Guids come with and without dashes; compared without. */
    fun guid(v: String?): String = v.orEmpty().replace("-", "").lowercase()

    private val TIME = Regex("""^(\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d)(?:\.(\d+))?(?:Z|\+00:00)?$""")

    /** "2026-01-02T03:04:05.1234567Z" → epoch ms (.NET sends up to seven decimals); null = no time. */
    fun serverTime(v: String?): Double? {
        val m = TIME.matchEntire(v ?: return null) ?: return null
        val s = runCatching { Instant.parse(m.groupValues[1] + "Z") }.getOrNull() ?: return null
        return (s.toEpochMilli() + (m.groupValues[2].padEnd(3, '0').take(3).toLong())).toDouble()
    }

    /** Epoch ms → what the server reads ("…05.123Z"). */
    fun isoTime(ms: Double): String {
        val s = Instant.ofEpochMilli(ms.roundToLong()).toString() // "…05Z" on a whole second
        return if (s.contains('.')) s else s.removeSuffix("Z") + ".000Z"
    }

    private fun state(v: String?): GroupState = GroupState.entries.firstOrNull { it.name == v } ?: GroupState.Idle
    private fun ticksMs(v: JsonElement?): Double = ((v as? JsonPrimitive)?.doubleOrNull ?: 0.0).div(SYNC_TICKS_PER_MS).roundToLong().coerceAtLeast(0).toDouble()

    /** A group as /SyncPlay/List and GroupJoined give it; null = not one. */
    fun group(o: JsonObject?): GroupInfo? {
        val id = guid(o?.str("GroupId"))
        if (o == null || id.isEmpty()) return null
        val people = (o["Participants"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotEmpty) }
        return GroupInfo(id, o.str("GroupName").orEmpty(), state(o.str("State")), people, serverTime(o.str("LastUpdatedAt")) ?: 0.0)
    }

    private fun queue(o: JsonObject): GroupQueue {
        val items = (o["Playlist"] as? JsonArray).orEmpty().map { x ->
            val i = x as? JsonObject
            GroupQueueItem(guid(i?.str("ItemId")), guid(i?.str("PlaylistItemId")))
        }
        val index = (o["PlayingItemIndex"] as? JsonPrimitive)?.intOrNull ?: -1
        return GroupQueue(o.str("Reason").orEmpty(), serverTime(o.str("LastUpdate")) ?: 0.0, items, if (index in items.indices) index else -1, ticksMs(o["StartPositionTicks"]))
    }

    /** One WebSocket message; null = not about groups (or not understood). Never throws. */
    fun message(text: String): GroupMessage? {
        val o = runCatching { Js.parseObject(text) }.getOrNull() ?: return null
        val data = o["Data"] as? JsonObject
        when (o.str("MessageType")) {
            "ForceKeepAlive" -> return GroupMessage.KeepAlive((o["Data"] as? JsonPrimitive)?.intOrNull?.takeIf { it > 0 } ?: 60)
            "SyncPlayCommand" -> {
                val d = data ?: return null
                val name = CommandName.entries.firstOrNull { it.name == d.str("Command") } ?: return null
                val at = serverTime(d.str("When")) ?: return null
                return GroupMessage.Command(GroupCommand(guid(d.str("GroupId")), guid(d.str("PlaylistItemId")), at, ticksMs(d["PositionTicks"]), name, serverTime(d.str("EmittedAt")) ?: at))
            }
            "SyncPlayGroupUpdate" -> Unit
            else -> return null
        }
        val d = data ?: return null
        val name = (d["Data"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        return when (d.str("Type")) {
            "GroupJoined" -> group(d.obj("Data"))?.let(GroupMessage::Joined)
            "GroupLeft", "NotInGroup" -> GroupMessage.Left
            "UserJoined" -> GroupMessage.UserJoined(name)
            "UserLeft" -> GroupMessage.UserLeft(name)
            "StateUpdate" -> GroupMessage.State(state(d.obj("Data")?.str("State")), d.obj("Data")?.str("Reason").orEmpty())
            "PlayQueue" -> GroupMessage.Queue(queue(d.obj("Data") ?: JsonObject(emptyMap())))
            "GroupDoesNotExist" -> GroupMessage.Error(GroupError.Gone)
            "LibraryAccessDenied" -> GroupMessage.Error(GroupError.Library)
            // (10.10 and older only)
            "CreateGroupDenied", "JoinGroupDenied", "SyncPlayIsDisabled" -> GroupMessage.Error(GroupError.Denied)
            else -> null
        }
    }

    fun access(user: JsonObject): GroupAccess {
        val v = user.obj("Policy")?.str("SyncPlayAccess")
        return GroupAccess(create = v == "CreateAndJoinGroups", join = v == "CreateAndJoinGroups" || v == "JoinGroups")
    }
}
