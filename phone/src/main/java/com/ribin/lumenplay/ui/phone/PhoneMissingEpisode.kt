package com.ribin.lumenplay.ui.phone

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ribin.lumenplay.core.library.MissingEpisode
import com.ribin.lumenplay.core.library.CardStyle
import com.ribin.lumenplay.ui.components.SourceBadge
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.details.MissingArt
import com.ribin.lumenplay.ui.details.MissingText
import com.ribin.lumenplay.ui.theme.LocalAppSettings
import com.ribin.lumenplay.ui.theme.LumenColors

/** The TV's missing / upcoming episode card (ui/details/MissingEpisodeUi.kt) at PhoneCard's size; tap or long press = its info. */
@Composable
internal fun PhoneMissingCard(e: MissingEpisode, w: Dp, h: Dp, onOpen: () -> Unit) {
    val scale = cardScale(CardStyle.LANDSCAPE, w)
    val shape = RoundedCornerShape(14.dp)
    Box(Modifier.press(0.96f, onLongClick = onOpen, onClick = onOpen).size(w, h).clip(shape)) {
        MissingArt(e, w, h)
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = 11.dp * scale, end = 10.dp * scale, bottom = 12.dp * scale)) {
            Txt(MissingText.title(e), PT.CardTitle.copy(fontSize = PT.CardTitle.fontSize * scale, color = LumenColors.Muted))
            Txt(remember(e) { MissingText.cardSub(e) }, PT.CardSub.copy(fontSize = PT.CardSub.fontSize * scale), Modifier.padding(top = 2.dp * scale))
        }
        Box(Modifier.fillMaxSize().border(1.dp, Color(0x12FFFFFF), shape))
    }
}

/** What is known about a missing episode, as a bottom sheet (the card menu's heading, then the overview). */
@Composable
internal fun PhoneMissingInfo(episode: MissingEpisode?, onDismiss: () -> Unit) {
    // the sheet keeps drawing the last one while it slides away
    var shown by remember { mutableStateOf(episode) }
    SideEffect { if (episode != null) shown = episode }
    val e = episode ?: shown
    PhoneSheet(episode != null, e?.let(MissingText::title).orEmpty(), onDismiss) {
        if (e == null) return@PhoneSheet
        Row(Modifier.padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            SourceBadge(e.server.kind, size = 18.dp)
            Spacer(Modifier.width(9.dp))
            Txt(MissingText.sheetSub(e), PT.HeroMeta, maxLines = 2)
        }
        MissingText.body(e, LocalAppSettings.current.display)?.let {
            Txt(it, PT.Overview.copy(color = Color(0xE6D7DDE8)), Modifier.padding(top = 6.dp, bottom = 4.dp), maxLines = 20)
        }
        SheetOption("Close", null, selected = false, onClick = onDismiss)
    }
}
