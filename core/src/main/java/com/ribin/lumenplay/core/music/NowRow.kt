package com.ribin.lumenplay.core.music

/**
 * TVs: when the Music page's "Now playing" row is there, what it says, and what it does to the rest.
 * Pure; the same rules as the web app's `music/nowRowRule.ts` (spec/cases/now-row.json).
 */
object NowRow {
    /** Also while paused: it mustn't go from under the finger on Pause. */
    fun shows(tv: Boolean, forYou: Boolean, song: Boolean): Boolean = tv && forYou && song

    /** At least half of it is in view: it stands in for the mini player. */
    fun onScreen(top: Int, height: Int, scroll: Int, view: Int): Boolean =
        (minOf(top + height, scroll + view) - maxOf(top, scroll)) * 2 >= height

    /** The mini player; [room]: no video, not Now playing itself. The same song isn't shown twice. */
    fun mini(song: Boolean, room: Boolean, row: Boolean): Boolean = song && room && !row

    /** The row comes or goes: the page scrolls along, so what is looked at stays where it is. [seen]: nobody looked while another page lay over it. */
    fun still(below: Boolean, scrolled: Boolean, seen: Boolean): Boolean = scrolled || below && seen

    /** How many songs the queue has, for [words]; [endless]: Songs and Shuffle all top it up, what is loaded says nothing. */
    fun count(loaded: Int, endless: Boolean): Int? = loaded.takeIf { !endless }

    /** Beside the heading. [count] null: a queue without an end. */
    fun words(at: Int, count: Int?, next: String): String =
        listOfNotNull("${at + 1} of $count".takeIf { count != null && count > 1 }, "Next: $next".takeIf { next.isNotEmpty() }).joinToString(" · ")

    /** The song's lyrics are asked for: once, and only for who sees the row. */
    fun asks(row: Boolean, asked: Boolean): Boolean = row && !asked

    /** The one line of the lyrics at [ms]; "" = none, and nothing is said about it. */
    fun line(l: Lyrics?, ms: Long): String = l?.lines?.getOrNull(l.lineAt(ms))?.let { it.text.ifEmpty { "♪" } }.orEmpty()
}
