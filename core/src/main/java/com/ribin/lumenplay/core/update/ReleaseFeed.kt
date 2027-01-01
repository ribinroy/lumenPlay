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

/** A public release: its [version] (the tag without what is in front of it) and files. */
data class PublishedRelease(val version: String, val assets: List<ReleaseAsset>)

/** GitHub's answer about releases, asked for without a sign-in: the latest one, or the list of them. */
object ReleaseFeed {
    /**
     * Blocking. The releases at [url] tagged [tag] + version; another app's, drafts and pre-releases are left
     * out. Empty = nothing to offer; throws when there is no usable answer.
     */
    fun read(client: OkHttpClient, url: String, tag: String = "v"): List<PublishedRelease> {
        val req = Request.Builder().url(url)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "LumenPlay-Updater")
            .build()
        return client.newCall(req).execute().use { resp ->
            if (resp.code == 404) return emptyList() // repo missing or no releases yet
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
            parse(resp.limitedBody(), tag)
        }
    }

    fun parse(body: String, tag: String = "v"): List<PublishedRelease> = when (val e = runCatching { Json.parseToJsonElement(body) }.getOrNull()) {
        is JsonObject -> listOfNotNull(release(e, tag))
        is JsonArray -> e.mapNotNull { (it as? JsonObject)?.let { o -> release(o, tag) } }
        else -> throw IOException("not a release")
    }

    private fun release(o: JsonObject, tag: String): PublishedRelease? {
        fun flag(k: String) = (o[k] as? JsonPrimitive)?.booleanOrNull == true
        val name = o.text("tag_name").trim()
        if (flag("draft") || flag("prerelease") || !name.startsWith(tag)) return null
        val assets = (o["assets"] as? JsonArray ?: return null).mapNotNull { a ->
            (a as? JsonObject)?.let { ReleaseAsset(it.text("name"), it.text("browser_download_url"), (it["size"] as? JsonPrimitive)?.longOrNull ?: -1L) }
        }
        return PublishedRelease(name.removePrefix(tag), assets)
    }

    private fun JsonObject.text(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
}
