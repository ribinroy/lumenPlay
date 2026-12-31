package com.ribin.lumenplay.ui.live

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.ribin.lumenplay.core.livetv.LiveChannel
import com.ribin.lumenplay.core.livetv.LiveProgram
import com.ribin.lumenplay.ui.components.LocalArtwork
import com.ribin.lumenplay.ui.theme.LocalAppSettings
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.components.clockFormatter
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Guide times as Settings → Display → Clock format shows them; [day] names another day than today. */
@Stable
class LiveClock(private val time: java.text.DateFormat) {
    private val dayName = SimpleDateFormat("EEE d MMM", Locale.getDefault())
    fun time(ms: Long): String = time.format(Date(ms))
    fun range(p: LiveProgram): String = "${time(p.startMs)} – ${time(p.endMs)}"

    fun day(ms: Long, nowMs: Long): String {
        val a = Calendar.getInstance().apply { timeInMillis = ms }
        val b = Calendar.getInstance().apply { timeInMillis = nowMs }
        fun same() = a.get(Calendar.YEAR) == b.get(Calendar.YEAR) && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)
        if (same()) return "Today"
        b.add(Calendar.DAY_OF_YEAR, 1)
        return if (same()) "Tomorrow" else dayName.format(Date(ms))
    }
}

@Composable
fun rememberLiveClock(): LiveClock {
    val ctx = LocalContext.current
    val format = LocalAppSettings.current.display.clock
    return remember(ctx, format) { LiveClock(clockFormatter(ctx, format)) }
}

/** "5  Harbour One". */
fun channelLabel(c: LiveChannel): String = listOfNotNull(c.number, c.name).joinToString("  ")

/** A channel's logo, whole (never cropped); its name's initials until it is there, or without one. */
@Composable
fun ChannelLogo(c: LiveChannel, w: Dp, h: Dp, modifier: Modifier = Modifier, text: TextStyle = LumenType.style(12.sp, FontWeight.ExtraBold, LumenColors.Text2)) {
    val ctx = LocalContext.current
    val resolver = LocalArtwork.current
    val density = LocalDensity.current
    val request = remember(c.key, c.logo, w, h, resolver) {
        with(density) { resolver.coil(ctx, c.server, c.logo, w.roundToPx(), h.roundToPx()) }
    }
    var shown by remember(request) { mutableStateOf(false) }
    Box(modifier.size(w, h), contentAlignment = Alignment.Center) {
        if (!shown) Txt(c.name.split(' ').filter { it.isNotEmpty() }.take(2).joinToString("") { it.take(1) }.uppercase(Locale.getDefault()), text)
        if (request != null) AsyncImage(request, null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize(), onSuccess = { shown = true })
    }
}

/** How far a programme is: a thin track, white like the cards' own. */
@Composable
fun LiveProgress(fraction: Float, modifier: Modifier, h: Dp) {
    val shape = RoundedCornerShape(h / 2)
    Box(modifier.height(h).clip(shape).background(LumenColors.ProgressTrack)) {
        Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(LumenColors.Text, shape))
    }
}
