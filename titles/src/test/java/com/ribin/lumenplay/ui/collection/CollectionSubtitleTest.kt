package com.ribin.lumenplay.ui.collection

import com.ribin.lumenplay.core.library.MergedTitle
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import org.junit.Assert.assertEquals
import org.junit.Test

class CollectionSubtitleTest {
    private val plex = Server(ServerKind.PLEX, "p", "Plex")
    private val jelly = Server(ServerKind.JELLYFIN, "j", "Jellyfin")
    private fun col(vararg s: Server): MergedTitle {
        val items = s.map { MediaItem(it, "c-${it.id}", MediaType.COLLECTION, "Saga") }
        return MergedTitle(items.first(), items)
    }
    private fun titles(n: Int) = List(n) { MergedTitle(MediaItem(plex, "m$it", MediaType.MOVIE, "M$it")) }

    @Test fun twoServersNameThem() {
        assertEquals("4 titles · Plex + Jellyfin", collectionSubtitle(CollectionUiState(col(plex, jelly), titles(4)), named = true))
    }

    @Test fun oneServerConnectedKeepsOnlyTheCount() {
        assertEquals("4 titles", collectionSubtitle(CollectionUiState(col(jelly), titles(4)), named = false))
        assertEquals("1 title", collectionSubtitle(CollectionUiState(col(jelly), titles(1)), named = false))
    }
}
