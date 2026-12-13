package com.ribin.lumenplay.ui.phone

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.ribin.lumenplay.data.AppGraph
import com.ribin.lumenplay.link.DeepLinks
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.nav.PLAY_LINK_WHY
import com.ribin.lumenplay.ui.nav.playLinkQuestion
import com.ribin.lumenplay.ui.nav.playLinkTitle

/**
 * Phone: the TV's "Play <title>?" for a play link from another app (not LumenTV), as a bottom
 * sheet with Play / Cancel; the scrim, Back or a swipe down drops the link.
 */
@Composable
fun PhonePlayLinkAsk(graph: AppGraph) {
    val ask by DeepLinks.ask.collectAsState()
    // the last question stays drawn while the sheet slides away
    var shown by remember { mutableStateOf(ask) }
    ask?.let { shown = it }
    val a = ask
    LaunchedEffect(a?.request) { a?.request?.let { r -> playLinkTitle(graph, r)?.let { DeepLinks.titled(r, it) } } }
    PhoneSheet(a != null, playLinkQuestion(shown?.title), onDismiss = { DeepLinks.answer(false) }) {
        Txt(PLAY_LINK_WHY, PT.Lead, Modifier.padding(bottom = 18.dp), maxLines = 3)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PillBtn("Play", primary = true, onClick = { DeepLinks.answer(true) })
            PillBtn("Cancel", onClick = { DeepLinks.answer(false) })
        }
    }
}
