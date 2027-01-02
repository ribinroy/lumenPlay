// AGP 9's lint flags the unstable SubtitleView constant below even under a declaration-level
// @OptIn (it is inlined into a top-level const): opt the file in instead.
@file:OptIn(UnstableApi::class)

package com.ribin.lumenplay.ui.player

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.res.ResourcesCompat
import androidx.media3.common.Player
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import com.ribin.lumenplay.data.BuildConfig
import com.ribin.lumenplay.ui.video.R
import com.ribin.lumenplay.data.R as DataR
import com.ribin.lumenplay.core.prefs.SubtitleEdge
import com.ribin.lumenplay.core.prefs.SubtitlePosition
import com.ribin.lumenplay.core.prefs.SubtitleSettings

/**
 * The video layer lives OUTSIDE the scaled 960×540 design canvas (LumenPlayRoot draws it
 * under the canvas): a SurfaceView can't follow Compose's graphicsLayer scale, and HDR needs a
 * SurfaceView. While a player screen is up the canvas is transparent, so the OSD (in canvas
 * dp) draws over full-screen video. Subtitles render here too, in real screen space.
 */
@Stable
class VideoHostState {
    /** A player screen is showing (canvas goes transparent over the video layer). */
    var active by mutableStateOf(false)
    var player by mutableStateOf<Player?>(null)
    var subtitles by mutableStateOf(SubtitleSettings())
    /** Screen-height fraction subtitles must clear at the bottom (the OSD's control panel), 0 = none. */
    var subtitleLift by mutableFloatStateOf(0f)
    /**
     * The seek preview (picture, time, chapter) is up, in the strip the lifted subtitles use:
     * they step aside while it shows (subtitles at the top stay).
     */
    var subtitlesHidden by mutableStateOf(false)
    /**
     * Fill the screen, cropping the picture's edges (phone layout: pinch / the Zoom chip, for a
     * 16:9 or 2.39:1 picture on a ~20:9 phone). False = fit, the whole picture (the TV's only mode).
     */
    var zoom by mutableStateOf(false)
}

val LocalVideoHost = staticCompositionLocalOf<VideoHostState?> { null }

@Composable
fun VideoSurface(state: VideoHostState) {
    if (!state.active) return
    AndroidView(
        factory = { VideoHostView(it) },
        modifier = Modifier.fillMaxSize(),
        update = { v ->
            v.bind(state.player)
            v.style(state.subtitles)
            v.lift(state.subtitleLift)
            v.hideSubtitles(state.subtitlesHidden && state.subtitles.position != SubtitlePosition.TOP)
            v.zoom(state.zoom)
        },
        onRelease = { it.bind(null) },
    )
}

/** PlayerView (surface + shutter, no controller) + our own SubtitleView (styled, repositionable). */
@OptIn(UnstableApi::class)
private class VideoHostView(context: Context) : FrameLayout(context), Player.Listener {
    private val playerView = (
        if (BuildConfig.TEXTURE_VIDEO) LayoutInflater.from(context).inflate(R.layout.video_texture, null) as PlayerView
        else PlayerView(context)
    ).apply {
        useController = false
        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
        setShutterBackgroundColor(Color.BLACK)
        setKeepContentOnPlayerReset(true)
        // Media3 1.4 applied this by default; since 1.5 it is opt-in: on Android 14 a SurfaceView
        // inside a Compose AndroidView can show stretched / cropped video after a resize (rotation).
        setEnableComposeSurfaceSyncWorkaround(true)
        subtitleView?.visibility = GONE
        isFocusable = false
        descendantFocusability = FOCUS_BLOCK_DESCENDANTS
        setBackgroundColor(Color.BLACK)
    }
    /** Image cues (PGS / VobSub / DVB) only: Media3 draws those bitmaps. */
    private val subtitleView = SubtitleView(context)
    /** Text cues: our own renderer (soft drop shadow + thin outline, Manrope). */
    private val textCues = LumenCueView(context)
    private var bound: Player? = null
    private var position = SubtitlePosition.BOTTOM
    private var lastStyle: SubtitleSettings? = null

