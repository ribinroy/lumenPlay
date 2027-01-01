package com.ribin.lumenplay.core.update

import com.ribin.lumenplay.core.net.limitedBody
import java.io.IOException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/** One file of a release. [size]: -1 = not told. */
data class ReleaseAsset(val name: String, val url: String, val size: Long)

/** The newest public release: its [version] (the tag without the "v") and files. */
data class PublishedRelease(val version: String, val assets: List<ReleaseAsset>)

/** GitHub's "latest release" answer, asked for without a sign-in. */
object ReleaseFeed {
    /** Blocking. Null = no release to offer (none yet, a draft or a pre-release); throws when there is no usable answer. */
    fun latest(client: OkHttpClient, url: String): PublishedRelease? {
        val req = Request.Builder().url(url)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "LumenPlay-Updater")
            .build()
        return client.newCall(req).execute().use { resp ->
            if (resp.code == 404) return null // repo missing or no releases yet
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
            parse(resp.limitedBody())
        }
    }

    fun parse(body: String): PublishedRelease? {
        val o = runCatching { Json.parseToJsonElement(body) as JsonObject }.getOrElse { throw IOException("not a release") }
        fun flag(k: String) = (o[k] as? JsonPrimitive)?.booleanOrNull == true
        if (flag("draft") || flag("prerelease")) return null
        val assets = (o["assets"] as? JsonArray ?: return null).mapNotNull { a ->
            (a as? JsonObject)?.let { ReleaseAsset(it.text("name"), it.text("browser_download_url"), (it["size"] as? JsonPrimitive)?.longOrNull ?: -1L) }
        }
        return PublishedRelease(o.text("tag_name").removePrefix("v").trim(), assets)
    }

    private fun JsonObject.text(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
}
