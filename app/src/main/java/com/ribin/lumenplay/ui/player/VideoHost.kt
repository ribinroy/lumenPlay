package com.ribin.lumenplay.ui.player

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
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
import com.ribin.lumenplay.R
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
        },
        onRelease = { it.bind(null) },
    )
}

/** PlayerView (surface + shutter, no controller) + our own SubtitleView (styled, repositionable). */
@OptIn(UnstableApi::class)
private class VideoHostView(context: Context) : FrameLayout(context), Player.Listener {
    private val playerView = PlayerView(context).apply {
        useController = false
        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
        setShutterBackgroundColor(Color.BLACK)
        setKeepContentOnPlayerReset(true)
        subtitleView?.visibility = GONE
        isFocusable = false
        descendantFocusability = FOCUS_BLOCK_DESCENDANTS
        setBackgroundColor(Color.BLACK)
    }
    private val subtitleView = SubtitleView(context)
    private var bound: Player? = null
    private var position = SubtitlePosition.BOTTOM
    private var lastStyle: SubtitleSettings? = null

    init {
        isFocusable = false
        descendantFocusability = FOCUS_BLOCK_DESCENDANTS
        addView(playerView, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        addView(subtitleView, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    fun bind(p: Player?) {
        if (p === bound) return
        bound?.removeListener(this)
        bound = p
        playerView.player = p
        subtitleView.setCues(emptyList())
        p?.addListener(this)
    }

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
            ResourcesCompat.getFont(context, if (s.bold) R.font.manrope_extrabold else R.font.manrope_semibold)
        }.getOrNull() ?: if (s.bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        subtitleView.setStyle(CaptionStyleCompat(s.color.argb.toInt(), Color.argb(bgAlpha, 0, 0, 0), Color.TRANSPARENT, edge, Color.BLACK, typeface))
        subtitleView.setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * s.size.scale)
        subtitleView.setApplyEmbeddedStyles(true)
        subtitleView.setApplyEmbeddedFontSizes(false)
        subtitleView.setBottomPaddingFraction(
            when (s.position) {
                SubtitlePosition.BOTTOM -> SubtitleView.DEFAULT_BOTTOM_PADDING_FRACTION
                SubtitlePosition.RAISED -> 0.2f
                SubtitlePosition.TOP -> SubtitleView.DEFAULT_BOTTOM_PADDING_FRACTION
            },
        )
        bound?.let { subtitleView.setCues(place(it.currentCues.cues)) }
    }

    override fun onCues(cueGroup: CueGroup) {
        subtitleView.setCues(place(cueGroup.cues))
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
