package com.ribin.lumenplay.update

import com.ribin.lumenplay.core.update.PublishedRelease
import com.ribin.lumenplay.core.update.ReleaseAsset
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseAssetsTest {
    private fun asset(name: String, url: String = "https://github.com/r/releases/download/v1/$name") =
        ReleaseAsset(name, url, 100)

    private val versioned = asset("lumenplay-0.4.0.apk")
    private val fixed = asset("lumenplay.apk")
    private val ipk = asset("lumenplay-0.4.0-lg-webos.ipk")
    private val music = asset("lumenmusic-0.4.0.apk")
    private val musicFixed = asset("lumenmusic.apk")
    private fun pick(vararg a: ReleaseAsset) = ReleaseLine.LUMENPLAY.pick(a.toList())

    @Test fun prefersVersionedApkWhicheverComesFirst() {
        assertEquals(versioned, pick(fixed, versioned, ipk))
        assertEquals(versioned, pick(ipk, versioned, fixed))
    }

    @Test fun fallsBackToFixedName() = assertEquals(fixed, pick(ipk, fixed))

    @Test fun oldReleaseWithOnlyVersionedApk() = assertEquals(versioned, pick(versioned))

    @Test fun noApk() = assertNull(pick(ipk))

    @Test fun ignoresNonHttps() =
        assertEquals(fixed, pick(asset("lumenplay-0.4.0.apk", "http://x/a.apk"), fixed))

    // ---- two apps ----

    private fun orders(l: List<ReleaseAsset>): List<List<ReleaseAsset>> =
        if (l.size < 2) listOf(l) else l.flatMap { a -> orders(l - a).map { listOf(a) + it } }

    @Test fun eachAppTakesOnlyItsOwnWhateverTheOrder() {
        for (all in orders(listOf(versioned, fixed, ipk, music, musicFixed))) {
            assertEquals(versioned, ReleaseLine.LUMENPLAY.pick(all))
            assertEquals(music, ReleaseLine.MUSIC.pick(all))
        }
        assertNull(pick(music, musicFixed))
        assertNull(ReleaseLine.MUSIC.pick(listOf(versioned, fixed, ipk)))
    }

    @Test fun theMusicAppTakesItsHighestVersion() {
        fun r(v: String, vararg a: ReleaseAsset) = PublishedRelease(v, a.toList())
        val ten = asset("lumenmusic-0.10.0.apk")
        val got = ReleaseLine.MUSIC.newest(listOf(r("0.9.0", music), r("0.10.0", ten), r("0.11.0")))
        assertEquals("0.10.0" to ten, got?.let { it.first.version to it.second })
        assertNull(ReleaseLine.MUSIC.newest(emptyList()))
    }

    // ---- the versions already installed ----

    /** LumenPlay 0.3.12 to 0.6.2, word for word. (Before that: simply the first .apk.) */
    private fun pickUpTo062(assets: List<ReleaseAsset>, scheme: String = "https"): ReleaseAsset? {
        val apks = assets.filter { it.name.endsWith(".apk", ignoreCase = true) && it.url.startsWith("$scheme://") }
        return apks.firstOrNull { !it.name.equals("lumenplay.apk", ignoreCase = true) } ?: apks.firstOrNull()
    }

    /** Why the music app can't be a second APK in LumenPlay's release: it would depend on GitHub's order. */
    @Test fun installedVersionsWouldTakeTheWrongFileFromASharedRelease() {
        assertEquals(music, pickUpTo062(listOf(music, versioned, fixed)))
        assertEquals(musicFixed, pickUpTo062(listOf(musicFixed, versioned, fixed)))
    }

    private val workflow: String by lazy {
        generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, ".github/workflows/release.yml") }.first { it.isFile }.readText()
    }
    /** A job of release.yml, comments left out. */
    private fun job(name: String) = workflow.substringAfter("\n  $name:\n").lines().takeWhile { it.isBlank() || it.startsWith("   ") || it.trimStart().startsWith("#") }
        .filterNot { it.trimStart().startsWith("#") }.joinToString("\n")

    /** So LumenPlay's release, the latest one, has LumenPlay's files only: whatever reads it finds the right APK. */
    @Test fun lumenPlaysReleaseHasNoOtherApk() {
        val files = job("publish").substringAfter("files: |\n").lines().takeWhile { it.startsWith("            ") }.map { it.trim() }
        assertEquals(listOf("lumenplay-\${{ needs.version.outputs.version_name }}.apk", "lumenplay.apk", "lumenplay-\${{ needs.version.outputs.version_name }}-lg-webos.ipk"), files)
        val real = files.map { asset(it.replace(Regex("""\$\{\{.*?\}\}"""), "0.7.0")) }
        for (all in orders(real)) assertEquals("lumenplay-0.7.0.apk", pickUpTo062(all)?.name)
        assertFalse("no job adds another to it", "gh release upload" in workflow)
        assertFalse("nor does LumenMusic's APK get there", "lumenmusic" in job("publish") || "music" in job("publish").substringAfter("needs: ").substringBefore("\n"))
    }

    @Test fun theMusicAppsReleaseIsItsOwnAndNeverTheLatest() {
        val job = job("publish-music")
        assertTrue(job, "echo \"tag=${ReleaseLine.MUSIC.tag}\${VERSION_NAME}\"" in job)
        assertTrue(job, "echo \"apk=${ReleaseLine.MUSIC.file}-\${VERSION_NAME}.apk\"" in job)
        assertTrue(job, "make_latest: false" in job)
        assertEquals(listOf("\${{ steps.names.outputs.apk }}"), job.substringAfter("files: |\n").lines().takeWhile { it.startsWith("            ") }.map { it.trim() })
        assertEquals("lumenmusic-0.7.0.apk", ReleaseLine.MUSIC.pick(listOf(asset("lumenmusic-0.7.0.apk")))?.name)
        // were it the latest after all: its "version" isn't above anything, so nothing is offered
        assertFalse(isNewerVersion("lumenmusic-v0.7.0", "0.6.2"))
        assertFalse(isNewerVersion("lumenmusic-v99.0.0", "0.3.0"))
    }

    /** A release is named by the pushed tag, or by publish-music's output: nothing in the workflow spells LumenMusic's out again. */
    @Test fun everyReleaseIsNamedInOnePlace() {
        val lines = workflow.lines().filterNot { it.trimStart().startsWith("#") }
        val published = lines.filter { "tag_name:" in it }.map { it.substringAfter("tag_name:").trim() }
        assertEquals(listOf("\${{ github.ref_name }}", "\${{ steps.names.outputs.tag }}"), published)
        val asked = Regex("""gh release \w+ (\S+)""").findAll(lines.joinToString("\n")).map { it.groupValues[1].trim('"') }.toList()
        assertEquals(listOf("\$GITHUB_REF_NAME", "\$MUSIC_TAG"), asked)
        assertTrue("tag: \${{ steps.names.outputs.tag }}" in job("publish-music"))
        assertTrue("MUSIC_TAG: \${{ needs.publish-music.outputs.tag }}" in job("provenance"))
        assertEquals("the tag is spelled once", 1, lines.count { ReleaseLine.MUSIC.tag in it })
    }
}
