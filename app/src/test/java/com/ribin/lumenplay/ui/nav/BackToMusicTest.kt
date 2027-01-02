package com.ribin.lumenplay.ui.nav

import com.ribin.lumenplay.core.music.MiniPlayerBack
import org.junit.Assert.assertEquals
import org.junit.Test

/** Which pages are the menu's own, where Back goes to the mini player first (the order: BackOrderTest in :music). */
class BackToMusicTest {
    @Test fun `in a folder, an album or on a title Back is the page's`() {
        for (r in listOf(Routes.MUSIC_FOLDER, Routes.MUSIC_ITEM, Routes.DETAILS)) assertEquals(MiniPlayerBack.To.PAGE, MiniPlayerBack.to(tab = r in BACK_TO_MUSIC, shown = true, held = false))
    }
}
