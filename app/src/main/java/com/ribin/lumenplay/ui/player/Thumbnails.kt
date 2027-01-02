package com.ribin.lumenplay.ui.player

import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.util.LruCache
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.ribin.lumenplay.data.BuildConfig
import com.ribin.lumenplay.core.net.trimUrl
import com.ribin.lumenplay.core.playback.Bif
import com.ribin.lumenplay.core.playback.Chapter
import com.ribin.lumenplay.core.playback.TrickplayInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.Closeable
import java.util.concurrent.ConcurrentSkipListSet
import kotlin.math.abs

/**
 * Trick-play previews for the scrubber. Loading is owned here, not by the UI: the OSD only
 * says which position it wants ([request]) and reads what is decoded ([cached] / [nearest]),
 * so a fast scrub never cancels a fetch that is already on the wire, and the newest wanted
 * position always wins (older wants are skipped, never queued).
 *
 *  - BIF (Plex, Emby): header + index (a few KB, prefetched when playback starts), then one
 *    ranged GET per *window* of neighbouring frames (BIF frames are tiny JPEGs, ~1 KB), kept as
 *    raw bytes and decoded on demand — never the whole multi-MB file. Only a server that ignores
 *    Range (answers 200 with the whole file) gets the file kept whole, up to [BIF_WHOLE_MAX];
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
        data class Bif(val path: String) : Kind
        data class Tiles(val info: TrickplayInfo.JellyfinTiles) : Kind
        data class Chapters(val chapters: List<Chapter>) : Kind
    }

    /** One worker: loads run strictly one at a time. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    /** Keys of the decoded frames in [frames], sorted (for "nearest cached" lookups). */
    private val keys = ConcurrentSkipListSet<Long>()

    /** Decoded frames, capped by bytes (~3 MB). */
    private val frames = object : LruCache<Long, ImageBitmap>(3 * 1024 * 1024) {
        override fun sizeOf(key: Long, value: ImageBitmap) = value.asAndroidBitmap().byteCount
        override fun entryRemoved(evicted: Boolean, key: Long, oldValue: ImageBitmap, newValue: ImageBitmap?) {
            if (newValue == null) keys.remove(key)
        }
    }

    /** Raw BIF frame JPEGs by frame number (~1 KB each), capped at 512 KB. */
    private val bifBytes = object : LruCache<Int, ByteArray>(512 * 1024) {
        override fun sizeOf(key: Int, value: ByteArray) = value.size
    }

    @Volatile private var bif: Bif.Index? = null
    /** The whole BIF, only when the server ignored Range (see [bytes]); frames are sliced from it. */
    @Volatile private var bifWhole: ByteArray? = null
    private var bifFailures = 0
    private var bifRetryAt = 0L

    private var sheetNo = -1
    private var sheet: BitmapRegionDecoder? = null

    private val wanted = MutableStateFlow<Long?>(null)
    private val _loaded = MutableStateFlow(0)

    /** Bumps whenever a new frame is decoded (the OSD then re-reads [cached] / [nearest]). */
    val loaded: StateFlow<Int> = _loaded.asStateFlow()

    @Volatile private var closed = false

    init {
        // StateFlow collection is conflated: while one load runs, newer wants replace older ones
        scope.launch { wanted.collect { p -> if (p != null && !closed) ensure(p) } }
    }

    /** Cache key for [positionMs] (positions showing the same frame share a key; -1 = unknown yet). */
    fun keyFor(positionMs: Long): Long = when (kind) {
        is Kind.Bif -> bif?.frameAt(positionMs)?.toLong() ?: -1L
        is Kind.Tiles -> positionMs / kind.info.intervalMs
        is Kind.Chapters -> kind.chapters.indexOfLast { it.startMs <= positionMs }.toLong()
    }

    /** Ask for the frame at [positionMs] (non-blocking; the newest request wins). */
    fun request(positionMs: Long) {
        if (!closed) wanted.value = positionMs.coerceAtLeast(0L)
    }

    /** Warm up when playback starts: BIF index + the frames around [positionMs] / the first tile sheet. */
    fun prefetch(positionMs: Long) = request(positionMs)

    /** The exact frame for [positionMs], if already decoded. */
    fun cached(positionMs: Long): ImageBitmap? = keyFor(positionMs).takeIf { it >= 0 }?.let { frames.get(it) }

    /** The decoded frame closest in time to [positionMs] (shown while the exact one loads). */
    fun nearest(positionMs: Long): ImageBitmap? {
        val k = keyFor(positionMs)
        if (k < 0) return null
        frames.get(k)?.let { return it }
        val lo = keys.floor(k)
        val hi = keys.ceiling(k)
        val best = when {
            lo == null -> hi
            hi == null -> lo
            abs(k - lo) <= abs(hi - k) -> lo
            else -> hi
        } ?: return null
        return frames.get(best)
    }

    private fun ensure(positionMs: Long) {
        if (cached(positionMs) != null) return
        val started = SystemClock.uptimeMillis()
        val bmp = try {
            load(positionMs)
        } catch (e: Exception) {
            if (BuildConfig.DEV_LOGS) Log.w(TAG, "load @${positionMs}ms failed: ${e.javaClass.simpleName}")
            null
        } ?: return
        val key = keyFor(positionMs)
        if (key < 0 || closed) return
        frames.put(key, bmp)
        keys.add(key)
        _loaded.value++
        if (BuildConfig.DEV_LOGS) Log.i(TAG, "frame key=$key @${positionMs}ms ${bmp.width}x${bmp.height} in ${SystemClock.uptimeMillis() - started}ms")
    }

    private fun load(positionMs: Long): ImageBitmap? = when (kind) {
        is Kind.Bif -> loadBif(kind.path, positionMs)
        is Kind.Tiles -> loadTile(kind.info, positionMs)
        is Kind.Chapters -> {
            val c = kind.chapters.lastOrNull { it.startMs <= positionMs }
            c?.thumbPath?.let { path -> bytes(path, query = mapOf("maxWidth" to "320"))?.let(::decode) }
        }
    }

    // ── BIF (Plex, Emby) ──────────────────────────────────────────────────────────────────────

    /** Header + index, retried with backoff (one network hiccup must not disable previews). */
    private fun bifIndex(path: String): Bif.Index? {
        bif?.let { return it }
        val now = SystemClock.uptimeMillis()
        if (bifFailures >= 4 || now < bifRetryAt) return null
        val idx = runCatching {
            val head = bytes(path, range = 0L..(Bif.HEADER_SIZE - 1).toLong(), wholeMax = BIF_WHOLE_MAX) ?: return@runCatching null
            if (head.size > Bif.HEADER_SIZE) bifWhole = head // Range ignored: this is the whole file
            val h = Bif.header(head) ?: return@runCatching null
            val all = bifWhole ?: bytes(path, range = 0L..(Bif.indexBytes(h) - 1).toLong()) ?: return@runCatching null
            Bif.index(all, h)
        }.getOrNull()
        if (idx == null) {
            bifFailures++
            bifRetryAt = now + 3_000L * bifFailures
            if (BuildConfig.DEV_LOGS) Log.w(TAG, "BIF index unavailable (attempt $bifFailures)")
            return null
        }
        if (BuildConfig.DEV_LOGS) Log.i(TAG, "BIF index: ${idx.count} frames in ${SystemClock.uptimeMillis() - now}ms")
        bif = idx
        return idx
    }

    private fun loadBif(path: String, positionMs: Long): ImageBitmap? {
        val idx = bifIndex(path) ?: return null
        val frame = idx.frameAt(positionMs)
        if (frame < 0) return null
        val jpeg = bifBytes.get(frame) ?: bifWhole?.let { whole ->
            val r = idx.range(frame) ?: return null
            if (r.last >= whole.size) return null
            whole.copyOfRange(r.first.toInt(), r.last.toInt() + 1)
        } ?: fetchBifWindow(path, idx, frame) ?: return null
        return decode(jpeg)
    }

    /** One ranged GET for [frame] and its neighbours (≤ 160 KB), split into per-frame JPEGs. */
    private fun fetchBifWindow(path: String, idx: Bif.Index, frame: Int): ByteArray? {
        var a = (frame - BIF_BEHIND).coerceAtLeast(0)
        var b = (frame + BIF_AHEAD).coerceAtMost(idx.count - 1)
        fun span(x: Int, y: Int): Long {
            val s = idx.range(x)?.first ?: return Long.MAX_VALUE
            val e = idx.range(y)?.last ?: return Long.MAX_VALUE
            return e - s + 1
        }
        while ((a < frame || b > frame) && span(a, b) > BIF_WINDOW_MAX) {
            if (b > frame && (b - frame >= frame - a)) b-- else a++
        }
        val first = idx.range(a)?.first ?: return null
        val last = idx.range(b)?.last ?: return null
        if (last - first + 1 > BIF_WINDOW_MAX) return null // a single absurd frame
        val data = bytes(path, range = first..last) ?: return null
        if (data.size.toLong() != last - first + 1) return null
        for (i in a..b) {
            val r = idx.range(i) ?: continue
            val s = (r.first - first).toInt()
            val e = (r.last - first).toInt() + 1
            if (s >= 0 && e <= data.size && e > s) bifBytes.put(i, data.copyOfRange(s, e))
        }
        return bifBytes.get(frame)
    }

    // ── Jellyfin tiles ────────────────────────────────────────────────────────────────

    private fun loadTile(t: TrickplayInfo.JellyfinTiles, positionMs: Long): ImageBitmap? {
        val n = (positionMs / t.intervalMs).toInt().coerceIn(0, (t.count - 1).coerceAtLeast(0))
        val no = n / t.perSheet
        val dec = sheet?.takeIf { sheetNo == no && !it.isRecycled } ?: run {
            val data = bytes(
                "/Videos/${t.itemId}/Trickplay/${t.width}/$no.jpg",
                query = listOfNotNull(t.mediaSourceId?.let { "MediaSourceId" to it }).toMap(),
            ) ?: return null
            @Suppress("DEPRECATION")
            val d = (if (Build.VERSION.SDK_INT >= 31) BitmapRegionDecoder.newInstance(data, 0, data.size)
                else BitmapRegionDecoder.newInstance(data, 0, data.size, false)) ?: return null
            sheet?.recycle()
            sheet = d
            sheetNo = no
            d
        }
        val inSheet = n % t.perSheet
        val x = (inSheet % t.tileWidth) * t.width
        val y = (inSheet / t.tileWidth) * t.height
        val rect = Rect(x, y, (x + t.width).coerceAtMost(dec.width), (y + t.height).coerceAtMost(dec.height))
        if (rect.isEmpty) return null
        return dec.decodeRegion(rect, null)?.asImageBitmap()
    }

    // ── shared ────────────────────────────────────────────────────────────────────────

    /** Decode, subsampled so a full-resolution chapter image never becomes a huge bitmap. */
    private fun decode(b: ByteArray): ImageBitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(b, 0, b.size, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= 300) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeByteArray(b, 0, b.size, opts)?.asImageBitmap()
    }

    /**
     * One GET (optionally ranged) to the media server only; bodies over 4 MB are refused. A
     * ranged request answered with the whole file (200) is refused too, unless [wholeMax] allows
     * a whole body up to that size.
     */
    private fun bytes(path: String, range: LongRange? = null, query: Map<String, String> = emptyMap(), wholeMax: Long = 0L): ByteArray? {
        val base = baseUrl.trimUrl().toHttpUrlOrNull() ?: return null
        val url = base.resolve(path)?.newBuilder()?.apply { query.forEach { (k, v) -> setQueryParameter(k, v) } }?.build() ?: return null
        if (url.host != base.host || url.port != base.port) return null
        val req = Request.Builder().url(url).get().apply { if (range != null) header("Range", "bytes=${range.first}-${range.last}") }.build()
        return client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                if (BuildConfig.DEV_LOGS) Log.w(TAG, "GET ${url.encodedPath} → ${resp.code}")
                return null
            }
            // a server that ignores Range would send the whole file: refuse rather than download it
            val whole = range != null && resp.code != 206
            if (whole && wholeMax <= 0L) return null
            val body = resp.body ?: return null
            val cap = if (whole) wholeMax else 4L * 1024 * 1024
            if (body.contentLength() > cap) return null
            // unknown length: read at most cap + 1 bytes, refuse if it was more
            val data = body.source().let { src -> src.request(cap + 1); src.buffer.let { b -> b.readByteArray(minOf(b.size, cap + 1)) } }
            if (data.size > cap) null else data
        }
    }

    override fun close() {
        closed = true
        scope.cancel()
        frames.evictAll()
        bifBytes.evictAll()
        bifWhole = null
        sheet = null // the worker may still be inside it; the decoder's finalizer frees it
    }

    companion object {
        private const val TAG = "LumenThumbs"
        private const val BIF_BEHIND = 10
        private const val BIF_AHEAD = 30
        private const val BIF_WINDOW_MAX = 160L * 1024
        /** A server that ignores Range: keep its whole BIF in memory up to this size. */
        private const val BIF_WHOLE_MAX = 8L * 1024 * 1024

        fun create(client: OkHttpClient, baseUrl: String, trickplay: TrickplayInfo?, chapters: List<Chapter>): Thumbnails? = when {
            trickplay is TrickplayInfo.Bif -> Thumbnails(client, baseUrl, Kind.Bif(trickplay.path))
            trickplay is TrickplayInfo.JellyfinTiles -> Thumbnails(client, baseUrl, Kind.Tiles(trickplay))
            chapters.any { it.thumbPath != null } -> Thumbnails(client, baseUrl, Kind.Chapters(chapters))
            else -> null
        }
    }
}

/**
 * While scrubbing ([position] not null): asks for the exact frame at most every 120 ms, always the
 * latest position. (A request per drawn frame meant a range read + JPEG decode per frame on the stick.)
 */
internal suspend fun Thumbnails.follow(position: () -> Long?) {
    var lastAt = 0L
    snapshotFlow { position() }.collectLatest { p ->
        if (p == null) return@collectLatest
        val wait = 120L - (SystemClock.uptimeMillis() - lastAt)
        if (wait > 0) delay(wait)
        lastAt = SystemClock.uptimeMillis()
        request(p)
    }
}
