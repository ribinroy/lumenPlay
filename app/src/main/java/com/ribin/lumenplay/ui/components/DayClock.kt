package com.ribin.lumenplay.ui.components

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.ribin.lumenplay.core.prefs.ClockFormat
import com.ribin.lumenplay.core.time.TimeZones
import com.ribin.lumenplay.ui.theme.LocalAppSettings
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Every time of day on screen: Settings → Display → Clock format and Time zone. Get it with [rememberDayClock]. */
@Stable
class DayClock(private val format: java.text.DateFormat, private val zone: String) {
    // the zone is in the time handed over (TimeZones.wallMs), never in the formatter
    init { format.timeZone = UTC }

    fun time(ms: Long): String = format.format(Date(TimeZones.wallMs(ms, zone)))
    /** [ms] for another format set to UTC (the guide's "Thu 1 Jan"). */
    fun wall(ms: Long): Date = Date(TimeZones.wallMs(ms, zone))
    fun daysAhead(ms: Long, nowMs: Long): Long = TimeZones.daysAhead(ms, nowMs, zone)

    companion object { val UTC: TimeZone = TimeZone.getTimeZone("UTC") }
}

/** A new clock when a setting, or the device's own zone, time or 12 / 24-hour choice changes. */
@Composable
fun rememberDayClock(): DayClock {
    val ctx = LocalContext.current
    val display = LocalAppSettings.current.display
    return remember(ctx, display.clock, display.timeZone, DeviceClock.changes) { dayClock(ctx, display.clock, display.timeZone) }
}

fun dayClock(ctx: Context, f: ClockFormat, zone: String): DayClock = DayClock(when (f) {
    ClockFormat.SYSTEM -> android.text.format.DateFormat.getTimeFormat(ctx)
    ClockFormat.H12 -> SimpleDateFormat("h:mm a", Locale.getDefault())
    ClockFormat.H24 -> SimpleDateFormat("HH:mm", Locale.getDefault())
}, zone)

/** Counts the device's clock changes while the app runs, so nothing on screen keeps an old zone. */
object DeviceClock {
    var changes by mutableIntStateOf(0)
        private set

    fun watch(ctx: Context) {
        val filter = IntentFilter(Intent.ACTION_TIMEZONE_CHANGED).apply { addAction(Intent.ACTION_TIME_CHANGED) }
        ContextCompat.registerReceiver(ctx, object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) { changes++ }
        }, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }
}
