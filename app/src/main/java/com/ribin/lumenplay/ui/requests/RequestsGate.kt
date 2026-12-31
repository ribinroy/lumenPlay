package com.ribin.lumenplay.ui.requests

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.ribin.lumenplay.core.kids.KidsCopy
import com.ribin.lumenplay.data.AppGraph
import com.ribin.lumenplay.data.RequestAccess
import com.ribin.lumenplay.data.RequestsHub
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType

/**
 * Around every request page, on the TV and the phone, however it was reached (a card, the back
 * stack, a restored state): in Kids the page — and its ViewModel — is never made.
 */
@Composable
fun RequestsGate(graph: AppGraph, content: @Composable () -> Unit) {
    val kids by graph.kids.state.collectAsState()
    when (RequestsHub.access(kids)) {
        RequestAccess.OPEN -> content()
        RequestAccess.BLOCKED -> Box(Modifier.fillMaxSize().background(LumenColors.Bg).padding(24.dp)) { Txt(KidsCopy.BLOCKED, LumenType.Meta, Modifier.align(Alignment.Center), maxLines = 3) }
        RequestAccess.WAIT -> Unit
    }
}
