package com.ribin.lumenplay.ui.nav

import com.ribin.lumenplay.core.link.DeepLinkRequest
import com.ribin.lumenplay.core.model.ServerKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeepLinkTargetTest {
    private val keys = setOf("PLEX:abc", "JELLYFIN:def")

    @Test fun playWithAPositionKeepsIt() = assertEquals(
        DeepLinkTarget.Player("PLEX:abc", "42", 90_000L),
        DeepLinkTarget.of(DeepLinkRequest(DeepLinkRequest.Action.PLAY, ServerKind.PLEX, "abc", "42", 90_000L), keys),
    )

    @Test fun playWithoutAPositionAsksTheResumePolicy() = assertEquals(
        DeepLinkTarget.Player("PLEX:abc", "42", Routes.POS_AUTO),
        DeepLinkTarget.of(DeepLinkRequest(DeepLinkRequest.Action.PLAY, ServerKind.PLEX, "abc", "42"), keys),
    )

    @Test fun detailsOpensDetails() = assertEquals(
        DeepLinkTarget.Details("JELLYFIN:def", "0123"),
        DeepLinkTarget.of(DeepLinkRequest(DeepLinkRequest.Action.DETAILS, ServerKind.JELLYFIN, "def", "0123"), keys),
    )

    @Test fun anUnconfiguredServerIsIgnored() {
        assertNull(DeepLinkTarget.of(DeepLinkRequest(DeepLinkRequest.Action.PLAY, ServerKind.PLEX, "other", "42"), keys))
        // same id, other kind: not the configured server
        assertNull(DeepLinkTarget.of(DeepLinkRequest(DeepLinkRequest.Action.DETAILS, ServerKind.JELLYFIN, "abc", "42"), keys))
        assertNull(DeepLinkTarget.of(DeepLinkRequest(DeepLinkRequest.Action.PLAY, ServerKind.PLEX, "abc", "42"), emptySet()))
    }

    @Test fun onlyAPlayLinkFromAnotherAppAsksFirst() {
        val play = DeepLinkRequest(DeepLinkRequest.Action.PLAY, ServerKind.PLEX, "abc", "42")
        val details = DeepLinkRequest(DeepLinkRequest.Action.DETAILS, ServerKind.PLEX, "abc", "42")
        assertTrue(DeepLinkTarget.needsConfirm(play, trustedCaller = false))
        assertFalse(DeepLinkTarget.needsConfirm(play, trustedCaller = true))
        assertFalse(DeepLinkTarget.needsConfirm(details, trustedCaller = false))
    }
}
