package com.ribin.lumenplay.core.live

import com.ribin.lumenplay.core.Fixtures
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.model.PlexSession
import com.ribin.lumenplay.core.plex.PlexAuth
import com.ribin.lumenplay.core.plex.PlexClient
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Optional READ-ONLY smoke test that TOUCHES A REAL PLEX SERVER. Not part of any `:core:test*`
 * run: this source folder is only compiled with `-PlivePlex=true`, and only the explicit
 * `:core:liveSmokeTest` task runs it. Credentials come from env vars, never from source:
 *   LUMENPLAY_PLEX_URL=http://<lan-ip>:32400 LUMENPLAY_PLEX_TOKEN=<token> \
 *     ./gradlew :core:liveSmokeTest -PlivePlex=true
 * Only GETs are issued (identity, sections, a 5-item page, onDeck, one metadata, server account, plex.tv user).
 */
class PlexLiveSmokeTest {
    @Test fun browseReadOnly() = runBlocking {
        val url = System.getenv("LUMENPLAY_PLEX_URL")
        val token = System.getenv("LUMENPLAY_PLEX_TOKEN")
        assumeTrue("live Plex env not set", !url.isNullOrBlank() && !token.isNullOrBlank())
        val client = PlexClient(Fixtures.IDENTITY)
        val server = client.identify(url!!, token!!).getOrThrow()
        check(server.kind == ServerKind.PLEX && server.id.isNotBlank())
        val session = PlexSession(server, url, token)
        val libs = client.libraries(session).getOrThrow()
        println("LIVE sections: ${libs.map { "${it.title}(${it.kind})" }}")
        val lib = libs.first { it.kind.name in setOf("MOVIES", "SHOWS") }
        val page = client.libraryItems(session, lib.id, 0, 5).getOrThrow()
        println("LIVE ${lib.title}: total=${page.total}, first=${page.items.map { "${it.title} ${it.year} ${it.ids}" }}")
        check(page.items.isNotEmpty() && page.total >= page.items.size)
        val deck = client.onDeck(session).getOrThrow()
        println("LIVE onDeck: ${deck.map { "${it.seriesTitle ?: it.title} ${it.type} ${(it.progress * 100).toInt()}%" }}")
        val detail = client.item(session, page.items.first().id).getOrThrow()
        println("LIVE metadata: ${detail.title} ids=${detail.ids} overview=${detail.overview?.take(40)}")
        println("LIVE server account: ${client.account(session).getOrNull()}")
        val user = PlexAuth(Fixtures.IDENTITY).account(token).getOrThrow()
        println("LIVE plex.tv user: name=${user.name} hasAvatar=${user.avatarUrl != null}")
    }
}
