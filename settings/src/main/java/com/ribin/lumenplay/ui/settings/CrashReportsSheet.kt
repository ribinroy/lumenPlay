package com.ribin.lumenplay.ui.settings

import android.content.Context
import androidx.compose.runtime.withFrameNanos
import com.ribin.lumenplay.core.time.TimeZones
import com.ribin.lumenplay.ui.components.DayClock
import com.ribin.lumenplay.core.diag.CrashLogStore
import com.ribin.lumenplay.core.diag.CrashReport
import com.ribin.lumenplay.data.CrashGuard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val CLEAR = "clear"
private const val TITLE = "Diagnostics"

/** Settings → About → Diagnostics row text: "3 reports" (read off the main thread). */
suspend fun crashReportsSummary(ctx: Context): String = withContext(Dispatchers.IO) {
    when (val n = CrashGuard.store(ctx).count) {
        0 -> "No crashes recorded"
        1 -> "1 crash / app-exit report"
        else -> "$n crash / app-exit reports"
    }
}

/**
 * Settings → About → Diagnostics: the local crash log (last 10 reports, newest first). Picking
 * one shows it; "Clear all" empties the log. Reports never leave the device.
 */
suspend fun crashReportsSheet(ctx: Context, scope: CoroutineScope, openSheet: (SheetRequest) -> Unit): SheetRequest {
    val store = CrashGuard.store(ctx)
    val list = withContext(Dispatchers.IO) { store.list() }
    if (list.isEmpty()) {
        return SheetRequest.Info(TITLE, "Recent crashes and app exits. Nothing leaves this device.", listOf("Log" to "Empty — no crashes, ANRs or low-memory exits recorded."))
    }
    val options = list.map { (name, r) ->
        SheetOption(name, r.summary.ifBlank { r.kind.label }, "${r.kind.label} · ${CrashLogStore.formatTime(TimeZones.wallMs(r.timeMs), DayClock.UTC)} · ${r.version}")
    } + SheetOption(CLEAR, "Clear all reports", "${list.size} saved on this device")
    return SheetRequest.Options(TITLE, "Recent crashes and app exits (last 10). Nothing leaves this device.", options, selected = emptyList()) { id ->
        // the picker closes itself after onPick: open the next sheet a frame later
        scope.launch {
            withFrameNanos { }
            if (id == CLEAR) {
                withContext(Dispatchers.IO) { store.clear() }
                openSheet(crashReportsSheet(ctx, scope, openSheet))
            } else {
                withContext(Dispatchers.IO) { store.read(id) }?.let { openSheet(reportSheet(it)) }
            }
        }
    }
}

private fun reportSheet(r: CrashReport): SheetRequest.Info {
    val head = listOf(
        "When" to CrashLogStore.formatTime(TimeZones.wallMs(r.timeMs), DayClock.UTC),
        "What" to r.kind.label,
        "Version" to r.version,
        "Thread" to r.thread,
        "Error" to r.summary,
    )
    val body = r.details.lines().map { it.trim() }.filter { it.isNotEmpty() }.take(MAX_LINES).map { line ->
        when {
            line.startsWith("at ") -> "at" to line.removePrefix("at ")
            line.startsWith("Caused by: ") -> "Caused by" to line.removePrefix("Caused by: ")
            line.contains(": ") && line.indexOf(": ") < 24 -> line.substringBefore(": ") to line.substringAfter(": ")
            else -> "" to line
        }
    }
    return SheetRequest.Info(r.summary.ifBlank { r.kind.label }, "${r.kind.label} · ${CrashLogStore.formatTime(TimeZones.wallMs(r.timeMs), DayClock.UTC)}", head + body)
}

private const val MAX_LINES = 160
