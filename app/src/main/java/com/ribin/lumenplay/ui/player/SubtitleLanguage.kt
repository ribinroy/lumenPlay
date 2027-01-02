package com.ribin.lumenplay.ui.player

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ribin.lumenplay.core.subtitles.SearchLanguages
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.components.showing
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenTokens
import com.ribin.lumenplay.ui.theme.LumenType
import com.ribin.lumenplay.ui.theme.Motion

// Subtitles → "Search online…" → the language (web: screens/playerSearchLanguage.ts): the control
// in the search sheet's header and the language list it opens.

/** Rows of the language list in view (36 dp + 2 dp gaps). */
internal const val LANGUAGE_ROWS = 6

/** The search sheet's language control: the languages being searched ("English · German ▾"), a small chip. */
@Composable
internal fun SearchLanguageChip(languages: String, focused: Boolean, pressed: Boolean, modifier: Modifier = Modifier) {
    val bg by animateColorAsState(if (focused) Color.White else LumenColors.Fill, tween(Motion.T_QUICK), label = "langBg")
    val rim by animateColorAsState(if (focused) Color.White else Color.White.copy(alpha = 0.10f), tween(Motion.T_QUICK), label = "langRim")
    val fg by animateColorAsState(if (focused) LumenColors.OnLight else LumenTokens.Colors.Button, tween(Motion.T_QUICK), label = "langFg")
    val scale by animateFloatAsState(if (pressed) 0.97f else 1f, if (pressed) tween(Motion.T_PRESS) else Motion.springPress(), label = "langP")
    Row(
        modifier.height(26.dp).graphicsLayer { scaleX = scale; scaleY = scale }
            .background(bg, OsdGlass.PillShape).border(1.dp, rim, OsdGlass.PillShape).padding(start = 11.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Txt(languages, LumenType.style(11.sp, FontWeight.Bold, fg), Modifier.weight(1f, fill = false))
        Canvas(Modifier.padding(start = 5.dp).size(12.dp)) {
            val s = size.width / 24f
            drawPath(
                Path().apply { moveTo(6f * s, 9f * s); lineTo(12f * s, 15f * s); lineTo(18f * s, 9f * s) }, fg,
                style = Stroke(2.6f * s, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
        }
    }
}

/** The language list, in the search sheet's place: Settings' languages, then likely ones, then the rest. [row] = focused. */
@Composable
internal fun BoxScope.SubtitleLanguagePanel(langs: SearchLanguages?, row: Int, pressed: Boolean, list: LazyListState) {
    val pState = animateFloatAsState(if (langs != null) 1f else 0f, tween(if (langs != null) 200 else 160, easing = if (langs != null) Motion.EaseOut else Motion.EaseIn), label = "subLang")
    val p by pState
    if (!pState.showing()) return
    val held = remember { arrayOfNulls<SearchLanguages>(1) }
    if (langs != null) held[0] = langs
    val l = held[0] ?: return
    val rows = remember(l) { l.rows }
    Box(Modifier.matchParentSize().graphicsLayer { alpha = p }.background(OsdGlass.Scrim))
    Column(
        Modifier.align(Alignment.BottomCenter).padding(bottom = 56.dp).width(640.dp).height(300.dp)
            .graphicsLayer { alpha = p; translationY = (1f - p) * 24.dp.toPx() }
            .background(OsdGlass.Fill, OsdGlass.Shape).border(1.dp, OsdGlass.Rim, OsdGlass.Shape)
            .padding(horizontal = 14.dp, vertical = 16.dp),
    ) {
        Txt("SUBTITLE LANGUAGE", LumenType.Label, Modifier.padding(start = 8.dp, bottom = 10.dp))
        LazyColumn(Modifier.height((LANGUAGE_ROWS * 38 - 2).dp), state = list, verticalArrangement = Arrangement.spacedBy(2.dp), userScrollEnabled = false) {
            itemsIndexed(rows) { i, r ->
                SheetRow(r.first, r.second, focused = i == row, selected = i == l.selectedRow, pressed = pressed && i == row)
            }
        }
    }
}
