package com.ribin.lumenplay.core.playback

import com.ribin.lumenplay.core.prefs.AudioSettings
import com.ribin.lumenplay.core.prefs.PlaybackSettings
import com.ribin.lumenplay.core.prefs.ResumeMode
import com.ribin.lumenplay.core.prefs.SkipMode
import com.ribin.lumenplay.core.prefs.SubtitleMode
import com.ribin.lumenplay.core.prefs.SubtitleSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackAndPolicyTest {
    private val rusDefault = AudioTrack("201", 0, "ac3", 6, "rus", isDefault = true)
    private val engSelected = AudioTrack("202", 1, "eac3", 6, "eng", isSelected = true)
    private val gerStereo = AudioTrack("203", 2, "aac", 2, "ger")
    private val ger51 = AudioTrack("204", 3, "ac3", 6, "ger")

    @Test fun audioPrefersServerSelectionWhenPlayingDefault() {
        assertEquals(engSelected, TrackPicker.audio(listOf(rusDefault, engSelected), AudioSettings(), "en"))
        assertEquals(rusDefault, TrackPicker.audio(listOf(rusDefault, gerStereo), AudioSettings(), "en"))
    }

    @Test fun audioFollowsLanguagesWhenDefaultIgnored() {
        val prefs = AudioSettings(playDefaultTrack = false, languages = listOf("ger"))
        // richest German track wins
        assertEquals(ger51, TrackPicker.audio(listOf(rusDefault, gerStereo, ger51), prefs, "en"))
        // no match → server pick
        assertEquals(engSelected, TrackPicker.audio(listOf(rusDefault, engSelected), AudioSettings(playDefaultTrack = false, languages = listOf("jpn")), "en"))
        // device language when the list is empty
        assertEquals(gerStereo, TrackPicker.audio(listOf(rusDefault, gerStereo), AudioSettings(playDefaultTrack = false), "de"))
    }

    private val engSrt = SubtitleTrack("1", 0, "srt", language = "eng")
    private val engSdh = SubtitleTrack("2", 1, "srt", language = "eng", isHearingImpaired = true)
    private val engForced = SubtitleTrack("3", 2, "srt", language = "eng", isForced = true)
    private val gerSrt = SubtitleTrack("4", 3, "srt", language = "ger", isDefault = true)
    private val subs = listOf(engSdh, engSrt, engForced, gerSrt)

    @Test fun smartSubtitlesOnlyForForeignAudio() {
        val smart = SubtitleSettings(mode = SubtitleMode.SMART, languages = listOf("eng"))
        assertEquals(engForced, TrackPicker.subtitle(subs, AudioTrack("a", 0, "aac", language = "eng"), smart, "en"))
        // foreign audio → full English (regular before SDH)
        assertEquals(engSrt, TrackPicker.subtitle(subs, AudioTrack("a", 0, "aac", language = "jpn"), smart, "en"))
        // unknown audio language → treated as understood
        assertNull(TrackPicker.subtitle(listOf(engSrt), AudioTrack("a", 0, "aac", language = null), smart, "en"))
    }

    @Test fun otherSubtitleModes() {
        val a = AudioTrack("a", 0, "aac", language = "eng")
        assertNull(TrackPicker.subtitle(subs, a, SubtitleSettings(mode = SubtitleMode.OFF), "en"))
        assertEquals(engForced, TrackPicker.subtitle(subs, a, SubtitleSettings(mode = SubtitleMode.FORCED_ONLY), "en"))
        assertEquals(gerSrt, TrackPicker.subtitle(subs, a, SubtitleSettings(mode = SubtitleMode.ALWAYS, languages = listOf("ger")), "en"))
        assertEquals(gerSrt, TrackPicker.subtitle(subs, a, SubtitleSettings(mode = SubtitleMode.DEFAULT), "en"))
        val selected = engSrt.copy(isSelected = true)
        assertEquals(selected, TrackPicker.subtitle(listOf(gerSrt, selected), a, SubtitleSettings(mode = SubtitleMode.DEFAULT), "en"))
    }

    @Test fun trackLabels() {
        assertEquals("English 5.1" to "E-AC3", TrackPicker.audioLabel(AudioTrack("1", 0, "eac3", 6, "eng")))
        assertEquals("English" to "SDH", TrackPicker.subtitleLabel(engSdh))
        // a language we don't know falls back to the server's name
        assertEquals("Български" to "SRT", TrackPicker.subtitleLabel(SubtitleTrack("x", 0, "srt", language = "bul", languageName = "български")))
    }

    @Test fun resumePolicy() {
        // explicit route position wins
        assertEquals(StartDecision.At(90_000L), ResumePolicy.start(90_000L, 500_000L, 3_600_000L, ResumeMode.START_OVER))
        assertEquals(StartDecision.At(0L), ResumePolicy.start(0L, 500_000L, 3_600_000L, ResumeMode.RESUME))
        // AUTO applies the preference
        assertEquals(StartDecision.At(500_000L), ResumePolicy.start(ResumePolicy.AUTO, 500_000L, 3_600_000L, ResumeMode.RESUME))
        assertEquals(StartDecision.At(0L), ResumePolicy.start(ResumePolicy.AUTO, 500_000L, 3_600_000L, ResumeMode.START_OVER))
        assertEquals(StartDecision.Ask(500_000L), ResumePolicy.start(ResumePolicy.AUTO, 500_000L, 3_600_000L, ResumeMode.ASK))
        // nearly finished / barely started → from the start, no prompt
        assertEquals(StartDecision.At(0L), ResumePolicy.start(ResumePolicy.AUTO, 3_590_000L, 3_600_000L, ResumeMode.ASK))
        assertEquals(StartDecision.At(0L), ResumePolicy.start(ResumePolicy.AUTO, 4_000L, 3_600_000L, ResumeMode.ASK))
        // an explicit position at the very end starts over instead of finishing instantly
        assertEquals(StartDecision.At(0L), ResumePolicy.start(3_599_000L, 0L, 3_600_000L, ResumeMode.ASK))
    }

    private val intro = Marker(MarkerKind.INTRO, 60_000, 120_000)
    private val credits = Marker(MarkerKind.CREDITS, 3_480_000, 3_598_304, final = true)

    @Test fun skipPlannerHonoursModes() {
        val p = PlaybackSettings()
        val prompt = SkipPlanner.active(listOf(intro, credits), 70_000, p, hasUpNext = false, durationMs = 3_598_304)!!
        assertEquals(intro, prompt.marker)
        assertFalse(prompt.auto)
        assertTrue(SkipPlanner.buttonVisible(prompt, 70_000))
        assertFalse(SkipPlanner.buttonVisible(prompt, 80_000))
        assertTrue(SkipPlanner.active(listOf(intro), 70_000, p.copy(skipIntro = SkipMode.AUTO), false, null)!!.auto)
        assertNull(SkipPlanner.active(listOf(intro), 70_000, p.copy(skipIntro = SkipMode.OFF), false, null))
        assertNull(SkipPlanner.active(listOf(intro), 130_000, p, false, null))
        assertEquals(120_000L, SkipPlanner.target(intro, 3_598_304))
    }

    @Test fun finalCreditsHandOverToUpNext() {
        val p = PlaybackSettings()
        assertNull(SkipPlanner.active(listOf(credits), 3_500_000, p, hasUpNext = true, durationMs = 3_598_304))
        assertEquals(credits, SkipPlanner.active(listOf(credits), 3_500_000, p, hasUpNext = false, durationMs = 3_598_304)!!.marker)
        assertEquals(credits, SkipPlanner.active(listOf(credits), 3_500_000, p.copy(autoPlayNext = false), hasUpNext = true, durationMs = 3_598_304)!!.marker)
    }

    @Test fun upNextTrigger() {
        assertEquals(3_480_000L, UpNextPolicy.triggerAt(3_598_304, listOf(credits), 10))
        // no credits marker → countdown + 20 s before the end (≥ 30 s)
        assertEquals(3_598_304L - 30_000L, UpNextPolicy.triggerAt(3_598_304, emptyList(), 10))
        assertEquals(3_598_304L - 50_000L, UpNextPolicy.triggerAt(3_598_304, emptyList(), 30))
        // never in the first half
        assertEquals(10_000L, UpNextPolicy.triggerAt(20_000, emptyList(), 10))
    }
}
