package com.ribin.lumenplay.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

/** What stands for a channel without a logo, or whose logo fails (web: channelInitials). */
class ChannelInitialsTest {
    @Test fun `a name's first two words, a card's label without its number`() {
        assertEquals("HO", channelInitials("Harbour One"))
        assertEquals("HO", channelInitials("5  Harbour One"))
        assertEquals("HO", channelInitials("harbour one two"))
        assertEquals("A", channelInitials("12.1  Arte"))
        assertEquals("", channelInitials(""))
    }
}
