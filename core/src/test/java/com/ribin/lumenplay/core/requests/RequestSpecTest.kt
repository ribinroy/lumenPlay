package com.ribin.lumenplay.core.requests

import com.ribin.lumenplay.core.model.ExternalIds
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.RequestState
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** spec/cases/requests.json against :core (the web replays it in tv/web/test/requestSpec.test.ts). */
class RequestSpecTest {
    private val cases: JsonObject = run {
        var d: File? = File("").absoluteFile
        while (d != null && !File(d, "settings.gradle.kts").exists()) d = d.parentFile
        Json.parseToJsonElement(File(d, "spec/cases/requests.json").readText()).jsonObject
    }

    private fun each(topic: String, block: (JsonObject) -> Unit) {
        val list = cases[topic]!!.jsonArray
        assertTrue(topic, list.isNotEmpty())
        list.forEach { block(it.jsonObject) }
    }

    private fun JsonObject.s(k: String): String? = (this[k] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.i(k: String): Int? = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.int
    private fun JsonObject.b(k: String, d: Boolean = false): Boolean = (this[k] as? JsonPrimitive)?.boolean ?: d
    private fun state(v: String?) = v?.let(RequestState::valueOf)
    private fun type(v: String?) = if (v == "tv") MediaType.SERIES else MediaType.MOVIE
    private fun entry(o: JsonObject) = RequestEntry(o.i("id")!!, o.i("status")!!, o.b("is4k"), o.i("userId"), o["seasons"]!!.jsonArray.map { it.jsonPrimitive.int })
    private fun info(o: JsonObject = JsonObject(emptyMap())) = RequestServerInfo("http://nas:5055", "R", "3", RequestMediaServer.JELLYFIN,
        movies4k = o.b("movies4k"), series4k = o.b("series4k"))

    @Test fun titleState() = each("titleState") { c ->
        assertEquals(c.s("name"), state(c.s("expect")),
            RequestRules.titleState(c.i("media"), c["requests"]!!.jsonArray.map { entry(it.jsonObject) }, c.b("is4k"), c.b("seerr", true)))
    }

    @Test fun requestState() = each("requestState") { c -> assertEquals("$c", state(c.s("expect")), RequestRules.requestState(c.i("status")!!, c.i("media"))) }

    @Test fun allowed() = each("allowed") { c ->
        assertEquals(c.s("name"), c.b("expect"), RequestRules.allowed(c["permissions"]!!.jsonPrimitive.long, type(c.s("type")), c.b("is4k"), info(c)))
    }

    @Test fun cancellable() = each("cancellable") { c ->
        assertEquals(c.s("name"), c.b("expect"), RequestRules.cancellable(entry(c["request"]!!.jsonObject), RequestUser(7, "A", c["permissions"]!!.jsonPrimitive.long)))
    }

    private fun title(o: JsonObject, server: Server): MediaItem {
        val ids = o["ids"]!!.jsonObject
        val t = type(o.s("type"))
        return MediaItem(server, if (server == Requests.SERVER) Requests.itemId(t, ids.s("tmdb")!!.toInt()) else "x${o.s("title")}", t, o.s("title")!!,
            year = o.i("year"), ids = ExternalIds(ids.s("imdb"), ids.s("tmdb"), ids.s("tvdb")), request = state(o.s("state")))
    }

    @Test fun notOwned() = each("notOwned") { c ->
        val out = RequestRules.notOwned(c["titles"]!!.jsonArray.map { title(it.jsonObject, Requests.SERVER) },
            c["owned"]!!.jsonArray.map { title(it.jsonObject, Server(ServerKind.PLEX, "s", "S")) })
        assertEquals(c.s("name"), c["expect"]!!.jsonArray.map { it.jsonPrimitive.content }, out.map { it.id })
    }

    @Test fun pick() = each("pick") { c ->
        fun ints(k: String) = c[k]!!.jsonArray.map { it.jsonPrimitive.int }
        val out = RequestRules.pick(ints("picked").toSet(), ints("open"), c.i("season"))
        assertEquals(c.s("name"), ints("expect"), out.sorted())
        assertEquals(c.s("name"), c.s("label"), RequestRules.pickLabel(out, ints("open")))
    }

    @Test fun texts() {
        cases["labels"]!!.jsonArray.forEach { assertEquals(it.jsonArray[1].jsonPrimitive.contentOrNull, RequestRules.label(state(it.jsonArray[0].jsonPrimitive.content)!!)) }
        cases["explain"]!!.jsonArray.forEach { assertEquals(it.jsonArray[1].jsonPrimitive.contentOrNull, RequestRules.explain(state(it.jsonArray[0].jsonPrimitive.content)!!)) }
        assertEquals(RequestState.entries.map { it.name }, cases["labels"]!!.jsonArray.map { it.jsonArray[0].jsonPrimitive.content })
        each("cardLine") { c -> assertEquals(c.s("expect"), RequestRules.cardLine(type(c.s("type")), c.i("year"), state(c.s("state")))) }
        each("requestLine") { c -> assertEquals(c.s("expect"), RequestRules.requestLine(c["seasons"]!!.jsonArray.map { it.jsonPrimitive.int }, c.b("is4k"))) }
        each("quotaLine") { c ->
            val q = c["quota"]!!.jsonObject
            assertEquals(c.s("expect"), RequestRules.quotaLine(RequestQuota(q.i("limit"), q.i("days"), q.i("remaining")), c.b("tv")))
        }
        each("errors") { c -> assertEquals(c.s("expect"), RequestRules.errorText(c.i("code")!!, c.s("message"))) }
        each("signInErrors") { c -> assertEquals(c.s("expect"), RequestSignIn.signInError(c.i("code")!!, c.s("message"), c.b("local"))) }
        each("query") { c -> assertEquals(c.s("expect"), RequestClient.encodeQuery(c.s("text")!!)) }
        each("addresses") { c -> assertEquals(c.s("typed"), c["expect"]!!.jsonArray.map { it.jsonPrimitive.content }, RequestSignIn().candidates(c.s("typed")!!)) }
    }

    @Test fun servers() = each("servers") { c ->
        val e = c["expect"]!!.jsonObject
        assertEquals(c.s("name"),
            RequestServerInfo("http://nas:5055", e.s("name")!!, e.s("version")!!, RequestMediaServer.valueOf(e.s("mediaServer")!!), e.s("mediaServerName"),
                e.b("mediaLogin"), e.b("localLogin"), e.b("movies4k"), e.b("series4k"), e.b("partialRequests"), e.b("specials"), e.b("seerr")),
            RequestParser.info("http://nas:5055", c["status"].toString(), c["public"].toString()))
    }

    private fun arr(vararg v: Any?): List<JsonElement> = v.map { x ->
        when (x) { null -> JsonNull; is String -> JsonPrimitive(x); is Number -> JsonPrimitive(x); is List<*> -> JsonArray(arr(*x.toTypedArray())); else -> error("$x") }
    }

    @Test fun titles() {
        val c = cases["titles"]!!.jsonObject
        val out = RequestParser.titles(c["json"].toString(), seerr = true).map {
            JsonObject(listOf("id", "title", "year", "poster", "state", "tmdb", "tvdb").zip(arr(it.id, it.title, it.year, it.poster?.path, it.request!!.name, it.ids.tmdb, it.ids.tvdb)).toMap())
        }
        assertEquals(c["expect"]!!.jsonArray.toList(), out)
    }

    @Test fun details() = each("details") { c ->
        val t = RequestParser.details(c["json"].toString(), RequestRef.parse(c.s("ref")!!)!!, info())
        val i = t.item
        val got = JsonObject(listOf("title", "year", "minutes", "contentRating", "rating", "genres", "imdb", "tvdb", "poster", "backdrop", "cast", "state", "state4k", "seasons", "open", "open4k").zip(arr(
            i.title, i.year, i.durationMs?.div(60_000), i.contentRating, i.rating, i.genres, i.ids.imdb, i.ids.tvdb, i.poster?.path, i.backdrop?.path,
            i.people.map { listOf(it.name, it.role, it.photoUrl) }, t.state.name, t.state4k.name,
            t.seasons.map { listOf(it.number, it.name, it.episodes, it.state.name, it.state4k.name) },
            RequestRules.openSeasons(t, false).map { it.number }, RequestRules.openSeasons(t, true).map { it.number },
        )).toMap())
        assertEquals(c.s("name"), Json.parseToJsonElement(c["expect"].toString()), Json.parseToJsonElement(got.toString()))
    }

    @Test fun requests() {
        val c = cases["requests"]!!.jsonObject
        val want = c["expect"]!!.jsonArray.map { it.jsonObject }
        val got = RequestParser.requests(c["json"].toString())
        assertEquals(want.map { it.s("ref") }, got.map { it.ref.id })
        assertEquals(want.map { listOf(it.i("id"), it.b("is4k"), it.i("status"), it.i("media")) }, got.map { listOf(it.entry.id, it.entry.is4k, it.entry.status, it.mediaStatus) })
        assertEquals(want.map { it["seasons"]!!.jsonArray.map { n -> n.jsonPrimitive.int } }, got.map { it.entry.seasons })
    }
}
