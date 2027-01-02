package com.ribin.lumenplay.ui.music

import androidx.compose.ui.geometry.Offset
import com.ribin.lumenplay.core.music.MiniPlayerBack
import com.ribin.lumenplay.ui.nav.BACK_TO_MUSIC
import com.ribin.lumenplay.ui.nav.Routes
import com.ribin.lumenplay.ui.update.UpdateCardState
import org.junit.Assert.assertEquals
import org.junit.Test

/** Back on a tab's page with music and the update card: the card, the mini player, the page; each gives the focus back to where it was. */
class BackOrderTest {
    private val got = mutableListOf<String>()
    private val card = UpdateCardState().apply { shown = true; version = "0.6.2" }
    private val bar = BarState().apply { shown = true }
    private var inRow = false

    /** Who answers: a focused card has the keys first, as its preview handler does. */
    private fun back() {
        if (card.held) { card.leave(); card.shown = false; got += "card"; return }
        when (MiniPlayerBack.to(tab = true, bar.shown, bar.held, row = bar.rowHere, inRow = inRow)) {
            MiniPlayerBack.To.ROW -> { inRow = true; got += "row" }
            MiniPlayerBack.To.PLAYER -> { bar.take { got += "place on the page" }; got += "player" }
            else -> got += "page"
        }
    }

    @Test fun `a focused card closes first, then the mini player, then the page's own`() {
        card.offer("0.6.2", clear = true, sinceKeyMs = 5000, now = 100_000) { { got += "place on the page" } }
        back(); back(); back()
        assertEquals(listOf("place on the page", "card", "player", "page"), got)
    }

    @Test fun `the Music page's row stands in for the mini player, after a focused card too`() {
        bar.shown = false; bar.rowHere = true
        card.offer("0.6.2", clear = true, sinceKeyMs = 5000, now = 100_000) { { got += "place on the page" } }
        back(); back(); back()
        assertEquals(listOf("place on the page", "card", "row", "page"), got)
    }

    @Test fun `a card without the focus stays, and Up from the mini player isn't a way to it`() {
        back()
        bar.leave()
        assertEquals(listOf("player", "place on the page"), got)
        assertEquals(listOf(true, false, false), listOf(card.shown, card.held, bar.held))
    }

    @Test fun `Now playing opened from the mini player leaves the focus where it was on the page`() {
        bar.take { got += "place on the page" }
        bar.open { got += "Now playing, mini player " + if (bar.held) "focused" else "left" }
        bar.leave()
        assertEquals(listOf("place on the page", "Now playing, mini player left"), got)
    }

    @Test fun `a page made anew gives the focus to what had it, of two alike to the closer one`() {
        fun place(words: String, x: Float, y: Float) = BarState.Place(words, Offset(x, y))
        val all = listOf(place("Resume", 200f, 540f), place("Overture", 700f, 1400f), place("Overture", 740f, 860f), place("", 740f, 850f))
        assertEquals(2, nearest(all, place("Overture", 730f, 850f)))
        assertEquals(null, nearest(all, place("Deleted", 730f, 850f)))
        assertEquals(null, nearest(all, place("", 740f, 850f)))
    }

    @Test fun `in a folder, an album or on a title Back is the page's`() {
        for (r in listOf(Routes.MUSIC_FOLDER, Routes.MUSIC_ITEM, Routes.DETAILS)) assertEquals(MiniPlayerBack.To.PAGE, MiniPlayerBack.to(tab = r in BACK_TO_MUSIC, shown = true, held = false))
    }

    @Test fun `two quick Downs still lead back to the first place`() {
        bar.take { got += "place on the page" }
        bar.take { got += "the mini player itself" }
        bar.leave()
        assertEquals(listOf("place on the page"), got)
    }

    @Test fun `a card that appears takes the focus from the mini player too, and gives it back there`() {
        bar.take { got += "place on the page" }
        assertEquals(true, bar.keeps(card))
        card.offer("0.6.2", clear = true, sinceKeyMs = 5000, now = 100_000) { { got += "mini player" } }
        assertEquals(listOf(true, false), listOf(card.held, bar.keeps(card)))
        card.leave()
        assertEquals(true, bar.keeps(card))
        bar.leave()
        assertEquals(listOf("mini player", "place on the page"), got)
    }
}
