package com.ribin.lumenplay.core.platform

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * :core stays platform-neutral (ready for Kotlin Multiplatform): android.* / androidx.* may be
 * imported only in the [ALLOWED] package, which holds the Android implementations of :core's
 * interfaces (DataStore-backed KeyValueStore, Keystore Secrets, the stores' factory).
 */
class PlatformNeutralTest {
    @Test fun noAndroidImportsOutsideThePlatformPackage() {
        val root = File("src/main/java")
        assertTrue("run from the :core module dir (${File(".").absolutePath})", root.isDirectory)
        val offenders = root.walkTopDown().filter { it.isFile && it.extension == "kt" }
            .filterNot { it.invariantSeparatorsPath.contains(ALLOWED) }
            .flatMap { f ->
                f.readLines().withIndex()
                    .filter { (_, l) -> IMPORT.containsMatchIn(l) || (!l.isComment() && FQN.containsMatchIn(l.substringBefore("//"))) }
                    .map { (i, l) -> "${f.relativeTo(root).invariantSeparatorsPath}:${i + 1}: ${l.trim()}" }
            }.toList()
        assertTrue("android.* / androidx.* outside $ALLOWED:\n" + offenders.joinToString("\n"), offenders.isEmpty())
    }

    private fun String.isComment() = trimStart().let { it.startsWith("*") || it.startsWith("/*") || it.startsWith("//") }

    private companion object {
        const val ALLOWED = "com/ribin/lumenplay/core/platform/"
        val IMPORT = Regex("""^\s*import\s+androidx?\.""")
        /** A fully qualified use without an import (e.g. `android.util.Log.w(...)`), outside comments. */
        val FQN = Regex("""(?<![\w.*`"])androidx?\.[a-z]+\.[A-Za-z]""")
    }
}
