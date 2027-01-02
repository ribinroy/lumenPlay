package com.ribin.lumenplay.ui.phone

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.Motion

/** A short notice (a write a server refused), bottom centre above the tab bar. */
@Composable
fun BoxScope.PhoneNotice(notice: String?) {
    AnimatedVisibility(
        notice != null,
        Modifier.align(Alignment.BottomCenter).padding(bottom = LocalTabBarSpace.current + 18.dp),
        enter = fadeIn(tween(Motion.T_FADE)), exit = fadeOut(tween(Motion.T_FADE)),
    ) {
        val last = remember { arrayOf("") }
        notice?.let { last[0] = it }
        Box(Modifier.glass(16.dp, base = LumenColors.Glass).padding(horizontal = 16.dp, vertical = 10.dp)) {
            Txt(last[0], PT.Body.copy(color = LumenColors.Text))
        }
    }
}
