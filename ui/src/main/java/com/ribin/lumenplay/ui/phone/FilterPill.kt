package com.ribin.lumenplay.ui.phone

import com.ribin.lumenplay.ui.components.LocalServerMarks
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.ui.components.ServerMark
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import com.ribin.lumenplay.core.library.LibraryFilters
import androidx.compose.foundation.layout.FlowRow
import com.ribin.lumenplay.core.library.label

/** One group of a chip sheet, wrapping. */
@Composable
fun ChipOptions(s: LibraryFilters.Companion.Section, onPick: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        s.options.forEach { o -> FilterPill(o.label, selected = o.on) { onPick(o.id) } }
    }
}

/**
 * The TV FilterChip for touch: a glass pill, accent-tinted when [selected]; [mark] prefixes a
 * server mark (library chips); [value] renders "Label  Value ▾" (pickers).
 */
@Composable
fun FilterPill(label: String, selected: Boolean = false, mark: ServerKind? = null, value: String? = null, onClick: () -> Unit) {
    val shape = RoundedCornerShape(99.dp)
    Row(
        Modifier.press(0.95f, onClick = onClick).height(TvScale.dp(30f))
            .backdropBlur(shape)
            .background(if (selected) Color(0x268FB9FF) else LumenColors.Fill, shape)
            .border(1.dp, if (selected) Color(0x8C8FB9FF) else LumenColors.Border, shape)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        if (mark != null && LocalServerMarks.current) ServerMark(mark, size = 12.dp)
        val fg = if (selected) Color.White else Color(0xC7EEF1F6)
        val base = LumenType.style(TvScale.sp(10.5f), FontWeight.SemiBold, fg, letterSpacing = TvScale.sp(0.1f))
        if (value == null) Txt(label, base)
        else {
            Txt(label, base.copy(color = fg.copy(alpha = fg.alpha * 0.62f)))
            Txt(value, base.copy(fontWeight = FontWeight.Bold))
            GlyphIcon(Glyph.CHEVRON_DOWN, fg, size = 12.dp, stroke = 2.dp)
        }
    }
}
