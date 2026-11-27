package com.ribin.lumenplay.ui.onboarding

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ribin.lumenplay.R
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.ui.components.ServerMark
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType

/**
 * STUB — first-run onboarding (Plex PIN link + Jellyfin Quick Connect) is built separately.
 * Shown when no server is configured; Home takes over automatically once one is saved.
 */
@Composable
fun OnboardingScreen() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Image(painterResource(R.drawable.lumen_logo), null, Modifier.size(40.dp))
            Row(Modifier.padding(top = 22.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                ServerMark(ServerKind.PLEX, size = 28.dp)
                ServerMark(ServerKind.JELLYFIN, size = 28.dp)
            }
            Txt("Connect a server", LumenType.style(24.sp, FontWeight.ExtraBold, LumenColors.Text), Modifier.padding(top = 18.dp))
            Txt("Onboarding is coming soon.", LumenType.Meta, Modifier.padding(top = 6.dp))
        }
    }
}
