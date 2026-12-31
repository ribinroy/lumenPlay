package com.ribin.lumenplay.core.livetv

import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.float
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.time.Instant

/** `spec/cases/live-guide.json` and `live-tuner.json`, shared with the web app (tv/web/test/live.test.ts). */
@OptIn(ExperimentalCoroutinesApi::class)
class LiveSpecCasesTest {
    private val guide = load("live-guide")
    private val tuner = load("live-tuner")

    @Test fun sortChannels() = each(guide, "sortChannels") { k ->
        val list = k.a("channels").map { it.jsonArray }.map {
            LiveChannel(Server(ServerKind.JELLYFIN, "j", "J"), it[1].text()!!, it[1].text()!!, it[0].text(), favorite = it[2].jsonPrimitive.boolean)
        }
        assertEquals(k.name, k.a("expect").map { it.text() }, LiveGuide.sortChannels(list).map { it.name })
    }

    @Test fun cells() = each(guide, "cells") { k ->
        val got = LiveGuide.cells(programs(k.a("programs")), k.min("from"), k.min("to"))
        assertEquals(k.name, k.a("expect").toString(), JsonArray(got.map { c -> row(c.startMs / MIN, c.endMs / MIN, c.program?.title) }).toString())
    }

    @Test fun nowNext() = each(guide, "nowNext") { k ->
        val r = LiveGuide.nowNext(programs(k.a("programs")), k.min("now"))
        assertEquals(k.name, k.a("expect").map { it.text() }, listOf(r.now?.title, r.next?.title))
    }

    @Test fun floorStep() = each(guide, "floorStep") { k ->
        val got = LiveGuide.floorStep(Instant.parse(k.s("at")).toEpochMilli(), k.min("offsetMin"))
        assertEquals(k.name, k.s("expect"), Instant.ofEpochMilli(got).toString())
    }

    @Test fun windows() = each(guide, "windows") { k ->
        val got = LiveGuide.windows(k.i("firstRow"), k.i("lastRow"), k.min("from"), k.min("to"), k.i("rows"))
        assertEquals(k.name, k.a("expect").map { it.text() }, got.map { "${it.page}/${it.block}" })
    }

    @Test fun move() {
        val m = guide.getValue("move").jsonObject
        val rows = m.a("rows").map { LiveGuide.cells(programs(it.jsonArray), m.min("min"), m.min("max")) }
        each(m, "cases") { k ->
            val f = k.a("focus")
            val got = LiveGuide.move(
                GuideMove.valueOf(k.s("move")!!.uppercase()), GuideFocus(f[0].jsonPrimitive.int, f[1].min(), f[2].min()),
                { rows[it] }, rows.size, m.min("min"), m.min("max"), m.min("span"),
            )
            assertEquals(k.name, k.getValue("expect").toString(), got?.let { "[${it.row},${it.anchorMs / MIN},${it.viewMs / MIN}]" } ?: "null")
        }
    }

    @Test fun topRow() = each(guide, "topRow") { k ->
        assertEquals(k.name, k.i("expect"), LiveGuide.topRow(k.i("row"), k.i("top"), k.i("visible"), k.i("rows")))
    }

    @Test fun zap() = each(guide, "zap") { k -> assertEquals(k.name, k.i("expect"), LiveGuide.zap(k.i("index"), k.i("step"), k.i("rows"))) }

    @Test fun buffer() = each(guide, "buffer") { k ->
        val pos = k.i("position").toLong(); val end = k.i("end").toLong()
        assertEquals(k.name, k.getValue("isLive").jsonPrimitive.boolean to k.i("seek").toLong(), LiveBuffer.isLive(pos, end) to LiveBuffer.seek(pos, k.i("delta").toLong(), end))
    }

    @Test fun bar() = each(guide, "bar") { k ->
        val p = (k.getValue("program") as? JsonArray)?.map { it.jsonPrimitive.long }?.let { (a, b) -> LiveProgram("p", "c", "P", a, b) }
        val end = k.i("end").toLong(); val now = k.i("now").toLong()
        fun f(key: String) = k.getValue(key).jsonPrimitive.float
        val b = LiveBuffer.bar(p, k.i("position").toLong(), end, now)
        assertEquals("${k.name}: from", f("from"), b.from, 0.001f)
        assertEquals("${k.name}: position", f("pos"), b.position, 0.001f)
        assertEquals("${k.name}: live", f("live"), b.live, 0.001f)
        assertEquals("${k.name}: touch", k.i("target").toDouble(), LiveBuffer.barTarget(p, f("touch"), end, now).toDouble(), 50.0)
    }

    @Test fun tuner() = each(tuner, "cases") { k ->
        runTest {
            val log = mutableListOf<String>()
            val fails = (k["fails"] as? JsonArray).orEmpty().map { it.text() }
            val t = LiveTuner<String, String>(
                backgroundScope,
                open = { w ->
                    log += "$currentTime open $w"
                    delay(tuner.getValue("openMs").jsonPrimitive.long)
                    if (w in fails) Result.failure(LiveTvException("no")) else Result.success(w)
                },
                close = { s -> log += "$currentTime close $s"; delay(tuner.getValue("closeMs").jsonPrimitive.long) },
            )
            for (w in k.a("want").map { it.jsonArray }) launch { delay(w[0].jsonPrimitive.long); t.want(w[1].text()) }
            launch { delay(60_000) }
            advanceUntilIdle()
            val end = when (val s = t.state.value) {
                TunerState.Idle -> "idle"
                is TunerState.Tuning -> "tuning ${s.want}"
                is TunerState.Open -> "open ${s.stream}"
                is TunerState.Failed -> "failed ${s.want}"
            }
            assertEquals(k.name, k.a("log").map { it.text() } to k.s("end"), log to end)
        }
    }

    // ── helpers ──

    private fun each(o: JsonObject, section: String, run: (JsonObject) -> Unit) = o.a(section).forEach { run(it.jsonObject) }

    private fun programs(a: JsonArray) = a.map { it.jsonArray }.map { LiveProgram(it[2].text()!!, "c", it[2].text()!!, it[0].min(), it[1].min()) }

    private fun row(start: Long, end: Long, title: String?): JsonElement =
        JsonArray(listOf(JsonPrimitive(start), JsonPrimitive(end), title?.let(::JsonPrimitive) ?: JsonNull))

    private val JsonObject.name get() = s("name")
    private fun JsonObject.a(k: String) = getValue(k).jsonArray
    private fun JsonObject.s(k: String) = getValue(k).text()
    private fun JsonObject.i(k: String) = getValue(k).jsonPrimitive.int
    private fun JsonObject.min(k: String) = getValue(k).min()
    private fun JsonElement.min() = jsonPrimitive.long * MIN
    private fun JsonElement.text() = jsonPrimitive.contentOrNull

    private fun load(topic: String): JsonObject {
        val dir = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "spec/cases") }.first { it.isDirectory }
        return Json.parseToJsonElement(File(dir, "$topic.json").readText()).jsonObject
    }

    private companion object { const val MIN = 60_000L }
}