    init {
        isFocusable = false
        descendantFocusability = FOCUS_BLOCK_DESCENDANTS
        addView(playerView, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        addView(subtitleView, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        addView(textCues, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    /** Fit (whole picture) or zoom (fill the screen, edges cropped). */
    fun zoom(on: Boolean) {
        val mode = if (on) AspectRatioFrameLayout.RESIZE_MODE_ZOOM else AspectRatioFrameLayout.RESIZE_MODE_FIT
        if (playerView.resizeMode != mode) playerView.resizeMode = mode
    }

    fun bind(p: Player?) {
        if (p === bound) return
        bound?.removeListener(this)
        bound = p
        playerView.player = p
        show(emptyList())
        p?.addListener(this)
    }

    private var liftTarget = 0f
    private var liftAnim: ValueAnimator? = null

    /** Raise bottom subtitles above the OSD panel ([f] = screen fraction), eased over 220 ms. */
    fun lift(f: Float) {
        if (f == liftTarget) return
        liftTarget = f
        liftAnim?.cancel()
        liftAnim = ValueAnimator.ofFloat(textCues.lift, f).apply {
            duration = 220
            interpolator = DecelerateInterpolator()
            addUpdateListener { a ->
                val v = a.animatedValue as Float
                textCues.lift = v
                subtitleView.setBottomPaddingFraction(maxOf(basePadding(), v))
            }
            start()
        }
    }

    private var subtitlesHidden = false

    /** Fade the subtitles out / back in (120 ms, with the seek preview). */
    fun hideSubtitles(hide: Boolean) {
        if (hide == subtitlesHidden) return
        subtitlesHidden = hide
        for (v in listOf(textCues, subtitleView)) v.animate().alpha(if (hide) 0f else 1f).setDuration(120).start()
    }

    private fun basePadding() = if (position == SubtitlePosition.RAISED) 0.2f else SubtitleView.DEFAULT_BOTTOM_PADDING_FRACTION

    fun style(s: SubtitleSettings) {
        if (s == lastStyle) return
        lastStyle = s
        position = s.position
        val bgAlpha = (s.background.alpha * 255).toInt()
        val edge = when (s.edge) {
            SubtitleEdge.NONE -> CaptionStyleCompat.EDGE_TYPE_NONE
            SubtitleEdge.OUTLINE -> CaptionStyleCompat.EDGE_TYPE_OUTLINE
            SubtitleEdge.DROP_SHADOW -> CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW
            SubtitleEdge.RAISED -> CaptionStyleCompat.EDGE_TYPE_RAISED
            SubtitleEdge.DEPRESSED -> CaptionStyleCompat.EDGE_TYPE_DEPRESSED
        }
        val typeface = runCatching {
            ResourcesCompat.getFont(context, if (s.bold) DataR.font.manrope_extrabold else DataR.font.manrope_semibold)
        }.getOrNull() ?: if (s.bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        subtitleView.setStyle(CaptionStyleCompat(s.color.argb.toInt(), Color.argb(bgAlpha, 0, 0, 0), Color.TRANSPARENT, edge, Color.BLACK, typeface))
        subtitleView.setFractionalTextSize(BASE_TEXT_FRACTION * s.size.scale)
        subtitleView.setApplyEmbeddedStyles(true)
        subtitleView.setApplyEmbeddedFontSizes(false)
        subtitleView.setBottomPaddingFraction(maxOf(basePadding(), textCues.lift))
        textCues.style(s, typeface)
        bound?.let { show(it.currentCues.cues) }
    }

    override fun onCues(cueGroup: CueGroup) {
        show(cueGroup.cues)
    }

    private fun show(cues: List<Cue>) {
        val placed = place(cues)
        subtitleView.setCues(placed.filter { it.bitmap != null })
        textCues.setCues(placed.filter { it.bitmap == null && !it.text.isNullOrBlank() })
    }

    /** "Top" moves bottom-anchored text cues to the top of the frame (positioned cues stay). */
    private fun place(cues: List<Cue>): List<Cue> {
        if (position != SubtitlePosition.TOP) return cues
        return cues.map { c ->
            if (c.bitmap != null || c.line != Cue.DIMEN_UNSET) c
            else c.buildUpon().setLine(0.06f, Cue.LINE_TYPE_FRACTION).setLineAnchor(Cue.ANCHOR_TYPE_START).build()
        }
    }
}

/** Subtitle text height as a fraction of the video area at "Normal" (Media3's default ×0.85). */
private const val BASE_TEXT_FRACTION = SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * 0.85f

/**
 * Text subtitles, drawn like LumenTV's text over art: a soft, generous drop shadow plus a thin
 * dark outline (Media3's edge styles are fixed and too faint on bright scenes). Honours size,
 * colour, background, bold, edge style and position; cues with an explicit line position keep it.
 */
@OptIn(UnstableApi::class)
private class LumenCueView(context: Context) : View(context) {
    private var cues: List<Cue> = emptyList()
    private var settings = SubtitleSettings()
    private val fill = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
    }
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()

    /** Extra clearance at the bottom (screen fraction) while the OSD panel is up. */
    var lift = 0f
        set(v) { if (field != v) { field = v; invalidate() } }

    init { isFocusable = false; setWillNotDraw(false) }

    fun style(s: SubtitleSettings, typeface: Typeface) {
        settings = s
        fill.typeface = typeface
        stroke.typeface = typeface
        invalidate()
    }

    fun setCues(c: List<Cue>) {
        if (c == cues) return
        cues = c
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if (cues.isEmpty() || width == 0 || height == 0) return
        val s = settings
        val ts = height * BASE_TEXT_FRACTION * s.size.scale
        fill.textSize = ts
        stroke.textSize = ts
        fill.color = s.color.argb.toInt()
        val shadowR = ts * 0.22f
        val shadowDy = ts * 0.07f
        when (s.edge) {
            SubtitleEdge.NONE -> fill.clearShadowLayer()
            SubtitleEdge.RAISED -> fill.setShadowLayer(ts * 0.04f, -ts * 0.04f, -ts * 0.04f, Color.argb(230, 0, 0, 0))
            SubtitleEdge.DEPRESSED -> fill.setShadowLayer(ts * 0.04f, ts * 0.04f, ts * 0.04f, Color.argb(230, 0, 0, 0))
            else -> fill.setShadowLayer(shadowR, 0f, shadowDy, Color.argb(235, 0, 0, 0))
        }
        val outline = s.edge == SubtitleEdge.OUTLINE || s.edge == SubtitleEdge.DROP_SHADOW
        stroke.strokeWidth = if (s.edge == SubtitleEdge.OUTLINE) ts * 0.10f else ts * 0.06f
        stroke.color = Color.argb(if (s.edge == SubtitleEdge.OUTLINE) 230 else 150, 0, 0, 0)
        stroke.setShadowLayer(shadowR, 0f, shadowDy, Color.argb(200, 0, 0, 0))
        bg.color = Color.argb((s.background.alpha * 255).toInt(), 0, 0, 0)

        val maxW = (width * 0.82f).toInt()
        val bottomPad = height * maxOf(lift, when (s.position) {
            SubtitlePosition.RAISED -> 0.2f
            else -> SubtitleView.DEFAULT_BOTTOM_PADDING_FRACTION
        })
        var bottom = height - bottomPad
        // last cue at the bottom, earlier ones stacked above it
        for (cue in cues.asReversed()) {
            val text = cue.text ?: continue
            val layout = StaticLayout.Builder.obtain(text, 0, text.length, fill, maxW)
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                .setLineSpacing(0f, 1.05f)
                .setIncludePad(false)
                .build()
            val h = layout.height.toFloat()
            val top = if (cue.line != Cue.DIMEN_UNSET && cue.lineType == Cue.LINE_TYPE_FRACTION) {
                val y = cue.line * height
                when (cue.lineAnchor) {
                    Cue.ANCHOR_TYPE_END -> y - h
                    Cue.ANCHOR_TYPE_MIDDLE -> y - h / 2f
                    else -> y
                }
            } else (bottom - h).also { bottom = it - ts * 0.25f }
            val left = (width - maxW) / 2f
            canvas.save()
            canvas.translate(left, top)
            if (bg.alpha > 0) for (i in 0 until layout.lineCount) {
                val pad = ts * 0.25f
                rect.set(layout.getLineLeft(i) - pad, layout.getLineTop(i).toFloat(), layout.getLineRight(i) + pad, layout.getLineBottom(i).toFloat())
                canvas.drawRoundRect(rect, ts * 0.15f, ts * 0.15f, bg)
            }
            if (outline) {
                // the same layout re-drawn with the stroke paint
                val strokeLayout = StaticLayout.Builder.obtain(text, 0, text.length, stroke, maxW)
                    .setAlignment(Layout.Alignment.ALIGN_CENTER)
                    .setLineSpacing(0f, 1.05f)
                    .setIncludePad(false)
                    .build()
                strokeLayout.draw(canvas)
            }
            layout.draw(canvas)
            canvas.restore()
        }
    }
}
