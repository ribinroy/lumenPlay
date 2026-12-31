package com.ribin.lumenplay.ui.player.engine

import android.app.ActivityManager
import android.content.Context
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.LoudnessEnhancer
import android.net.Uri
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioCapabilities
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.text.TextOutput
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.session.MediaSession
import com.ribin.lumenplay.core.playback.AudioTrack
import com.ribin.lumenplay.core.playback.StreamSpec
import com.ribin.lumenplay.core.playback.SubtitleTrack
import com.ribin.lumenplay.core.prefs.AppSettings
import com.ribin.lumenplay.core.prefs.AudioBoost
import com.ribin.lumenplay.core.prefs.BufferSize
import com.ribin.lumenplay.core.prefs.FrameRateMatch
import com.ribin.lumenplay.core.prefs.PassthroughMode
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import com.ribin.lumenplay.core.playback.NetworkRetry
import okhttp3.OkHttpClient
import java.util.concurrent.atomic.AtomicInteger

/**
 * Builds and owns one Media3 ExoPlayer (+ its MediaSession) for a [StreamSpec]:
 *  - media requests go through an OkHttp data source on :core's shared client (cleartext guard,
 *    pool) with the server token injected as a HEADER for that host only;
 *  - passthrough limited to the formats the user enabled (Settings → Audio);
 *  - buffer from Settings, capped in bytes for the 2 GB stick;
 *  - frame-rate switching from Settings.
 * Main thread only. [release] frees everything (decoders, session, effects).
 */
