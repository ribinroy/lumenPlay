package com.ribin.lumenplay.core

import com.ribin.lumenplay.core.net.Http
import com.ribin.lumenplay.core.net.isPrivateHost
import okhttp3.Request
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

class CleartextGuardTest {
    @Test fun privateHosts() {
        listOf(
            "localhost", "127.0.0.1", "10.0.0.5", "172.16.0.1", "172.31.255.255", "192.168.0.135",
            "169.254.1.1", "nas", "plex.local", "server.lan", "box.home.arpa", "[::1]", "fd00::1", "fe80::1",
            "  192.168.1.1 ",
        ).forEach { assertTrue(it, isPrivateHost(it)) }
    }

    @Test fun publicHosts() {
        listOf(
            "", "8.8.8.8", "172.15.0.1", "172.32.0.1", "192.169.0.1", "example.com", "plex.tv",
            "1.2.3.4.plex.direct", "2001:4860::8888", "256.1.1.1", "local.example.com",
        ).forEach { assertFalse(it, isPrivateHost(it)) }
    }

    @Test fun blocksPublicCleartextBeforeConnecting() {
        val call = Http.client.newCall(Request.Builder().url("http://example.com/x").build())
        try {
            call.execute().close()
            fail("expected cleartext to a public host to be blocked")
        } catch (e: IOException) {
            assertTrue(e.message.orEmpty().contains("Blocked cleartext"))
        }
    }
}
