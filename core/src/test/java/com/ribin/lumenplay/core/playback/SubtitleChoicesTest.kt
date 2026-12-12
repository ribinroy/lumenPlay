package com.ribin.lumenplay.core.playback

import com.ribin.lumenplay.core.prefs.SubtitleMode
import com.ribin.lumenplay.core.prefs.SubtitleSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The subtitle picked for a title: the book (persisted JSON, per version, newest kept) and the
 * restore precedence (saved > Settings > none). spec/cases/tracks.json "initial" covers the
 * matching tiers on both platforms.
 */
class SubtitleChoicesTest {
    private fun sub(id: String, lang: String?, codec: String = "srt", title: String? = null, forced: Boolean = false, hi: Boolean = false, local: Boolean = false) =
        SubtitleTrack(id = id, ordinal = 0, codec = codec, language = lang, title = title, isForced = forced, isHearingImpaired = hi,
            localUri = if (local) "file:///x/$id.srt" else null, external = local, serverIndex = id.toIntOrNull())

    @Test fun choiceOfATrackAndOfOff() {
        val c = SubtitleChoice.of(sub("4", "en", codec = "SubRip", title = "Full", hi = true), at = 7)
        assertEquals(SubtitleChoice(id = "4", language = "eng", codec = "subrip", title = "Full", hearingImpaired = true, at = 7), c)
        assertTrue(SubtitleChoice.of(null).off)
    }

    @Test fun bookRoundTripsAndFindsPerVersion() {
        val book = SubtitleChoiceBook.EMPTY
            .with("jellyfin:s:1", "a", SubtitleChoice(id = "3", language = "eng", codec = "srt", title = "T", forced = true, hearingImpaired = true, at = 10))
            .with("jellyfin:s:1", "b", SubtitleChoice.OFF.copy(at = 20))
        val back = SubtitleChoiceBook.decode(book.encode())
        assertEquals(SavedSubtitle(SubtitleChoice(id = "3", language = "eng", codec = "srt", title = "T", forced = true, hearingImpaired = true, at = 10), true), back.find("jellyfin:s:1", "a"))
        assertEquals(SavedSubtitle(SubtitleChoice.OFF.copy(at = 20), true), back.find("jellyfin:s:1", "b"))
        // another version: the newest choice of the title, ids not trusted
        assertEquals(SavedSubtitle(SubtitleChoice.OFF.copy(at = 20), false), back.find("jellyfin:s:1", "c"))
        assertNull(back.find("jellyfin:s:10", "a"))
    }

    @Test fun bookKeepsTheMostRecent() {
        var b = SubtitleChoiceBook.EMPTY
        for (i in 0 until SubtitleChoiceBook.MAX + 5) b = b.with("k:$i", null, SubtitleChoice.OFF.copy(at = i.toLong()))
        assertEquals(SubtitleChoiceBook.MAX, b.size)
        assertNull(b.find("k:0", null))
        assertTrue(b.find("k:${SubtitleChoiceBook.MAX + 4}", null) != null)
    }

    @Test fun unreadableTextIsAnEmptyBook() {
        assertEquals(0, SubtitleChoiceBook.decode("{oops").size)
        assertEquals(0, SubtitleChoiceBook.decode(null).size)
    }

    private val smart = SubtitleSettings(mode = SubtitleMode.SMART, languages = listOf("eng"))
    private val jpn = AudioTrack("a", 0, "aac", language = "jpn")

    @Test fun savedBeatsSettingsAndOffIsAChoice() {
        val tracks = listOf(sub("2", "eng"), sub("3", "ger"))
        // Settings alone: foreign audio → English
        assertEquals("2", TrackPicker.initialSubtitle(tracks, jpn, smart, null, null)?.id)
        // saved German wins
        assertEquals("3", TrackPicker.initialSubtitle(tracks, jpn, smart, null, SavedSubtitle(SubtitleChoice.of(tracks[1]), true))?.id)
        // saved off wins
        assertNull(TrackPicker.initialSubtitle(tracks, jpn, smart, null, SavedSubtitle(SubtitleChoice.OFF, true)))
    }

    @Test fun aDownloadedFileComesBackById() {
        val local = sub("os:77", "eng", hi = true, local = true)
        val tracks = listOf(sub("2", "eng"), local)
        assertEquals("os:77", TrackPicker.initialSubtitle(tracks, jpn, smart, null, SavedSubtitle(SubtitleChoice.of(local), true))?.id)
    }

    @Test fun aServerSidecarIsFoundAfterItsIndexShifted() {
        val picked = sub("4", "fre", title = "Forum")
        val now = listOf(sub("2", "eng"), sub("4", "dut"), sub("5", "fre", title = "Forum"))
        assertEquals("5", TrackPicker.initialSubtitle(now, jpn, smart, null, SavedSubtitle(SubtitleChoice.of(picked), true))?.id)
    }
}
