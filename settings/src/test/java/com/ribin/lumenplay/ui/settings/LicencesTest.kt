package com.ribin.lumenplay.ui.settings

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Settings → About → Open-source licences lists what the APK ships, with the full texts. */
class LicencesTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "gradle/libs.versions.toml").exists() }

    /** Test-only / build-only libraries: not in the APK. */
    private val notShipped = setOf("junit", "okhttp-mockwebserver", "kotlinx-coroutines-test")

    @Test
    fun everyShippedLibraryInTheCatalogueIsListed() {
        val toml = File(root, "gradle/libs.versions.toml").readText()
        val section = toml.substringAfter("[libraries]").substringBefore("[plugins]")
        val libs = Regex("""^([\w-]+)\s*=\s*\{\s*module\s*=\s*"([^":]+):[^"]+"""", RegexOption.MULTILINE)
            .findAll(section).map { it.groupValues[1] to it.groupValues[2] }.toList()
        assertTrue("parsed the catalogue", libs.size > 20)
        // what only the build tools use (the root build file raises their versions)
        val buildTools = Regex(""""([\w-]+)"""").findAll(toml.substringAfter("\nbuild-tools = [").substringBefore("]")).map { it.groupValues[1] }.toSet()
        assertTrue("$buildTools", buildTools.isNotEmpty() && buildTools.all { it.startsWith("build-") })
        for ((alias, group) in libs) {
            if (alias in notShipped || alias in buildTools) continue
            val covered = Licences.COMPONENTS.any { c -> c.groups.any { group == it || group.startsWith("$it.") } }
            assertTrue("$alias ($group) is shipped but not in Licences.COMPONENTS", covered)
        }
    }

    @Test
    fun everyLicenceTextShipsAsAnAsset() {
        for (t in Licences.TEXTS) {
            val f = File(root, "app/src/main/assets/${t.asset}")
            assertTrue("${t.asset} is missing", f.isFile)
            val paras = Licences.paragraphs(f.readText())
            // Google's terms are not ours to copy: the notice names them and where they are
            if (t == Licences.Text.GOOGLE_SDK) assertTrue(paras.joinToString(" ").contains("https://developers.google.com/terms"))
            else assertTrue("${t.asset} looks empty", paras.size > 5)
        }
        assertEquals(setOf(Licences.Text.APACHE_2, Licences.Text.OFL, Licences.Text.GOOGLE_SDK), Licences.TEXTS.toSet())
    }

    @Test
    fun manropeOflIsTheFontsOwn() {
        val ofl = File(root, "app/src/main/assets/licenses/OFL-Manrope.txt").readText()
        assertTrue(ofl.startsWith("Copyright 2018 The Manrope Project Authors"))
        assertTrue(ofl.contains("SIL OPEN FONT LICENSE Version 1.1"))
    }

    @Test
    fun paragraphsFoldHardWraps() {
        assertEquals(listOf("a b", "c"), Licences.paragraphs("a\n  b\n\n\nc\n"))
    }
}
