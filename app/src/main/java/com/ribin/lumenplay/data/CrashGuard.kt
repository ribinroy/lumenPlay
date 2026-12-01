package com.ribin.lumenplay.data

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.os.Process
import androidx.annotation.RequiresApi
import com.ribin.lumenplay.BuildConfig
import com.ribin.lumenplay.core.diag.CrashKind
import com.ribin.lumenplay.core.diag.CrashLogStore
import com.ribin.lumenplay.core.diag.CrashReport
import com.ribin.lumenplay.core.diag.CrashScrubber
import com.ribin.lumenplay.core.diag.ExitReasons
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import kotlin.system.exitProcess

/**
 * Crash / ANR safety net. [install] puts an uncaught-exception handler in front of the
 * default one: it writes a small scrubbed report (time, version, thread, stack — no tokens,
 * no query strings, no user data) to app-private files (last 10 kept) and then re-throws to
 * the previous handler, so the system still shows / records the crash. [recordExitReasons]
 * (next start, API 30+) adds ANRs and low-memory / system kills from ApplicationExitInfo.
 */
object CrashGuard {
    @Volatile private var store: CrashLogStore? = null

    fun store(ctx: Context): CrashLogStore =
        store ?: CrashLogStore(File(ctx.applicationContext.filesDir, "crashes")).also { store = it }

    private val version = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"

    fun install(ctx: Context) {
        val s = store(ctx)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            // never let logging get in the way of the real crash
            runCatching { s.write(CrashReport.fromThrowable(System.currentTimeMillis(), version, thread.name, e)) }
            if (previous != null) previous.uncaughtException(thread, e)
            else { Process.killProcess(Process.myPid()); exitProcess(10) }
        }
    }

    /** Off the main thread. Each exit is recorded once (newest timestamp seen is remembered). */
    fun recordExitReasons(ctx: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        runCatching {
            val app = ctx.applicationContext
            val prefs = app.getSharedPreferences("crash_guard", Context.MODE_PRIVATE)
            val seen = prefs.getLong(KEY_SEEN, 0L)
            val am = app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val exits = am.getHistoricalProcessExitReasons(app.packageName, 0, 16)
                .filter { it.timestamp > seen && it.processName == app.packageName }
            val s = store(app)
            exits.sortedBy { it.timestamp }.forEach { e -> report(e)?.let(s::write) }
            exits.maxOfOrNull { it.timestamp }?.let { prefs.edit().putLong(KEY_SEEN, it).apply() }
        }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun report(e: ApplicationExitInfo): CrashReport? {
        val kind = ExitReasons.kindOf(e.reason, e.status) ?: return null
        val details = buildString {
            append("Reason: ").append(kind.label).append(" (code ").append(e.reason).append(", status ").append(e.status).append(")\n")
            append("Importance: ").append(e.importance).append('\n')
            append("Memory: PSS ").append(e.pss / 1024).append(" MB · RSS ").append(e.rss / 1024).append(" MB\n")
            e.description?.let { append("System note: ").append(CrashScrubber.scrub(it)).append('\n') }
            if (e.reason == ExitReasons.REASON_ANR) {
                runCatching {
                    e.traceInputStream?.use { input ->
                        // the dump lists every thread; only the main thread matters (cap the read)
                        val text = String(input.readNBytesCompat(512 * 1024), Charsets.UTF_8)
                        append('\n').append(ExitReasons.mainThreadOf(text))
                    }
                }
            }
        }
        val summary = when (kind) {
            CrashKind.ANR -> "App not responding"
            else -> kind.label
        }
        return CrashReport(e.timestamp, kind, version, "main", summary, CrashReport.cap(details))
    }

    private fun InputStream.readNBytesCompat(max: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        while (out.size() < max) {
            val n = read(buf, 0, minOf(buf.size, max - out.size()))
            if (n <= 0) break
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private const val KEY_SEEN = "exit_seen_ts"
}
