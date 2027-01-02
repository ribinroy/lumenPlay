package com.ribin.lumenplay.ui.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.ribin.lumenplay.ui.theme.LumenColors

@Composable
fun DownloadBar(progress: Float) {
    Box(Modifier.padding(top = 10.dp).fillMaxWidth().height(4.dp).background(Color(0x26FFFFFF), RoundedCornerShape(2.dp))) {
        Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).height(4.dp).background(LumenColors.Accent, RoundedCornerShape(2.dp)))
    }
}
