package com.ribin.lumenplay.ui.settings

import androidx.compose.foundation.focusable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import com.ribin.lumenplay.core.prefs.SettingsSection

/**
 * Registers this focusable as "<section>/<key>" so the pane can restore focus to it (entering
 * from the nav, after a sheet closes). No recomposition when focus moves.
 */
@Composable
fun Modifier.focusKey(vm: SettingsViewModel, section: SettingsSection, key: String): Modifier {
    val fr = remember { FocusRequester() }
    val id = "${section.id}/$key"
    DisposableEffect(id, fr) {
        vm.registerFocus(id, fr)
        onDispose { vm.unregisterFocus(id, fr) }
    }
    return this.focusRequester(fr)
}
