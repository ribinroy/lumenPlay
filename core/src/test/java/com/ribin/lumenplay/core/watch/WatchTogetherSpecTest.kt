package com.ribin.lumenplay.core.watch

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.add
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

/** spec/cases/watch-together.json against :core (the web port: tv/web/test/watchTogether.test.ts). */
class WatchTogetherSpecTest {
    private val cases: JsonObject by lazy {
        var d: File? = File("").absoluteFile
        while (d != null && !File(d, "spec/cases").isDirectory) d = d.parentFile
        Json.parseToJsonElement(File(d ?: error("repo root not found"), "spec/cases/watch-together.json").readText()).jsonObject
    }

    private fun JsonObject.n(k: String) = getValue(k).jsonPrimitive.double
    private fun JsonObject.b(k: String) = getValue(k).jsonPrimitive.boolean
    private fun list(k: String) = cases.getValue(k).jsonArray.map { it.jsonObject }

    @Test fun messages() = list("messages").forEach { k ->
        same(k.getValue("text").jsonPrimitive.content, k["expect"], json(SyncProtocol.message(k.getValue("text").jsonPrimitive.content)))
    }

    @Test fun access() = list("access").forEach { k ->
        val a = SyncProtocol.access(k.getValue("user").jsonObject)
        same("access", k["expect"], buildJsonObject { put("create", a.create); put("join", a.join) })
    }

    @Test fun timeSync() = list("timeSync").forEach { k ->
        val s = TimeSync()
        k.getValue("trips").jsonArray.forEach { t -> t.jsonArray.map { it.jsonPrimitive.double }.let { s.add(it[0], it[1], it[2], it[3]) } }
        same("timeSync", k["expect"], buildJsonObject { put("offset", s.offset); put("ping", s.ping); put("nextMs", s.nextMs) })
    }

    @Test fun drift() = list("drift").forEach { k ->
        val d = DriftMonitor().apply { restart(0.0) }
        k.getValue("samples").jsonArray.map { it.jsonArray }.forEach { s ->
            val now = s[0].jsonPrimitive.double
            val over = d.rateOver(now)
            val got: JsonElement = when (val c = d.sample(now, s[1].jsonPrimitive.double, k.b("canRate"))) {
                is DriftMonitor.Correction.Rate -> buildJsonObject { put("rate", c.rate) }
                is DriftMonitor.Correction.Seek -> buildJsonObject { put("seek", c.leadMs) }
                null -> if (over) JsonPrimitive("over") else JsonNull
            }
            same("drift/${k["name"]} at $now", s[2], got)
        }
    }

    @Test fun session() = list("session").forEach { k ->
        val s = GroupSession().apply { offset = k.n("offset") }
        k.getValue("steps").jsonArray.map { it.jsonObject }.forEachIndexed { i, st ->
            val now = st.n("now")
            val where = "session/${k["name"]} step $i"
            when {
                "message" in st -> SyncProtocol.message(st["message"].toString())?.let { s.message(it, now) }
                "asked" in st -> s.asked(GroupSession.Asked.valueOf(st.getValue("asked").jsonPrimitive.content), now)
                "lost" in st -> s.lost()
                else -> {
                    val v = st.getValue("view").jsonObject
                    val out = s.step(PlayerView(v["itemId"]?.jsonPrimitive?.contentOrNull, v.n("posMs"), v.n("durationMs"), v.b("playing"), v.b("ready"), v.b("canRate")), now)
                    same(where, st["expect"], buildJsonArray { out.forEach { add(json(it)) } })
                    val phase = s.phase.name.split('_').joinToString("") { p -> p.lowercase().replaceFirstChar(Char::uppercase) }.replaceFirstChar(Char::lowercase)
                    same("$where phase", st["phase"], JsonPrimitive(phase))
                    same("$where wake", st["wake"], s.wakeAt()?.let { JsonPrimitive(it) } ?: JsonNull)
                }
            }
        }
    }

