import com.android.build.api.dsl.LibraryExtension
import com.android.build.api.variant.HasAndroidTestBuilder
import com.android.build.api.variant.HasHostTestsBuilder
import com.android.build.api.variant.HostTestBuilder
import com.android.build.api.variant.LibraryAndroidComponentsExtension
import java.util.Properties

buildscript {
    // The Android build tools with newer versions of some libraries they use (see build-tools in libs.versions.toml)
    dependencies.constraints { for (lib in libs.bundles.build.tools.get()) add("classpath", lib) }
}

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.compose) apply false
}

// ---------------------------------------------------------------------------
// Versioning (same scheme as LumenTV), for :app (the APK) and :data (BuildConfig)
// ---------------------------------------------------------------------------
// Version, in priority order: a Gradle property (-PVERSION_NAME / ORG_GRADLE_PROJECT_VERSION_NAME),
// an environment variable (CI derives both from the release tag), the latest release tag in git
// (vX.Y.Z → code MAJOR*10000 + MINOR*100 + PATCH, like CI; the TV web app reads the same tag), then
// /version.properties (no git). Nobody bumps a version file by hand.
val versionProps = Properties().apply {
    val f = file("version.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

/** The latest vX.Y.Z tag as (name, code), or null without git / a tag. */
val tagVersion: Pair<String, String>? = runCatching {
    providers.exec {
        commandLine("git", "describe", "--tags", "--abbrev=0", "--match", "v[0-9]*.[0-9]*.[0-9]*")
        workingDir = rootDir
        isIgnoreExitValue = true
    }.standardOutput.asText.get().trim()
}.getOrNull()?.let { Regex("""^v(\d+)\.(\d+)\.(\d+)$""").matchEntire(it) }?.let { m ->
    val (maj, min, pat) = m.destructured
    "$maj.$min.$pat" to (maj.toInt() * 10000 + min.toInt() * 100 + pat.toInt()).toString()
}

fun versionValue(key: String, fallback: String): String =
    (findProperty(key) as String?)               // -Pkey=... or ORG_GRADLE_PROJECT_key
        ?: System.getenv(key)                    // plain env var
        ?: tagVersion?.let { if (key == "VERSION_CODE") it.second else it.first } // the latest release tag
        ?: versionProps.getProperty(key)         // version.properties
        ?: fallback

extra["appVersionName"] = versionValue("VERSION_NAME", "0.1.0")
extra["appVersionCode"] = versionValue("VERSION_CODE", "100").toInt()

// ---------------------------------------------------------------------------
// What every library module has in common (each module's own file: its namespace and dependencies)
// ---------------------------------------------------------------------------
val musicApp = findProperty("MUSIC_APP") == "true" // LumenMusic: see app/build.gradle.kts

/** The same in both apps, whatever -PMUSIC_APP says. Every other library is a part of :app. */
val sameInBothApps = setOf(":core", ":player")

subprojects {
    // lint runs with libraries of its own: the same newer versions there
    configurations.configureEach {
        if (name == "androidLintTool") for (lib in libs.bundles.build.tools.get()) dependencyConstraints.add(project.dependencies.constraints.create(lib))
    }
    plugins.withId("org.jetbrains.kotlin.plugin.compose") { // :app and its parts
        dependencies.constraints {
            add("implementation", libs.androidx.collection)
            add("implementation", libs.androidx.savedstate.compose)
        }
    }
    plugins.withId("com.android.library") {
        val appPart = path !in sameInBothApps
        // as :app: LumenMusic's output goes to build/music, so the two builds never mix
        if (musicApp && appPart) layout.buildDirectory = layout.projectDirectory.dir("build/music")

        extensions.configure<LibraryExtension> {
            compileSdk = 37
            compileSdkMinor = 1 // 37.1: Compose 1.13 requires it
            defaultConfig { minSdk = 28 }
            compileOptions {
                sourceCompatibility = JavaVersion.VERSION_17
                targetCompatibility = JavaVersion.VERSION_17
            }
            lint {
                // CI runs lintDebug of every part of the app, each with the old findings it came with
                // (lint-baseline.xml, see app/build.gradle.kts). :core and :player are only looked through by
                // :app's lint, which reports :app's own findings: what it would find in their tests goes nowhere.
                if (!appPart) ignoreTestSources = true
                else if (file("lint-baseline.xml").exists()) baseline = file("lint-baseline.xml")
            }
        }
        extensions.configure<LibraryAndroidComponentsExtension> {
            // There are no instrumented tests: no empty androidTest variant for lint to look through.
            beforeVariants { (it as HasAndroidTestBuilder).enableAndroidTest = false }
            // LumenMusic: unit tests of the release build too, as in :app
            if (musicApp && appPart) beforeVariants(selector().withBuildType("release")) {
                (it as HasHostTestsBuilder).hostTests.getValue(HostTestBuilder.UNIT_TEST_TYPE).enable = true
            }
        }
        if (appPart) dependencies {
            "implementation"(platform(libs.compose.bom))
            // The libraries under everything, as :app lists them: so every module is compiled and tested against
            // the versions the APK has. Without them it would get older ones that other libraries ask for and
            // that gradle/verification-metadata.xml doesn't know.
            for (lib in listOf(
                libs.androidx.core.ktx, libs.androidx.activity.compose, libs.androidx.profileinstaller,
                libs.compose.ui, libs.compose.ui.graphics, libs.compose.foundation,
                libs.androidx.lifecycle.runtime.compose, libs.androidx.lifecycle.viewmodel.compose,
                libs.coil.compose, libs.androidx.navigation.compose, libs.androidx.palette.ktx, libs.kotlinx.coroutines.android,
            )) "implementation"(lib)
            "testImplementation"(libs.junit)
            "testImplementation"(libs.kotlinx.coroutines.test)
            "testImplementation"(libs.okhttp.mockwebserver)
        }
    }
}
