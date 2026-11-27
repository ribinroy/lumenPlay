package com.ribin.lumenplay.core.util

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

/**
 * Lenient, reflection-free JSON reading via the kotlinx.serialization tree API (works on the
 * JVM and in Kotlin Multiplatform, unlike org.json which is an Android framework class).
 */
internal object Js {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parseObject(text: String): JsonObject =
        json.parseToJsonElement(text) as? JsonObject ?: error("Expected a JSON object")

    fun parseArray(text: String): JsonArray =
        json.parseToJsonElement(text) as? JsonArray ?: error("Expected a JSON array")
}

private fun JsonObject.prim(key: String): JsonPrimitive? =
    (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }

/** Non-blank string value (numbers are stringified), else null. */
internal fun JsonObject.str(key: String): String? =
    prim(key)?.contentOrNull?.takeIf { it.isNotBlank() }

internal fun JsonObject.long(key: String): Long? =
    prim(key)?.let { it.longOrNull ?: it.doubleOrNull?.toLong() ?: it.contentOrNull?.toLongOrNull() }

internal fun JsonObject.int(key: String): Int? = long(key)?.toInt()

internal fun JsonObject.double(key: String): Double? =
    prim(key)?.let { it.doubleOrNull ?: it.contentOrNull?.toDoubleOrNull() }?.takeIf { !it.isNaN() }

internal fun JsonObject.bool(key: String): Boolean? =
    prim(key)?.let { it.booleanOrNull ?: it.contentOrNull?.let { c -> c == "1" } }

internal fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

internal fun JsonObject.arr(key: String): JsonArray? = this[key] as? JsonArray

internal fun JsonArray.objects(): List<JsonObject> = mapNotNull { it as? JsonObject }

internal fun JsonElement.asObject(): JsonObject? = this as? JsonObject