    @Test fun isoTimeKeepsMilliseconds() {
        assertEquals("2026-01-02T20:00:00.000Z", SyncProtocol.isoTime(1767384000000.0))
        assertEquals("2026-01-02T20:00:00.120Z", SyncProtocol.isoTime(1767384000120.2))
    }

    private fun json(e: GroupEffect): JsonObject = buildJsonObject {
        fun report(what: String, pos: Double, playing: Boolean, id: String) { put("do", what); put("posMs", pos); put("playing", playing); put("playlistItemId", id) }
        when (e) {
            is GroupEffect.Open -> { put("do", "open"); put("itemId", e.itemId); put("startMs", e.startMs) }
            GroupEffect.Play -> put("do", "play")
            GroupEffect.Pause -> put("do", "pause")
            is GroupEffect.Seek -> { put("do", "seek"); put("posMs", e.posMs) }
            is GroupEffect.Rate -> { put("do", "rate"); put("rate", e.rate) }
            is GroupEffect.Ready -> report("ready", e.posMs, e.playing, e.playlistItemId)
            is GroupEffect.Buffering -> report("buffering", e.posMs, e.playing, e.playlistItemId)
            is GroupEffect.Ask -> { put("do", "ask"); put("what", if (e.pause) "Pause" else "Unpause") }
            GroupEffect.Close -> put("do", "close")
            is GroupEffect.Notice -> { put("do", "notice"); put("text", e.text) }
        }
    }

    private fun json(m: GroupMessage?): JsonElement = if (m == null) JsonNull else buildJsonObject {
        when (m) {
            is GroupMessage.KeepAlive -> { put("type", "keepAlive"); put("timeoutSec", m.timeoutSec) }
            is GroupMessage.Joined -> { put("type", "joined"); putJsonObject("info") { info(m.info) } }
            GroupMessage.Left -> put("type", "left")
            is GroupMessage.UserJoined -> { put("type", "userJoined"); put("user", m.user) }
            is GroupMessage.UserLeft -> { put("type", "userLeft"); put("user", m.user) }
            is GroupMessage.State -> { put("type", "state"); put("state", m.state.name); put("reason", m.reason) }
            is GroupMessage.Error -> { put("type", "error"); put("error", m.error.name.lowercase()) }
            is GroupMessage.Command -> {
                put("type", "command")
                putJsonObject("command") {
                    val c = m.command
                    put("groupId", c.groupId); put("playlistItemId", c.playlistItemId); put("when", c.whenMs); put("posMs", c.posMs)
                    put("name", c.name.name); put("emittedAt", c.emittedAt)
                }
            }
            is GroupMessage.Queue -> {
                put("type", "queue")
                putJsonObject("queue") {
                    val q = m.queue
                    put("reason", q.reason); put("updatedAt", q.updatedAt); put("index", q.index); put("startMs", q.startMs)
                    putJsonArray("items") { q.items.forEach { i -> addJsonObject { put("itemId", i.itemId); put("playlistItemId", i.playlistItemId) } } }
                }
            }
        }
    }

    private fun JsonObjectBuilder.info(g: GroupInfo) {
        put("id", g.id); put("name", g.name); put("state", g.state.name); put("updatedAt", g.updatedAt)
        putJsonArray("people") { g.people.forEach { add(it) } }
    }

    /** Equal, with numbers compared as numbers (1 = 1.0). */
    private fun same(where: String, want: JsonElement?, got: JsonElement) {
        fun eq(a: JsonElement?, b: JsonElement?): Boolean = when {
            a is JsonObject && b is JsonObject -> a.keys == b.keys && a.keys.all { eq(a[it], b[it]) }
            a is JsonArray && b is JsonArray -> a.size == b.size && a.indices.all { eq(a[it], b[it]) }
            a is JsonPrimitive && b is JsonPrimitive && !a.isString && !b.isString && a.doubleOrNull != null && b.doubleOrNull != null -> abs(a.double - b.double) < 1e-6
            else -> (a ?: JsonNull) == (b ?: JsonNull)
        }
        assertTrue("$where: expected $want, got $got", eq(want, got))
    }
}
