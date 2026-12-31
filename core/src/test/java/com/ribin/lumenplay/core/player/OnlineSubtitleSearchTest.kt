package com.ribin.lumenplay.core.player

import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.playback.SubtitleTrack
import com.ribin.lumenplay.core.subtitles.OnlineSubtitle
import com.ribin.lumenplay.core.subtitles.SearchLanguages
import com.ribin.lumenplay.core.subtitles.SubtitleSearch
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The search sheet's state while its language changes (fakes only). */
class OnlineSubtitleSearchTest {
    private val movie = MediaItem(id = "1", server = Server(ServerKind.JELLYFIN, "s", "Den"), type = MediaType.MOVIE, title = "Movie")
    private val ui = MutableStateFlow(PlayerUi())
    private val asked = mutableListOf<List<String>>()
    private val answers = HashMap<String, CompletableDeferred<List<OnlineSubtitle>>>()

    private fun answer(lang: String) = answers.getOrPut(lang) { CompletableDeferred() }
    private fun hit(lang: String) = listOf(OnlineSubtitle("os-$lang", lang, lang, "Movie.$lang"))

    // a server that answers even when its search was cancelled: the worst case for a late answer
    private val search = OnlineSubtitleSearch(
        CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        { SubtitleSearch(ServerKind.JELLYFIN) { langs -> asked += langs; withContext(NonCancellable) { answer(langs.first()).await() } } },
        { _, r -> SubtitleTrack(id = "9", ordinal = -1, language = r.language, codec = "srt", external = true) },
        ui, { movie },
    )

    private fun languages(chosen: String?) = SearchLanguages.of(listOf("eng"), listOf("jpn"), emptyList(), "de", chosen)

    @Test fun `a new language replaces the running search and its late answer is dropped`() {
        search.open(movie, languages(null))
        assertEquals("English", ui.value.subSearch?.languages)
        search.open(movie, languages("spa"))
        assertEquals("Spanish", ui.value.subSearch?.languages)
        answer("eng").complete(hit("eng"))
        assertTrue(ui.value.subSearch!!.loading)
        answer("spa").complete(hit("spa"))
        assertEquals(listOf("os-spa"), ui.value.subSearch?.results?.map { it.id })
        assertEquals(listOf(listOf("eng"), listOf("spa")), asked)
    }

    @Test fun `nothing found names the chosen language and keeps the list`() {
        search.open(movie, languages("kor"))
        answer("kor").complete(emptyList())
        val s = ui.value.subSearch!!
        assertFalse(s.loading)
        assertEquals("Nothing found for this title in Korean.", s.error)
        assertEquals("kor", s.choice.at(s.choice.selectedRow))
        assertEquals("Preferred languages" to "English", s.choice.rows.first())
        assertNull(s.choice.at(0))
    }

    @Test fun `a subtitle in a language that is not preferred is handed over`() {
        search.open(movie, languages("kor"))
        answer("kor").complete(hit("kor"))
        var added: SubtitleTrack? = null
        search.download(movie, ui.value.subSearch!!.results.first()) { added = it }
        assertEquals("kor", added?.language)
    }

    @Test fun `closing drops a late answer`() {
        search.open(movie, languages(null))
        search.close()
        answer("eng").complete(hit("eng"))
        assertNull(ui.value.subSearch)
    }
}
