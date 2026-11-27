package com.ribin.lumenplay.ui.player

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ribin.lumenplay.ui.components.Format
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType

/**
 * STUB — the Media3 player is built separately. Receives the chosen version
 * ([serverKey] = "<KIND>:<serverId>", [itemId]) and the start position in ms.
 */
@Composable
fun PlayerScreen(serverKey: String, itemId: String, positionMs: Long) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Txt("Player", LumenType.style(24.sp, FontWeight.ExtraBold, LumenColors.Text))
            val from = if (positionMs > 0) "from ${Format.runtime(positionMs) ?: "0m"}" else "from the start"
            Txt("Would play item $itemId on ${serverKey.substringBefore(':')} $from", LumenType.Meta, Modifier.padding(top = 6.dp))
            Txt("Coming soon · press Back", LumenType.Meta, Modifier.padding(top = 4.dp))
        }
    }
}
