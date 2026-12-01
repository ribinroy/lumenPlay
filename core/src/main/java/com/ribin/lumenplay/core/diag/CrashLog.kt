package com.ribin.lumenplay.core.diag

import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.io.PrintWriter
import java.io.StringWriter

/** What ended the app. [CRASH] comes from our handler; the rest from ApplicationExitInfo. */
enum class CrashKind(val id: String, val label: String) {
    CRASH("crash", "Crash"),
    ANR("anr", "Not responding (ANR)"),
    LOW_MEMORY("lowmem", "Closed for low memory"),
    NATIVE("native", "Native crash"),
    KILLED("killed", "Stopped by the system"),
    OTHER("other", "App exit"),
}

/**
 * One local crash / exit record. Holds only what helps debugging — time, version, thread,
 * scrubbed stack — never tokens, URLs with query strings or user data (see [CrashScrubber]).
 */
data class CrashReport(
    val timeMs: Long,
    val kind: CrashKind,
    val version: String,
    val thread: String,
    /** One-line summary ("IllegalStateException: …"), scrubbed. */
    val summary: String,
    /** Scrubbed trace / details. */
    val details: String,
) {
    fun encode(): String = buildString {
        append("time: ").append(timeMs).append('\n')
        append("kind: ").append(kind.id).append('\n')
        append("version: ").append(oneLine(version)).append('\n')
        append("thread: ").append(oneLine(thread)).append('\n')
        append("summary: ").append(oneLine(summary)).append('\n')
        append('\n')
        append(details)
    }

    companion object {
        private fun oneLine(s: String) = s.replace('\n', ' ').replace('\r', ' ')

        fun decode(text: String): CrashReport? = runCatching {
            val head = text.substringBefore("\n\n")
            val body = text.substringAfter("\n\n", "")
            val fields = head.lines().associate { it.substringBefore(": ") to it.substringAfter(": ", "") }
            CrashReport(
                timeMs = fields.getValue("time").toLong(),
                kind = CrashKind.entries.firstOrNull { it.id == fields["kind"] } ?: CrashKind.OTHER,
                version = fields["version"].orEmpty(),
                thread = fields["thread"].orEmpty(),
                summary = fields["summary"].orEmpty(),
                details = body,
            )
        }.getOrNull()

        /** From an uncaught throwable: scrubbed and capped. */
        fun fromThrowable(timeMs: Long, version: String, thread: String, e: Throwable): CrashReport {
            val sw = StringWriter()
            runCatching { e.printStackTrace(PrintWriter(sw)) }
            val trace = CrashScrubber.scrub(sw.toString())
            val summary = CrashScrubber.scrub("${e.javaClass.simpleName}: ${e.message.orEmpty()}").trimEnd(' ', ':')
            return CrashReport(timeMs, CrashKind.CRASH, version, thread, summary.take(300), cap(trace))
        }

        const val MAX_DETAILS = 16_000

        fun cap(s: String): String = if (s.length <= MAX_DETAILS) s else s.take(MAX_DETAILS) + "\n… (truncated)"
    }
}

/**
 * Removes anything sensitive from crash text: query strings and user-info from URLs, token
 * headers / parameters, e-mail addresses and long token-like strings (Plex / Jellyfin tokens
 * are 20+ chars mixing letters and digits; class and method names never contain digits runs
 * like that, and they are kept).
 */
