package com.ribin.lumenplay.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.ribin.lumenplay.core.prefs.AppSettings
import com.ribin.lumenplay.core.prefs.BufferSize
import com.ribin.lumenplay.core.prefs.Prefs
import com.ribin.lumenplay.core.prefs.SettingItem
import com.ribin.lumenplay.ui.player.engine.PlayerEngine

/** This device's heap limit in MB (ActivityManager.memoryClass), read once. */
@Composable
fun rememberMemoryClassMb(): Int {
    val context = LocalContext.current
    return remember { PlayerEngine.memoryClassMb(context) }
}

/**
 * A setting row's summary (TV + phone): the catalog's, plus what the choice means on this
 * device where that differs per device — Buffer shows the memory it really uses
 * (PlayerEngine caps it to a third of the heap).
 */
fun settingSummary(item: SettingItem.Setting, settings: AppSettings, memoryClassMb: Int): String? =
    if (item.pref == Prefs.BUFFER) {
        listOfNotNull(item.summary, BufferSize.memoryNote(settings.playback.buffer, memoryClassMb)).joinToString(" ")
    } else item.summary
