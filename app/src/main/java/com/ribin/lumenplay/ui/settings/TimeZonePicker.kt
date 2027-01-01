package com.ribin.lumenplay.ui.settings

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.ribin.lumenplay.core.prefs.AppSettings
import com.ribin.lumenplay.core.prefs.Pref
import com.ribin.lumenplay.core.prefs.ZonePref
import com.ribin.lumenplay.core.prefs.labelOf
import com.ribin.lumenplay.core.time.TimeZones
import com.ribin.lumenplay.ui.components.dayClock
import com.ribin.lumenplay.ui.components.rememberDayClock
import kotlinx.coroutines.delay
import java.util.TimeZone

/** A row's value (TV + phone): the catalogue's, or for Time zone what was found and its time now ("Automatic · Berlin · 21:16"). */
@Composable
fun settingValue(pref: Pref<*>, settings: AppSettings): String {
    if (pref !is ZonePref) return pref.labelOf(settings)
    val clock = rememberDayClock()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(clock) { while (true) { now = System.currentTimeMillis(); delay(60_000L - now % 60_000L) } }
    val pick = pref.get(settings)
    return TimeZones.value(pick, TimeZone.getDefault().id, offsetMin(now, pick), clock.time(now))
}

/** The picker's rows for [ids], each with its offset and its time at [now]. */
fun zoneOptions(ctx: Context, settings: AppSettings, ids: List<String>, now: Long): List<SheetOption> = ids.map {
    SheetOption(
        it, if (it == TimeZones.AUTOMATIC) TimeZones.AUTOMATIC_LABEL else TimeZones.placeLabel(it) ?: it,
        TimeZones.detail(it, TimeZone.getDefault().id, offsetMin(now, it), dayClock(ctx, settings.display.clock, it).time(now)),
    )
}

/** Automatic, the picked zone when it isn't one of the main cities, then those from west to east. */
fun zoneIds(pick: String, now: Long): List<String> = (listOf(TimeZones.AUTOMATIC, pick) + TimeZones.cities(now)).distinct()

private fun offsetMin(ms: Long, pick: String) = (TimeZones.offsetMs(ms, pick) / 60_000).toInt()
