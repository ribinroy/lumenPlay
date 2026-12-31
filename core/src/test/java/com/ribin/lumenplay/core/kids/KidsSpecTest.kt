package com.ribin.lumenplay.core.kids

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** spec/cases/kids.json, shared with the web app (tv/web/test/kids.test.ts). */
class KidsSpecTest {
    private val spec: JsonObject by lazy {
        var d: File? = File("").absoluteFile
        while (d != null && !File(d, "settings.gradle.kts").exists()) d = d.parentFile
        Json.parseToJsonElement(File(d!!, "spec/cases/kids.json").readText()).jsonObject
    }
    private fun JsonObject.texts(k: String) = getValue(k).jsonArray.map { if (it is JsonNull) null else it.jsonPrimitive.contentOrNull }

    @Test fun ratings() {
        val wrong = spec.getValue("ratings").jsonArray.map { it.jsonObject }.flatMap { r ->
            val age = r.getValue("age").jsonPrimitive.intOrNull
            r.texts("of").filter { KidsRating.minAge(it) != age }.map { "$it: want $age, got ${KidsRating.minAge(it)}" }
        }
        assertEquals(emptyList<String>(), wrong)
    }

    @Test fun filter() {
        spec.getValue("filter").jsonArray.map { it.jsonObject }.forEach { c ->
            val f = KidsFilter(c.getValue("maxAge").jsonPrimitive.int, c.getValue("unrated").jsonPrimitive.content == "true")
            c.texts("shows").forEach { assertTrue("$f should show $it", f.allows(it)) }
            c.texts("hides").forEach { assertFalse("$f should hide $it", f.allows(it)) }
        }
        assertEquals(spec.getValue("ages").jsonArray.map { it.jsonPrimitive.int }, KidsFilter.AGES)
        assertEquals(spec.getValue("defaultAge").jsonPrimitive.int, KidsFilter.DEFAULT_AGE)
        spec.getValue("ageLabels").jsonObject.forEach { (k, v) -> assertEquals(v.jsonPrimitive.content, KidsFilter.ageLabel(k.toInt())) }
    }

    @Test fun waits() {
        spec.getValue("waits").jsonObject.forEach { (fails, ms) -> assertEquals("after $fails", ms.jsonPrimitive.long, KidsTries.waitAfter(fails.toInt())) }
        spec.getValue("remaining").jsonArray.map { it.jsonObject }.forEach { c ->
            val t = c.getValue("tries").jsonObject
            val tries = KidsTries(t.getValue("fails").jsonPrimitive.int, t.getValue("at").jsonPrimitive.long, t.getValue("waitMs").jsonPrimitive.long)
            assertEquals(c.getValue("name").toString(), c.getValue("ms").jsonPrimitive.long, tries.remainingMs(c.getValue("now").jsonPrimitive.long))
            assertEquals(tries, KidsTries.decode(tries.encode()))
        }
        spec.getValue("waitText").jsonObject.forEach { (ms, text) -> assertEquals(text.jsonPrimitive.content, KidsTries.waitText(ms.toLong())) }
        // unreadable: no free tries left, but not locked for good
        assertEquals(KidsTries.FREE, KidsTries.decode("{broken").fails)
    }

    @Test fun pin() {
        val h = spec.getValue("hash").jsonObject
        val pin = h.getValue("pin").jsonPrimitive.content
        val salt = h.getValue("salt").jsonPrimitive.content.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val record = h.getValue("record").jsonPrimitive.content
        assertEquals(record, KidsPin.hash(pin, salt, h.getValue("iterations").jsonPrimitive.int))
        assertTrue(KidsPin.verify(pin, record))
        assertFalse(KidsPin.verify("2581", record))
        spec.texts("badRecords").forEach { assertFalse("$it", KidsPin.verify(pin, it)) }
        spec.getValue("pins").jsonObject.texts("valid").forEach { assertTrue(it, KidsPin.valid(it!!)) }
        spec.getValue("pins").jsonObject.texts("invalid").forEach { assertFalse(it, KidsPin.valid(it!!)) }
        // salted, and the PIN isn't in it
        val a = KidsPin.hash("1234", iterations = 10)
        assertNotEquals(a, KidsPin.hash("1234", iterations = 10))
        assertTrue(KidsPin.verify("1234", a))
    }

    @Test fun copy() {
        val c = spec.getValue("copy").jsonObject.mapValues { it.value.jsonPrimitive.content }
        assertEquals(c, mapOf("HONEST" to KidsCopy.HONEST, "UNRATED" to KidsCopy.UNRATED, "FORGOT_TEXT" to KidsCopy.FORGOT_TEXT, "BLOCKED" to KidsCopy.BLOCKED, "WRONG" to KidsCopy.WRONG))
    }
}
