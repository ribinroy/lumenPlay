package com.ribin.lumenplay.core.diag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.TimeZone

class CrashLogTest {
    @get:Rule val tmp = TemporaryFolder()

    private val token = "Ab12Cd34Ef56Gh78Ij90"

    @Test fun scrubsQueryStringsAndUserInfoFromUrls() {
        val s = CrashScrubber.scrub("failed GET http://user:pw@192.168.0.135:32400/library/metadata/1?X-Plex-Token=$token&a=b done")
        assertEquals("failed GET http://192.168.0.135:32400/library/metadata/1?… done", s)
    }

    @Test fun scrubsTokenHeadersParamsEmailsAndTokenLikeStrings() {
        val s = CrashScrubber.scrub(
            "X-Emby-Token: abcdef\nAuthorization: MediaBrowser Token=\"zzz\"\napi_key=secret1 mail me@example.com raw $token",
        )
        assertFalse(s.contains("abcdef"))
        assertFalse(s.contains("secret1"))
        assertFalse(s.contains("zzz"))
        assertFalse(s.contains("me@example.com"))
        assertFalse(s.contains(token))
        assertTrue(s.contains("X-Emby-Token: …"))
    }

    @Test fun keepsStackFramesReadable() {
        val frame = "\tat com.ribin.lumenplay.ui.search.SearchScreenKt\$SearchScreen\$1.invoke(SearchScreen.kt:226)\n" +
            "\tat androidx.compose.runtime.ComposerImpl.rememberLauncherForActivityResult(Composer.kt:1234)"
        assertEquals(frame, CrashScrubber.scrub(frame))
    }

    @Test fun throwableReportIsScrubbedAndRoundTrips() {
        val e = IllegalStateException("boom at https://plex.tv/api/v2/pins?code=XYZ1234&X-Plex-Token=$token")
        val r = CrashReport.fromThrowable(1_700_000_000_000L, "0.4.0 (400)", "main", e)
        assertFalse(r.summary.contains(token))
        assertFalse(r.details.contains(token))
        assertTrue(r.summary.startsWith("IllegalStateException: boom at https://plex.tv/api/v2/pins?…"))
        assertTrue(r.details.contains("CrashLogTest"))
        assertEquals(r, CrashReport.decode(r.encode()))
    }

    @Test fun decodeRejectsGarbage() {
        assertNull(CrashReport.decode("not a report"))
    }

    @Test fun storeKeepsTheNewestTen() {
        val store = CrashLogStore(tmp.newFolder("crashes"))
        for (i in 1..13) store.write(CrashReport(i * 1000L, CrashKind.CRASH, "v", "main", "E$i", "trace"))
        val list = store.list()
        assertEquals(10, list.size)
        assertEquals("E13", list.first().second.summary)
        assertEquals("E4", list.last().second.summary)
        assertEquals("E13", store.read(list.first().first)!!.summary)
        store.clear()
        assertEquals(0, store.count)
    }

    @Test fun sameMillisecondDoesNotOverwrite() {
        val store = CrashLogStore(tmp.newFolder("c2"))
        store.write(CrashReport(5L, CrashKind.ANR, "v", "main", "a", ""))
        store.write(CrashReport(5L, CrashKind.ANR, "v", "main", "b", ""))
        assertEquals(2, store.count)
    }

    @Test fun readRefusesPathsOutsideTheLog() {
        val store = CrashLogStore(tmp.newFolder("c3"))
        assertNull(store.read("../secrets.txt"))
        assertNull(store.read("crash-1/../../x.txt"))
    }

    @Test fun exitReasonMapping() {
        assertEquals(CrashKind.ANR, ExitReasons.kindOf(ExitReasons.REASON_ANR, 0))
        assertEquals(CrashKind.LOW_MEMORY, ExitReasons.kindOf(ExitReasons.REASON_LOW_MEMORY, 0))
        assertEquals(CrashKind.KILLED, ExitReasons.kindOf(ExitReasons.REASON_SIGNALED, 9))
        assertNull(ExitReasons.kindOf(ExitReasons.REASON_SIGNALED, 15))
        // Java crashes are already logged by the uncaught-exception handler
        assertNull(ExitReasons.kindOf(ExitReasons.REASON_CRASH, 0))
        assertNull(ExitReasons.kindOf(1, 0)) // REASON_EXIT_SELF
    }

    @Test fun anrTraceKeepsOnlyTheMainThread() {
        val dump = "----- pid 1 -----\nCmd line: com.ribin.lumenplay\n\n" +
            "\"main\" prio=5 tid=1 Blocked\n  at com.x.Y.z(Y.kt:1)\n  at android.os.Looper.loop(Looper.java:1)\n\n" +
            "\"OkHttp\" prio=5 tid=2 Native\n  at a.b.c(D.java:2)\n"
        val main = ExitReasons.mainThreadOf(dump)
        assertTrue(main.startsWith("\"main\""))
        assertTrue(main.contains("Looper.loop"))
        assertFalse(main.contains("OkHttp"))
    }

    @Test fun formatsTimeStably() {
        assertEquals("1970-01-01 00:00:01", CrashLogStore.formatTime(1000L, TimeZone.getTimeZone("UTC")))
    }
}
