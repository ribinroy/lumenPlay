package com.ribin.lumenplay.ui.player

import com.ribin.lumenplay.core.player.NowPlaying
import com.ribin.lumenplay.core.player.UpNextController
import com.ribin.lumenplay.core.player.PlayerUi
import com.ribin.lumenplay.core.player.UpNextUi
import androidx.media3.common.Player
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.playback.Marker
import com.ribin.lumenplay.core.playback.MarkerKind
import com.ribin.lumenplay.core.playback.PlaybackItem
import com.ribin.lumenplay.core.playback.SleepOption
import com.ribin.lumenplay.core.prefs.AppSettings
import com.ribin.lumenplay.core.prefs.PlaybackSettings
import com.ribin.lumenplay.core.prefs.SkipMode
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Skip markers, Up Next and the sleep timer along the timeline, driven tick by tick (no player). */
class PlaybackTimelineTest {
    private class FakeHost(var duration: Long = DURATION) : PlaybackTimeline.Host {
        val seeks = mutableListOf<Long>()
        val notices = mutableListOf<String>()
        val prepared = mutableListOf<MediaItem>()
        var nextPlayed = 0
        var cancels = 0
        var expired = 0
        override val player: Player? = null
        override fun durationMs() = duration
        override fun seekTo(targetMs: Long) { seeks += targetMs }
        override fun notice(text: String) { notices += text }
        override fun playNext() { nextPlayed++ }
        override fun prepareNext(n: MediaItem) { prepared += n }
        override fun cancelPrepared() { cancels++ }
        override fun sleepExpire() { expired++ }
    }

    private val server = Server(ServerKind.JELLYFIN, "srv", "Home")
    private fun episode(id: String, n: Int) = MediaItem(server, id, MediaType.EPISODE, "Episode $n", seriesTitle = "Show", seasonNumber = 1, episodeNumber = n)

    private val intro = Marker(MarkerKind.INTRO, 10_000L, 40_000L)
    private val credits = Marker(MarkerKind.CREDITS, 1_300_000L, DURATION, final = true)

    private val ui = MutableStateFlow(PlayerUi())
    private val now = NowPlaying()
    private val upNext = UpNextController<MediaItem>()
    private val host = FakeHost()
    private var clock = 0L
    private val timeline = PlaybackTimeline(ui, now, upNext, host) { clock }

    private fun setUp(playback: PlaybackSettings = PlaybackSettings(), markers: List<Marker> = listOf(intro, credits)) {
        now.settings = AppSettings.DEFAULT.copy(playback = playback)
        now.item = PlaybackItem(episode("e1", 1), sources = emptyList(), markers = markers)
        ui.value = ui.value.copy(item = now.item!!.item)
    }

    private fun tick(pos: Long, dt: Long = 250L, playing: Boolean = true) {
        clock += dt
        timeline.tick(pos, dt, playing)
    }

    @Test fun `button mode shows the skip button for its window, then only the OSD keeps it`() {
        setUp()
        tick(5_000L)
        assertNull(ui.value.skip)
        tick(12_000L)
        assertEquals(intro, ui.value.skip)
        assertTrue(ui.value.skipInWindow)
        tick(intro.startMs + SKIP_WINDOW + 1)
        assertEquals(intro, ui.value.skip)
        assertFalse(ui.value.skipInWindow)
        tick(45_000L)
        assertNull(ui.value.skip)
        assertTrue(host.seeks.isEmpty())
    }

    @Test fun `auto-skip jumps once per marker, again after a new title`() {
        setUp(PlaybackSettings(skipIntro = SkipMode.AUTO))
        tick(12_000L)
        assertEquals(listOf(40_000L), host.seeks)
        assertEquals(listOf("Skipped intro"), host.notices)
        assertNull(ui.value.skip)
        // the user seeks back into the intro: not skipped a second time
        tick(15_000L)
        assertEquals(listOf(40_000L), host.seeks)
        timeline.newTitle()
        tick(12_000L)
        assertEquals(listOf(40_000L, 40_000L), host.seeks)
    }

    @Test fun `credits that run to the end are left to the Up Next card`() {
        setUp()
        upNext.reset(triggerAtMs = credits.startMs)
        upNext.next = episode("e2", 2)
        tick(credits.startMs + 1_000L)
        assertNull(ui.value.skip)
        assertEquals(episode("e2", 2), ui.value.upNext?.item)
    }

    @Test fun `Up Next shows, queues the next episode, counts down and plays it`() {
        setUp(PlaybackSettings(autoPlayCountdownSec = 1))
        val next = episode("e2", 2)
        upNext.reset(triggerAtMs = 1_300_000L)
        upNext.next = next
        tick(1_299_000L)
        assertNull(ui.value.upNext)
        assertTrue(host.prepared.isEmpty())
        assertEquals(1, host.cancels)

        tick(1_300_000L)
        assertEquals(UpNextUi(next, 1_000L, 1_000L, counting = true), ui.value.upNext)
        assertEquals(listOf(next), host.prepared)

        tick(1_300_250L)
        assertEquals(750L, ui.value.upNext?.remainingMs)
        tick(1_301_000L, dt = 750L)
        assertEquals(1, host.nextPlayed)
    }

    @Test fun `without auto-play the card stays up and nothing is queued`() {
        setUp(PlaybackSettings(autoPlayNext = false))
        upNext.reset(triggerAtMs = 1_000_000L)
        upNext.next = episode("e2", 2)
        tick(1_000_000L)
        tick(1_100_000L, dt = 100_000L)
        assertEquals(false, ui.value.upNext?.counting)
        assertTrue(host.prepared.isEmpty())
        assertEquals(0, host.nextPlayed)
    }

    @Test fun `sleeping at the end of the item hides Up Next and drops the queued episode`() {
        setUp()
        upNext.reset(triggerAtMs = 1_000_000L)
        upNext.next = episode("e2", 2)
        tick(1_000_000L)
        assertTrue(ui.value.upNext != null)
        val cancels = host.cancels
        timeline.setSleep(SleepOption.END_OF_ITEM, 1_000_000L)
        tick(1_000_250L)
        assertNull(ui.value.upNext)
        assertEquals(cancels + 1, host.cancels)
    }

    @Test fun `setting the sleep timer publishes it and says so (not for off)`() {
        setUp()
        timeline.setSleep(SleepOption.M30, 0L)
        assertEquals(SleepOption.M30, ui.value.sleep)
        assertEquals(30 * 60_000L, ui.value.sleepLeftMs)
        assertEquals(listOf("Sleep timer: 30 minutes"), host.notices)
        timeline.setSleep(SleepOption.END_OF_ITEM, 0L)
        assertEquals("Sleep timer: end of this episode", host.notices.last())
        timeline.setSleep(SleepOption.OFF, 0L)
        assertEquals(SleepOption.OFF, ui.value.sleep)
        assertEquals(2, host.notices.size)
    }

    private companion object {
        const val DURATION = 1_320_000L
        const val SKIP_WINDOW = 15_000L
    }
}
