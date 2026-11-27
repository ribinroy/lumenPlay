package com.ribin.lumenplay.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.ribin.lumenplay.core.prefs.SettingsSection
import com.ribin.lumenplay.update.Updater
import kotlinx.coroutines.launch

/** Settings → About: "Check for updates" (GitHub releases of the public releases repo). */
@Composable
fun UpdateRow(vm: SettingsViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by Updater.state.collectAsState()
    // one quiet check a day when About is opened (no background polling anywhere else)
    LaunchedEffect(Unit) { Updater.autoCheck(context) }
    val busy = state is Updater.State.Checking || state is Updater.State.Downloading || state is Updater.State.Installing
    GlassRow(
        Modifier.focusKey(vm, SettingsSection.ABOUT, "update"),
        onFocus = { if (it) vm.lastFocusedKey[SettingsSection.ABOUT] = "update" },
        onClick = { if (!busy) scope.launch { Updater.primaryAction(context) } },
    ) {
        RowText("Check for updates", Updater.describe(state))
        HSpace(14.dp)
        if (busy) { Spinner(); HSpace(10.dp) }
        ValuePill("v${Updater.currentVersion}", chevron = false)
    }
}