object CrashScrubber {
    private val URL = Regex("""\b([a-zA-Z][a-zA-Z0-9+.-]*://)([^\s/@?#]*@)?([^\s?#"'<>]*)([?#][^\s"'<>]*)?""")
    private val SECRET_PAIR = Regex(
        """(?i)\b(x-plex-token|x-emby-token|x-mediabrowser-token|api_key|apikey|access_token|token|password|pin)(["']?\s*[:=]\s*["']?)[^\s,;&"'}]+""",
    )
    /** Authorization headers carry several fields (MediaBrowser Client=…, Token=…): drop the rest of the line. */
    private val AUTH_LINE = Regex("""(?i)\b(authorization)(["']?\s*[:=]\s*)[^\n]*""")
    private val EMAIL = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""")
    private val TOKENISH = Regex("""\b(?=[A-Za-z0-9_-]*[0-9])(?=[A-Za-z0-9_-]*[A-Za-z])[A-Za-z0-9_-]{20,}\b""")

    fun scrub(text: String): String {
        var s = URL.replace(text) { m -> m.groupValues[1] + m.groupValues[3] + if (m.groupValues[4].isNotEmpty()) "?…" else "" }
        s = AUTH_LINE.replace(s) { m -> m.groupValues[1] + m.groupValues[2] + "…" }
        s = SECRET_PAIR.replace(s) { m -> m.groupValues[1] + m.groupValues[2] + "…" }
        s = EMAIL.replace(s, "…@…")
        s = TOKENISH.replace(s, "…")
        return s
    }
}

/**
 * The on-device crash log: one small text file per report in [dir], newest kept, at most
 * [max] files (older ones rotate out). Pure java.io so it is JVM-testable.
 */
class CrashLogStore(private val dir: File, private val max: Int = 10) {

    @Synchronized
    fun write(report: CrashReport): File? = runCatching {
        dir.mkdirs()
        var f = File(dir, "${PREFIX}${report.timeMs}-${report.kind.id}$SUFFIX")
        var n = 1
        while (f.exists()) f = File(dir, "${PREFIX}${report.timeMs}-${report.kind.id}-${n++}$SUFFIX")
        f.writeText(report.encode())
        prune()
        f
    }.getOrNull()

    /** Newest first. */
    fun list(): List<Pair<String, CrashReport>> =
        files().mapNotNull { f -> runCatching { CrashReport.decode(f.readText()) }.getOrNull()?.let { f.name to it } }

    fun read(name: String): CrashReport? {
        if (!name.startsWith(PREFIX) || !name.endsWith(SUFFIX) || '/' in name) return null
        return runCatching { CrashReport.decode(File(dir, name).readText()) }.getOrNull()
    }

    @Synchronized
    fun clear() { files().forEach { it.delete() } }

    val count: Int get() = files().size

    private fun files(): List<File> =
        dir.listFiles { f -> f.isFile && f.name.startsWith(PREFIX) && f.name.endsWith(SUFFIX) }.orEmpty()
            .sortedWith(compareByDescending<File> { timeOf(it.name) }.thenByDescending { it.name })

    private fun prune() { files().drop(max).forEach { it.delete() } }

    private fun timeOf(name: String): Long = name.removePrefix(PREFIX).substringBefore('-').substringBefore('.').toLongOrNull() ?: 0L

    companion object {
        const val PREFIX = "crash-"
        const val SUFFIX = ".txt"

        fun formatTime(ms: Long, tz: TimeZone = TimeZone.getDefault()): String =
            SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply { timeZone = tz }.format(Date(ms))
    }
}

/**
 * ApplicationExitInfo (API 30) → [CrashKind]. Reason codes are copied from the platform
 * constants so this stays Android-free. Java crashes ([REASON_CRASH]) are skipped: our own
 * handler already logged them with a full trace.
 */
object ExitReasons {
    const val REASON_SIGNALED = 2
    const val REASON_LOW_MEMORY = 3
    const val REASON_CRASH = 4
    const val REASON_CRASH_NATIVE = 5
    const val REASON_ANR = 6
    const val REASON_INITIALIZATION_FAILURE = 7
    const val REASON_EXCESSIVE_RESOURCE_USAGE = 9

    /** SIGKILL: on Android 11 the low-memory killer often reports as a plain signal 9. */
    private const val SIGKILL = 9

    fun kindOf(reason: Int, status: Int): CrashKind? = when (reason) {
        REASON_ANR -> CrashKind.ANR
        REASON_LOW_MEMORY -> CrashKind.LOW_MEMORY
        REASON_CRASH_NATIVE -> CrashKind.NATIVE
        REASON_SIGNALED -> if (status == SIGKILL) CrashKind.KILLED else null
        REASON_EXCESSIVE_RESOURCE_USAGE, REASON_INITIALIZATION_FAILURE -> CrashKind.OTHER
        else -> null
    }

    /**
     * The main thread's stack from an ANR trace dump (the full dump is hundreds of KB: every
     * thread of the process). Falls back to the head of the dump; scrubbed and capped.
     */
    fun mainThreadOf(anrTrace: String, maxChars: Int = 8_000): String {
        val start = anrTrace.indexOf("\"main\"")
        val block = if (start < 0) anrTrace else {
            val end = anrTrace.indexOf("\n\n", start).let { if (it < 0) anrTrace.length else it }
            anrTrace.substring(start, end)
        }
        val s = CrashScrubber.scrub(block.trim())
        return if (s.length <= maxChars) s else s.take(maxChars) + "\n… (truncated)"
    }
}
