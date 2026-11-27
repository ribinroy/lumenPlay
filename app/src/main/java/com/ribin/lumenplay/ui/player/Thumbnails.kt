package com.ribin.lumenplay.ui.player

import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.os.Build
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.ribin.lumenplay.core.net.trimUrl
import com.ribin.lumenplay.core.playback.Bif
import com.ribin.lumenplay.core.playback.Chapter
import com.ribin.lumenplay.core.playback.TrickplayInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.Closeable

/**
 * Trick-play previews for the scrubber, fetched lazily and cached (small LRU):
 *  - Plex BIF: header + index read once by HTTP range, then one ranged GET per frame
 *    (never the whole multi-MB file);
 *  - Jellyfin tile sheets: one sheet at a time, the tile cut out with a region decoder
 *    (never a full 3200 px sheet bitmap);
 *  - otherwise chapter images.
 * All requests go through the player's auth client (token in a header, Plex GET-only guard).
 */
class Thumbnails private constructor(
    private val client: OkHttpClient,
    private val baseUrl: String,
    private val kind: Kind,
) : Closeable {
    private sealed interface Kind {
        data class PlexBif(val path: String) : Kind
        data class Tiles(val info: TrickplayInfo.JellyfinTiles) : Kind
        data class Chapters(val chapters: List<Chapter>) : Kind
    }

    private val cache = LruCache<Long, ImageBitmap>(48)
    private val lock = Mutex()
    private var bif: Bif.Index? = null
    private var bifFailed = false
    private var sheet: Pair<Int, ByteArray>? = null
    @Volatile private var closed = false

    /** Cache key for [positionMs] (frames that look the same share a key). */
    fun keyFor(positionMs: Long): Long = when (kind) {
        is Kind.PlexBif -> bif?.frameAt(positionMs)?.toLong() ?: (positionMs / 2_000L)
        is Kind.Tiles -> positionMs / kind.info.intervalMs
        is Kind.Chapters -> kind.chapters.indexOfLast { it.startMs <= positionMs }.toLong()
    }

    fun cached(positionMs: Long): ImageBitmap? = cache.get(keyFor(positionMs))

    suspend fun frame(positionMs: Long): ImageBitmap? = withContext(Dispatchers.IO) {
        if (closed) return@withContext null
        runCatching {
            lock.withLock {
                val key = keyFor(positionMs)
                cache.get(key) ?: load(positionMs)?.also { cache.put(keyFor(positionMs), it) }
            }
        }.getOrNull()
    }

    private fun load(positionMs: Long): ImageBitmap? = when (kind) {
        is Kind.PlexBif -> loadBif(kind.path, positionMs)
        is Kind.Tiles -> loadTile(kind.info, positionMs)
        is Kind.Chapters -> {
            val c = kind.chapters.lastOrNull { it.startMs <= positionMs }
            c?.thumbPath?.let { path -> bytes(path, query = mapOf("maxWidth" to "320"))?.let(::decode) }
        }
    }

    private fun loadBif(path: String, positionMs: Long): ImageBitmap? {
        val idx = bif ?: run {
            if (bifFailed) return null
            val head = bytes(path, range = 0L..(Bif.HEADER_SIZE - 1).toLong()) ?: return null.also { bifFailed = true }
            val h = Bif.header(head) ?: return null.also { bifFailed = true }
            val all = bytes(path, range = 0L..(Bif.indexBytes(h) - 1).toLong()) ?: return null.also { bifFailed = true }
            Bif.index(all, h)?.also { bif = it } ?: return null.also { bifFailed = true }
        }
        val frame = idx.frameAt(positionMs)
        val r = idx.range(frame) ?: return null
        if (r.last - r.first > 512 * 1024) return null
        return bytes(path, range = r)?.let(::decode)
    }

    private fun loadTile(t: TrickplayInfo.JellyfinTiles, positionMs: Long): ImageBitmap? {
        val n = (positionMs / t.intervalMs).toInt().coerceIn(0, (t.count - 1).coerceAtLeast(0))
        val sheetNo = n / t.perSheet
        val data = sheet?.takeIf { it.first == sheetNo }?.second
            ?: bytes("/Videos/${t.itemId}/Trickplay/${t.width}/$sheetNo.jpg", query = listOfNotNull(t.mediaSourceId?.let { "MediaSourceId" to it }).toMap())
                ?.also { sheet = sheetNo to it }
            ?: return null
        val inSheet = n % t.perSheet
        val x = (inSheet % t.tileWidth) * t.width
        val y = (inSheet / t.tileWidth) * t.height
        @Suppress("DEPRECATION")
        val dec = if (Build.VERSION.SDK_INT >= 31) BitmapRegionDecoder.newInstance(data, 0, data.size)
            else BitmapRegionDecoder.newInstance(data, 0, data.size, false)
        return try {
            dec?.decodeRegion(Rect(x, y, x + t.width, y + t.height), null)?.asImageBitmap()
        } finally {
            dec?.recycle()
        }
    }

    /** Decode, subsampled so a full-resolution chapter image never becomes a huge bitmap. */
    private fun decode(b: ByteArray): ImageBitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(b, 0, b.size, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= 300) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeByteArray(b, 0, b.size, opts)?.asImageBitmap()
    }

    private fun bytes(path: String, range: LongRange? = null, query: Map<String, String> = emptyMap()): ByteArray? {
        val base = baseUrl.trimUrl().toHttpUrlOrNull() ?: return null
        val url = base.resolve(path)?.newBuilder()?.apply { query.forEach { (k, v) -> setQueryParameter(k, v) } }?.build() ?: return null
        if (url.host != base.host || url.port != base.port) return null
        val req = Request.Builder().url(url).get().apply { if (range != null) header("Range", "bytes=${range.first}-${range.last}") }.build()
        return client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val body = resp.body ?: return null
            if (body.contentLength() > 4L * 1024 * 1024) return null
            body.bytes()
        }
    }

    override fun close() {
        closed = true
        cache.evictAll()
        sheet = null
    }

    companion object {
        fun create(client: OkHttpClient, baseUrl: String, trickplay: TrickplayInfo?, chapters: List<Chapter>): Thumbnails? = when {
            trickplay is TrickplayInfo.PlexBif -> Thumbnails(client, baseUrl, Kind.PlexBif(trickplay.path))
            trickplay is TrickplayInfo.JellyfinTiles -> Thumbnails(client, baseUrl, Kind.Tiles(trickplay))
            chapters.any { it.thumbPath != null } -> Thumbnails(client, baseUrl, Kind.Chapters(chapters))
            else -> null
        }
    }
}
