package com.ribin.lumenplay.core.store

import com.ribin.lumenplay.core.kv.InMemoryKeyValueStore
import com.ribin.lumenplay.core.model.ServerKind
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class RecentServersStoreTest {
    private val kv = InMemoryKeyValueStore()
    private val store = RecentServersStore(kv)

    @Test fun remembersNewestFirstAndForgets() = runTest {
        store.remember(RecentServer(ServerKind.JELLYFIN, "http://192.168.0.20:8096/", "Den", "a"))
        store.remember(RecentServer(ServerKind.EMBY, "http://192.168.0.30:8096", "Attic", "e"))
        store.remember(RecentServer(ServerKind.JELLYFIN, "http://192.168.0.20:8096", "Den", "a"))
        assertEquals(listOf("Den", "Attic"), store.list().map { it.name })
        assertEquals("http://192.168.0.20:8096", store.list().first().url)

        store.forget(ServerKind.JELLYFIN, "http://192.168.0.20:8096")
        assertEquals(listOf("Attic"), store.recents.first().map { it.name })
    }

    @Test fun keepsAtMostFive() = runTest {
        (1..7).forEach { store.remember(RecentServer(ServerKind.JELLYFIN, "http://10.0.0.$it:8096", "S$it", "$it")) }
        assertEquals(listOf("S7", "S6", "S5", "S4", "S3"), store.list().map { it.name })
    }

    @Test fun storesNoSecrets() = runTest {
        store.remember(RecentServer(ServerKind.JELLYFIN, "https://jf.example.com", "Cloud", "b"))
        val stored = kv.data.first().asMap().values.joinToString()
        assertEquals("""[{"kind":"jellyfin","url":"https://jf.example.com","name":"Cloud","id":"b"}]""", stored)
        assertFalse(stored.contains("token", ignoreCase = true))
    }
}
