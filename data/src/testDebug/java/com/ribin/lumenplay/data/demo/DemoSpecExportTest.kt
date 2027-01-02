package com.ribin.lumenplay.data.demo

import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.ServerKind
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

/**
 * The demo library shared with the web app: `spec/demo.json` holds the key facts of Android's
 * demo ([DemoCatalog], [DemoSource]: the reference) — the servers, every title per server in
 * catalogue order (ids, provider ids, year, runtime, seasons, logo, days since added), Continue
 * Watching (resume points, hours since played), Up Next and the favorites in the order the
 * server lists them. The web app's vitest (`tv/web/test/demoParity.test.ts`) checks
 * `tv/web/src/demo.ts` against it, so both demos draw the same Home.
 *
 * Fails when the checked-in file differs from what the code produces. Regenerate with
 * `UPDATE_DEMO_SPEC=1 ./gradlew :app:testDebugUnitTest --tests '*DemoSpecExportTest*'`
 * (or `-Dupdate.demo.spec=true` on the test JVM), commit the file, then fix the web demo.
 */
class DemoSpecExportTest {

    @Test fun checkedInSpecMatchesTheDemo() {
        val file = File(repoRoot(), "spec/demo.json")
        val expected = render()
        val update = System.getenv("UPDATE_DEMO_SPEC") == "1" || System.getProperty("update.demo.spec") == "true"
        if (update) {
            file.writeText(expected)
            return
        }
        if (!file.exists()) fail("spec/demo.json is missing — run with UPDATE_DEMO_SPEC=1 and commit it")
        assertEquals(
            "spec/demo.json is out of date — run with UPDATE_DEMO_SPEC=1, commit it and update the web demo (tv/web/src/demo.ts)",
            expected, file.readText(),
        )
    }

    private fun repoRoot(): File {
        var d: File? = File("").absoluteFile
        while (d != null && !File(d, "settings.gradle.kts").exists()) d = d.parentFile
        return d ?: error("repo root not found")
    }

    companion object {
        private const val DAY = 86_400_000L
        private const val HOUR = 3_600_000L

        private fun q(s: String?): String = if (s == null) "null" else "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
        private fun list(l: List<String>) = l.joinToString(", ", "[", "]")

        private fun title(i: MediaItem, seasons: List<Int>?): String = buildString {
            append("{\"id\": ").append(q(i.id)).append(", \"title\": ").append(q(i.title))
            append(", \"year\": ").append(i.year)
            if (seasons == null) append(", \"minutes\": ").append((i.durationMs ?: 0L) / 60_000L)
            else append(", \"seasons\": ").append(list(seasons.map { it.toString() }))
            append(", \"imdb\": ").append(q(i.ids.imdb)).append(", \"tmdb\": ").append(q(i.ids.tmdb))
            append(", \"genres\": ").append(list(i.genres.map(::q))).append(", \"cert\": ").append(q(i.contentRating))
            append(", \"logo\": ").append(i.logo != null)
            append(", \"addedDaysAgo\": ").append((DemoCatalog.now - (i.addedAtMs ?: 0L)) / DAY).append("}")
        }

        private fun watching(i: MediaItem): String = buildString {
            append("{\"id\": ").append(q(i.id)).append(", \"title\": ").append(q(i.seriesTitle ?: i.title))
            if (i.seasonNumber != null) append(", \"season\": ").append(i.seasonNumber).append(", \"episode\": ").append(i.episodeNumber)
            append(", \"resumeMs\": ").append(i.resumePositionMs ?: 0L)
            i.lastPlayedAtMs?.let { append(", \"hoursAgo\": ").append((DemoCatalog.now - it) / HOUR) }
            append("}")
        }

        fun render(): String = buildString {
            append("{\n  \"generatedBy\": \"data/src/testDebug/java/com/ribin/lumenplay/data/demo/DemoSpecExportTest.kt\",\n")
            append("  \"servers\": [\n")
            val kinds = listOf(ServerKind.PLEX, ServerKind.JELLYFIN)
            append(kinds.joinToString(",\n") { k ->
                val s = if (k == ServerKind.PLEX) DemoCatalog.plexServer else DemoCatalog.jellyfinServer
                val d = DemoCatalog.data.getValue(k)
                val config = DemoCatalog.servers.configs.first { it.kind == k }
                val favorites = runBlocking { DemoSource(config.toSession(), favoritesOn = true) { 0L }.favourites().getOrThrow() }
                buildString {
                    append("    {\n      \"kind\": ").append(q(k.name.lowercase())).append(", \"id\": ").append(q(s.id)).append(", \"name\": ").append(q(s.name)).append(",\n")
                    append("      \"movies\": [\n").append(d.movies.joinToString(",\n") { "        " + title(it, null) }).append("\n      ],\n")
                    append("      \"shows\": [\n").append(d.shows.joinToString(",\n") { sh ->
                        "        " + title(sh, d.seasons[sh.id].orEmpty().map { it.childCount ?: 0 })
                    }).append("\n      ],\n")
                    append("      \"continueWatching\": [\n").append(d.continueWatching.joinToString(",\n") { "        " + watching(it) }).append("\n      ],\n")
                    append("      \"upNext\": [\n").append(d.upNext.joinToString(",\n") { "        " + watching(it) }).append("\n      ],\n")
                    append("      \"favorites\": ").append(list(favorites.map { q(it.id) })).append("\n    }")
                }
            })
            append("\n  ],\n  \"requests\": {\n    \"titles\": [\n")
            append(DemoRequests.TITLES.joinToString(",\n") { t ->
                "      {\"slug\": ${q(t.slug)}, \"id\": ${q(t.ref.id)}, \"title\": ${q(t.name)}, \"year\": ${t.year}, \"genres\": ${list(t.genres.map(::q))}, " +
                    "\"overview\": ${q(t.overview)}, \"rating\": ${t.rating}, \"cert\": ${q(t.cert)}, \"minutes\": ${t.minutes}, \"seasons\": ${t.seasons}, \"available\": ${t.available}}"
            })
            append("\n    ],\n    \"made\": [\n")
            append(DemoRequests.REQUESTS.joinToString(",\n") { m ->
                "      {\"ref\": ${q(m.ref.id)}, \"id\": ${m.entry.id}, \"status\": ${m.entry.status}, \"is4k\": ${m.entry.is4k}, \"seasons\": ${m.entry.seasons}}"
            })
            append("\n    ]\n  }\n}\n")
        }
    }
}