@OptIn(UnstableApi::class)
class PlayerEngine(
    private val context: Context,
    private val client: OkHttpClient,
    private val extraHeaders: Map<String, String>,
    private val settings: AppSettings,
    /** Passthrough formats from the decision (already filtered by Settings + sink). */
    private val passthrough: Set<String>,
) : StreamEngine {
    val player: ExoPlayer
    private val session: MediaSession
    private val trackSelector = DefaultTrackSelector(context)
    private val sidecarCues = SidecarCues()
    private var timedText: TimedTextRenderer? = null
    private var mediaItems = 0
    private var boost: LoudnessEnhancer? = null
    private var night: DynamicsProcessing? = null
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    /** Network trouble while loading: true = retrying (buffered video keeps playing), false = recovered. */
    var onNetworkTrouble: ((Boolean) -> Unit)? = null

    /**
     * Rides out transient network failures (Wi-Fi blip, server restart): the loader keeps
     * retrying with backoff for [NetworkRetry.LOADER_WINDOW_MS] while the buffer plays on;
     * only then is the error fatal (the view model then re-resolves the stream). Everything
     * else keeps Media3's default handling.
     */
    private val loadPolicy = object : DefaultLoadErrorHandlingPolicy() {
        @Volatile private var failingSince = 0L

        override fun getRetryDelayMsFor(info: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
            val e = info.exception
            val status = (e as? HttpDataSource.InvalidResponseCodeException)?.responseCode
            if (!NetworkRetry.isTransient(status, e)) {
                return if (info.errorCount > DEFAULT_MIN_LOADABLE_RETRY_COUNT) C.TIME_UNSET else super.getRetryDelayMsFor(info)
            }
            val now = android.os.SystemClock.elapsedRealtime()
            if (failingSince == 0L) failingSince = now
            main.post { onNetworkTrouble?.invoke(true) }
            return NetworkRetry.delayMs(info.errorCount, now - failingSince, NetworkRetry.LOADER_WINDOW_MS) ?: C.TIME_UNSET
        }

        override fun getMinimumLoadableRetryCount(dataType: Int) = Int.MAX_VALUE

        override fun onLoadTaskConcluded(loadTaskId: Long) {
            if (failingSince != 0L) {
                failingSince = 0L
                main.post { onNetworkTrouble?.invoke(false) }
            }
        }
    }

    init {
        val renderers = object : DefaultRenderersFactory(context) {
            override fun buildAudioSink(ctx: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
                SpeedAudioSink(
                    audioSinkBuilder(ctx)
                        .setEnableFloatOutput(false)
                        .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                        .build(),
                ) { canDecode(ctx, it) }

            // passthrough ↔ decoding follows the playback speed (SpeedAudio.kt)
            override fun buildAudioRenderers(
                ctx: Context, extensionRendererMode: Int, mediaCodecSelector: MediaCodecSelector, enableDecoderFallback: Boolean,
                audioSink: AudioSink, eventHandler: android.os.Handler, eventListener: AudioRendererEventListener, out: ArrayList<Renderer>,
            ) {
                out += SpeedAudioRenderer(ctx, codecAdapterFactory, mediaCodecSelector, enableDecoderFallback, eventHandler, eventListener, audioSink)
            }

            // subtitles with an offset (Timing); Media3's own renderer after it for TV captions
            override fun buildTextRenderers(ctx: Context, output: TextOutput, outputLooper: Looper, extensionRendererMode: Int, out: ArrayList<Renderer>) {
                out.add(TimedTextRenderer(output, outputLooper, sidecarCues).also { timedText = it })
                super.buildTextRenderers(ctx, output, outputLooper, extensionRendererMode, out)
            }
        }.setEnableDecoderFallback(true)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF)

        val buffer = settings.playback.buffer
        val load = DefaultLoadControl.Builder()
            .setBufferDurationsMs(minOf(15_000, buffer.maxBufferMs), buffer.maxBufferMs, 2_500, 5_000)
            .setTargetBufferBytes(bufferBytes(context, buffer))
            .setPrioritizeTimeOverSizeThresholds(false)
            .build()

        // http(s) through OkHttp; file:// for subtitles downloaded on demand (DefaultDataSource routes by scheme)
        val dataSource = androidx.media3.datasource.DefaultDataSource.Factory(
            context, OkHttpDataSource.Factory(client).setDefaultRequestProperties(extraHeaders),
        )
        player = ExoPlayer.Builder(context, renderers)
            .setTrackSelector(trackSelector)
            .setLoadControl(load)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSource).setSubtitleParserFactory(sidecarCues).setLoadErrorHandlingPolicy(loadPolicy))
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .setVideoChangeFrameRateStrategy(
                if (settings.playback.frameRateMatch == FrameRateMatch.OFF) C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF
                else C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS,
            )
            .build()
        session = MediaSession.Builder(context, player).setId("lumenplay-${SESSION_IDS.incrementAndGet()}").build()

        if (settings.audio.needsPcm) {
            player.addListener(object : Player.Listener {
                override fun onAudioSessionIdChanged(audioSessionId: Int) = attachAudioFx(audioSessionId)
            })
        }
    }

    override val currentTracks: Tracks get() = player.currentTracks
    override val playWhenReady: Boolean get() = player.playWhenReady

    /** Playback speed with the pitch kept; stays for every stream this engine opens. */
    fun setSpeed(speed: Float) {
        if (player.playbackParameters.speed != speed) player.setPlaybackSpeed(speed)
    }

    /** The selected audio only passes through (this device can't decode it): its speed can't change. */
    fun speedBlocked(tracks: Tracks): Boolean = passthroughOnly(tracks) { canDecode(context, it) }

    /** Open [spec] at [positionMs] (position within the stream, i.e. minus its start offset). */
    override fun open(spec: StreamSpec, positionMs: Long, playWhenReady: Boolean, subtitle: SubtitleTrack?, audio: AudioTrack?) {
        val item = mediaItem(spec)
        trackPrefs(subtitle, audio)
        player.setMediaItem(item, positionMs.coerceAtLeast(0L))
        player.playWhenReady = playWhenReady
        player.prepare()
    }

    /**
     * Up Next pre-buffer: queue [spec] after the current item. The player starts loading it
     * once the current one is buffered to its end (same byte-capped buffer — nothing extra on
     * the 2 GB stick), so the next episode starts without a spinner. [dequeue] drops it.
     */
    fun queue(spec: StreamSpec) {
        dequeue()
        player.addMediaItem(mediaItem(spec))
    }

    /** Drop anything queued after the current item (frees its buffer). */
    fun dequeue() {
        val n = player.mediaItemCount
        val cur = player.currentMediaItemIndex
        if (n > cur + 1) player.removeMediaItems(cur + 1, n)
    }

    /** Remove the items before the current one (after moving on to a queued item). */
    fun dropPlayed() {
        val cur = player.currentMediaItemIndex
        if (cur > 0) player.removeMediaItems(0, cur)
    }

    /** Show subtitles [ms] later (negative = earlier), at once and without re-buffering. */
    fun setSubtitleOffset(ms: Int) {
        val r = timedText ?: return
        player.createMessage(r).setType(TimedTextRenderer.MSG_SET_OFFSET).setPayload(ms * 1000L).send()
    }

    private fun mediaItem(spec: StreamSpec): MediaItem {
        // the queued next episode's subtitle may have the same stream index as this one's
        val n = mediaItems++
        return MediaItem.Builder()
            .setUri(Uri.parse(spec.url))
            .apply { if (spec.isHls) setMimeType(MimeTypes.APPLICATION_M3U8) }
            .setSubtitleConfigurations(spec.sidecars.map { sc ->
                MediaItem.SubtitleConfiguration.Builder(Uri.parse(sc.url))
                    .setId("${sidecarId(sc.trackId)}@$n")
                    .setMimeType(sc.mimeType)
                    .setLanguage(sc.language)
                    .setLabel(sc.label)
                    .setSelectionFlags(if (sc.forced) C.SELECTION_FLAG_FORCED else 0)
                    .build()
            })
            .build()
    }

    /** Initial preferences so the right tracks are picked before the exact overrides apply. */
    fun trackPrefs(subtitle: SubtitleTrack?, audio: AudioTrack?) {
        trackSelector.parameters = trackSelector.buildUponParameters()
            .clearOverrides()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, subtitle == null)
            .setPreferredTextLanguage(subtitle?.language)
            .setPreferredAudioLanguage(audio?.language)
            .setSelectUndeterminedTextLanguage(false)
            .build()
    }

    /**
     * Pin the audio / subtitle choice once the player knows the tracks. Embedded streams map by
     * their order in the container ([AudioTrack.ordinal]); sidecars by their Format id.
     * Returns false if the wanted track isn't in this stream (caller re-plans the stream).
     */
    override fun applyTracks(tracks: Tracks, audio: AudioTrack?, subtitle: SubtitleTrack?): Boolean {
        var ok = true
        val b = trackSelector.buildUponParameters()
        val audioGroups = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
        if (audio != null && audioGroups.size > 1) {
            val g = audioGroups.getOrNull(audio.ordinal)?.takeIf { audioGroups.size > audio.ordinal }
                ?: audioGroups.firstOrNull { grp -> grp.getTrackFormat(0).language?.let { com.ribin.lumenplay.core.prefs.Languages.normalize(it) } == com.ribin.lumenplay.core.prefs.Languages.normalize(audio.language) }
            if (g != null) b.setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, 0)) else ok = false
        }
        val textGroups = tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }
        if (subtitle == null) {
            b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
        } else {
            val sidecar = textGroups.firstOrNull { g -> (0 until g.length).any { g.getTrackFormat(it).id?.contains("${sidecarId(subtitle.id)}@") == true } }
            val embedded = textGroups.filter { g -> (0 until g.length).none { g.getTrackFormat(it).id?.contains(SIDECAR) == true } }
            val g = if (subtitle.external) sidecar else (sidecar ?: embedded.getOrNull(subtitle.ordinal))
            if (g != null) {
                b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                b.setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, 0))
            } else {
                b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                ok = false
            }
        }
        trackSelector.parameters = b.build()
        return ok
    }

    fun release() {
        onNetworkTrouble = null
        main.removeCallbacksAndMessages(null)
        runCatching { boost?.release() }
        boost = null
        runCatching { night?.release() }
        night = null
        runCatching { session.release() }
        runCatching { player.release() }
    }

    /** Settings → Audio: night mode (compressor + limiter) and boost on the decoded audio. */
    private fun attachAudioFx(audioSessionId: Int) {
        runCatching { night?.release() }
        night = null
        if (audioSessionId != C.AUDIO_SESSION_ID_UNSET && settings.audio.nightMode) {
            night = runCatching { nightMode(audioSessionId) }.getOrNull()
        }
        if (settings.audio.boost != AudioBoost.NONE) attachBoost(audioSessionId)
    }

    /**
     * Night mode: one full-band compressor (−30 dBFS threshold, 3:1, +8 dB make-up gain lifts
     * dialogue) followed by a −2 dBFS limiter that catches what is still loud.
     */
    private fun nightMode(audioSessionId: Int): DynamicsProcessing {
        val ch = 8
        val cfg = DynamicsProcessing.Config.Builder(
            DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION, ch,
            false, 0, true, 1, false, 0, true,
        ).build()
        val band = DynamicsProcessing.MbcBand(true, 20_000f, 8f, 120f, 3f, -30f, 0f, -90f, 1f, 0f, 8f)
        val limiter = DynamicsProcessing.Limiter(true, true, 0, 1f, 60f, 10f, -2f, 0f)
        for (c in 0 until ch) {
            cfg.setMbcBandByChannelIndex(c, 0, band)
            cfg.setLimiterByChannelIndex(c, limiter)
        }
        return DynamicsProcessing(0, audioSessionId, cfg).apply { enabled = true }
    }

    private fun attachBoost(audioSessionId: Int) {
        runCatching { boost?.release() }
        boost = null
        if (audioSessionId == C.AUDIO_SESSION_ID_UNSET) return
        boost = runCatching {
            LoudnessEnhancer(audioSessionId).apply {
                setTargetGain((settings.audio.boost.gainDb * 100).toInt()) // millibels
                enabled = true
            }
        }.getOrNull()
    }

    /**
     * The audio sink builder honouring Settings → Audio passthrough. A Context-built
     * DefaultAudioSink ignores setAudioCapabilities() (it reads and tracks the device's own
     * capabilities), so:
     *  - when the user's choices allow everything the device bitstreams ("Auto", nothing
     *    switched off): the Context builder, so HDMI hot-plug changes are still tracked;
     *  - otherwise: a Context-less builder with the filtered capabilities, fixed for this
     *    engine (one playback; a new title builds a new engine and re-reads the device).
     */
    private fun audioSinkBuilder(ctx: Context): DefaultAudioSink.Builder {
        val device = runCatching { AudioCapabilities.getCapabilities(ctx) }.getOrDefault(AudioCapabilities.DEFAULT_AUDIO_CAPABILITIES)
        val allowed = PassthroughCaps.allowedEncodings(
            off = settings.audio.passthrough == PassthroughMode.OFF,
            passthrough = passthrough,
            deviceSupports = device::supportsEncoding,
        ) ?: return DefaultAudioSink.Builder(ctx)
        @Suppress("DEPRECATION")
        val caps = AudioCapabilities(allowed, device.maxChannelCount)
        return DefaultAudioSink.Builder().setAudioCapabilities(caps)
    }

    companion object {
        private val SESSION_IDS = AtomicInteger()
        const val SIDECAR = "ext:"
        fun sidecarId(trackId: String) = "$SIDECAR$trackId"

        /** The app's heap limit in MB (no largeHeap): ActivityManager.memoryClass. */
        fun memoryClassMb(context: Context): Int =
            context.getSystemService(ActivityManager::class.java)?.memoryClass ?: 0

        /**
         * Bytes of media kept in memory (Java heap): the choice's size, at most a third of the
         * heap limit ([BufferSize.effectiveMb]) — Large's 100 MB would not fit a small heap.
         */
        fun bufferBytes(context: Context, b: BufferSize): Int = BufferSize.effectiveMb(b, memoryClassMb(context)) * 1024 * 1024

        /** Passthrough set for the engine: only when the decision bitstreams. */
        fun passthroughFor(settings: AppSettings, sinkPassthrough: Set<String>): Set<String> {
            val a = settings.audio
            if (a.passthrough == PassthroughMode.OFF || a.needsPcm) return emptySet()
            val max = a.channels.max
            if (max != null && max <= 2) return emptySet()
            return sinkPassthrough.filter {
                when (it) {
                    "ac3" -> a.passthroughAc3
                    "eac3" -> a.passthroughEac3
                    "dts" -> a.passthroughDts
                    "dtshd" -> a.passthroughDtsHd
                    "truehd" -> a.passthroughTrueHd
                    else -> false
                }
            }.toSet()
        }
    }
}
