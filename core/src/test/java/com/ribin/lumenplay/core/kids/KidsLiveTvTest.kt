package com.ribin.lumenplay.core.kids

import com.ribin.lumenplay.core.jellyfin.JellyfinParser
import com.ribin.lumenplay.core.kv.InMemoryKeyValueStore
import com.ribin.lumenplay.core.library.CardStyle
import com.ribin.lumenplay.core.library.HomeRow
import com.ribin.lumenplay.core.library.HomeRowKeys
import com.ribin.lumenplay.core.library.HomeRowKind
import com.ribin.lumenplay.core.library.HomeRowsConfig
import com.ribin.lumenplay.core.library.HomeSnapshot
import com.ribin.lumenplay.core.library.MergedTitle
import com.ribin.lumenplay.core.library.RowSetting
import com.ribin.lumenplay.core.livetv.LiveChannel
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.security.Secrets
import com.ribin.lumenplay.core.store.KidsConfig
import com.ribin.lumenplay.core.store.KidsStore
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** No Live TV in Kids: the switch, and what could still carry a channel past it. The app's side: LiveTvKidsTest. */
class KidsLiveTvTest {
    private object Plain : Secrets {
        override fun isEncrypted(value: String) = true
        override fun encrypt(plain: String) = plain
        override fun decrypt(stored: String) = stored
    }
    private val server = Server(ServerKind.JELLYFIN, "j", "Jellyfin")
    private val channel = LiveChannel(server, "c1", "One", "1").toItem(0L)
    /** The laxest filter there is: unrated titles too. */
    private val lax = KidsGate(KidsFilter(KidsFilter.AGES.last(), showUnrated = true))

    @Test fun offUntilTheSetupIsReadAndWhileKidsIsWatching() = runTest {
        val kv = InMemoryKeyValueStore()
        KidsStore(kv, Plain).save(KidsConfig(KidsFilter(6), "rec"))
        fun there(m: KidsManager) = listOf(m.liveTv.value, m.music.value)
        val yes = listOf(true, true)
        val no = listOf(false, false)
        val m = KidsManager(KidsStore(kv, Plain))
        assertEquals("not read yet", no, there(m))
        m.load(); assertEquals(yes, there(m))
        m.setActive(true); assertEquals(no, there(m))
        val restarted = KidsManager(KidsStore(kv, Plain))
        restarted.load(); assertEquals("a restart in Kids", no, there(restarted))
        m.setActive(false); assertEquals(yes, there(m))
        m.setActive(true); m.remove(); assertEquals(yes, there(m))
    }

    @Test fun aChannelIsNeverAllowed() {
        assertFalse(lax.allows(channel))
        assertFalse("not even with a rating", lax.allows(channel.copy(contentRating = "G")))
    }

    @Test fun aSavedHomeLosesItsRow() {
        val row = HomeRow(HomeRowKeys.ON_NOW, HomeRowKind.ON_NOW, "On now", "Live TV", CardStyle.LANDSCAPE, listOf(MergedTitle(channel, listOf(channel))))
        assertTrue(lax.home(HomeSnapshot(listOf(row))).rows.isEmpty())
        assertTrue("nor as a skeleton", lax.home(HomeSnapshot(listOf(row)), setOf(row.key)).rows.isEmpty())
        val c = HomeRowsConfig(listOf(RowSetting(HomeRowKeys.ON_NOW, true), RowSetting(HomeRowKeys.MOVIES, true)))
        assertTrue(HomeRowKeys.ON_NOW in c.enabledKeys(emptyList()))
        assertFalse(HomeRowKeys.ON_NOW in c.without(HomeRowKeys.ON_NOW).enabledKeys(emptyList()))
    }

    /** A link to a channel or programme id opens Details / the film player: the server's own item has to be known as a channel. */
    @Test fun aChannelsOwnPageIsBlocked() {
        for (type in listOf("TvChannel", "LiveTvChannel", "Program", "LiveTvProgram")) {
            val i = JellyfinParser.itemDetails("""{"Id":"c1","Name":"One","Type":"$type"}""", server)!!
            assertEquals(MediaType.CHANNEL, i.type)
            assertFalse(lax.allows(i))
        }
    }
}
