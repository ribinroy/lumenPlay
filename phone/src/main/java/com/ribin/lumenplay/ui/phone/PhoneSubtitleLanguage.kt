package com.ribin.lumenplay.ui.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ribin.lumenplay.core.subtitles.SearchLanguages
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenTokens
import com.ribin.lumenplay.ui.theme.LumenType

/** The "Find subtitles" sheet's first line: where the results come from, and the TV's language control for touch. */
@Composable
internal fun PhoneSearchLanguage(source: String, languages: String, enabled: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(99.dp)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Txt(source, PT.Small)
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End) {
            // the 40 dp chip sits in a 48 dp touch area
            Row(Modifier.press(0.96f, enabled = enabled, onClick = onClick).padding(vertical = 4.dp)) {
                Row(
                    Modifier.height(40.dp).background(LumenColors.Fill, shape).border(1.dp, LumenColors.Border, shape).padding(start = 16.dp, end = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Txt(languages, LumenType.style(TvScale.sp(10.5f), FontWeight.Bold, LumenTokens.Colors.Button), Modifier.weight(1f, fill = false))
                    GlyphIcon(Glyph.CHEVRON_DOWN, LumenTokens.Colors.Button, Modifier.padding(start = 6.dp), size = 14.dp, stroke = 2.dp)
                }
            }
        }
    }
}

/** The language list as a sheet of its own (the search waits underneath: Back returns to it). [onPick]: null = Settings' languages. */
@Composable
internal fun PhoneSubtitleLanguages(langs: SearchLanguages?, onPick: (String?) -> Unit, onClose: () -> Unit) {
    val held = remember { arrayOfNulls<SearchLanguages>(1) }
    if (langs != null) held[0] = langs
    val l = held[0]
    PhoneSheet(langs != null, "Subtitle language", onClose) {
        if (l == null) return@PhoneSheet
        Column { l.rows.forEachIndexed { i, (label, tag) -> OptionRow(label, tag, i == l.selectedRow) { onPick(l.at(i)) } } }
    }
}
