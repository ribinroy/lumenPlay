import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// ---------------------------------------------------------------------------
// Which app this is
// ---------------------------------------------------------------------------
// -PMUSIC_APP=true: LumenMusic, the music player alone, for Android phones. Same sources, same
// tasks, same signing and versions; without it everything here is LumenPlay as ever. A property and
// not a product flavor: a flavor would rename LumenPlay's tasks (testDebugUnitTest, lintDebug) and its
// APK's path, which CI, the release and the notes in CLAUDE.md use. In code: Edition.kt. What differs
// outside code (manifest, icon, name) is in src/music; its output goes to build/music, so the two
// builds never mix.
val musicApp = project.findProperty("MUSIC_APP") == "true"
if (musicApp) layout.buildDirectory = layout.projectDirectory.dir("build/music")

// The version: the root build file works it out (release tag, property or version.properties).
val appVersionName = rootProject.extra["appVersionName"] as String
val appVersionCode = rootProject.extra["appVersionCode"] as Int

// ---------------------------------------------------------------------------
// Release signing (opt-in)
// ---------------------------------------------------------------------------
// Only wired up when a keystore is available, so a bare `assembleRelease` and every
// `assembleDebug` keep working without it. Accepted keys, looked up in order:
// Gradle property, env var (CI), then the local untracked app/keystore/signing.properties
// (gitignored — never commit it):
//   LUMEN_KEYSTORE   - path to the .jks/.keystore file (relative = repo root)
//   LUMEN_KS_PASS    - keystore (store) password
//   LUMEN_KEY_ALIAS  - key alias
//   LUMEN_KEY_PASS   - key password
val localSigning = Properties().apply {
    val f = rootProject.file("app/keystore/signing.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

fun signingValue(key: String): String? =
    (project.findProperty(key) as String?) ?: System.getenv(key) ?: localSigning.getProperty(key)

val releaseKeystoreFile: File? = signingValue("LUMEN_KEYSTORE")?.let { path ->
    File(path).let { if (it.isAbsolute) it else rootProject.file(path) }
}
val hasReleaseSigning: Boolean = releaseKeystoreFile?.exists() == true

android {
    namespace = "com.ribin.lumenplay"
    compileSdk = 37
    compileSdkMinor = 1 // 37.1: Compose 1.13 requires it

    defaultConfig {
        applicationId = if (musicApp) "com.ribin.lumenmusic" else "com.ribin.lumenplay"
        minSdk = 28
        targetSdk = 36
        versionCode = appVersionCode
        versionName = appVersionName
        // -PPROFILEABLE=true (test builds): adb / perfetto may trace this build
        manifestPlaceholders["devLaunch"] = "false"
        manifestPlaceholders["profileableShell"] = if (project.findProperty("PROFILEABLE") == "true") "true" else "false"
    }

    signingConfigs {
        // Created only when signing material is present; otherwise release falls
        // back to debug signing (below) so the APK is still installable.
        if (hasReleaseSigning) {
            create("release") {
                storeFile = releaseKeystoreFile
                storePassword = signingValue("LUMEN_KS_PASS")
                keyAlias = signingValue("LUMEN_KEY_ALIAS")
                keyPassword = signingValue("LUMEN_KEY_PASS")
            }
        }
    }

    buildTypes {
        getByName("release") {
            // R8 code shrinking + resource shrinking for release only (keep rules in
            // proguard-rules.pro). Debug stays unminified for fast incremental builds.
            isMinifyEnabled = true
            isShrinkResources = true
            isDebuggable = false
            val devLogs = project.findProperty("DEV_LOGS") == "true" // (the switches in code: data/build.gradle.kts)
            // the shell-only DevLaunch entry (test extras): only in -PDEV_LOGS=true test builds
            manifestPlaceholders["devLaunch"] = if (devLogs) "true" else "false"
            signingConfig = if (hasReleaseSigning) {
                signingConfigs.getByName("release")
            } else {
                // No release keystore provided: sign with the debug key so the
                // APK still installs (handy for local test builds).
                signingConfigs.getByName("debug")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            if (!musicApp) proguardFiles("proguard-cast.pro")
        }
        getByName("debug") {
            isMinifyEnabled = false
            manifestPlaceholders["devLaunch"] = "true"
            // Non-debuggable lets ART AOT-compile it (speed-profile + the bundled Compose
            // baseline profiles) instead of JIT-only interpreted debug mode — much faster
            // cold start on the stick. Flip to true temporarily to attach a debugger / run-as.
            isDebuggable = false
            // Sign local debug builds with the release key when the local keystore is
            // present, so `adb install -r` of a dev build upgrades a release install in
            // place — a debug-key build would force an uninstall and wipe the server
            // sign-ins. Without a keystore it keeps the debug key. Such a debug APK is a fully
            // trusted LumenPlay: never share it (RELEASING.md).
            if (hasReleaseSigning) signingConfig = signingConfigs.getByName("release")
        }
    }

    // LumenMusic's manifest, icon and name lie over the main ones
    if (musicApp) for (type in listOf("debug", "release")) sourceSets.getByName(type) {
        manifest.srcFile("src/music/AndroidManifest.xml")
        res.directories.add("src/music/res")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    // SoundPool opens raw sounds as file descriptors, which needs them STORED (uncompressed) in
    // the APK. AAPT leaves wav / mp3 / ogg uncompressed by default but compresses flac: the nav
    // chime (res/raw/nav_move.flac) then crashed SoundPool.load (Resources$NotFoundException).
    androidResources {
        noCompress += "flac"
        if (musicApp) ignoreAssetsPatterns += "Google-Play-services.txt" // no Cast SDK, no terms of it
    }

    packaging {
        // Duplicate licence files several libraries carry (a merge conflict otherwise). The notices
        // still ship: Settings → About → Open-source licences lists every component, with the
        // Apache 2.0 and OFL texts from src/main/assets/licenses (ui/settings/Licences.kt).
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }

    // CI runs :app:lintDebug. The baseline records the errors that predate it, so CI fails only
    // on new ones; fix an old one and drop it from lint-baseline.xml (`./gradlew :app:updateLintBaseline`).
    lint {
        baseline = file("lint-baseline.xml")
    }
}

// There are no instrumented tests (app/src/androidTest): skip the empty androidTest variant, so
// builds and lint don't resolve its classpath for nothing.
androidComponents {
    beforeVariants { (it as com.android.build.api.variant.HasAndroidTestBuilder).enableAndroidTest = false }
    // LumenMusic: unit tests of the release build too (:app:testReleaseUnitTest), which CI builds anyway.
    // What needs the demo mode, debug only, is in src/testDebug.
    if (musicApp) beforeVariants(selector().withBuildType("release")) {
        (it as com.android.build.api.variant.HasHostTestsBuilder).hostTests.getValue(com.android.build.api.variant.HostTestBuilder.UNIT_TEST_TYPE).enable = true
    }
}

// Files the tests read that Gradle can't know of (LicencesTest; KidsEntryPointsTest: the sources of every
// part of the app). Undeclared, a change of them alone would take the last result from the build cache.
tasks.withType<Test>().configureEach {
    inputs.files(
        rootProject.file("gradle/libs.versions.toml"), rootProject.file("settings.gradle.kts"), fileTree("src/main/assets"),
        fileTree(rootDir) { include("*/src/main/java/**", "*/src/debug/java/**"); exclude("core/**", "player/**") },
    ).withPropertyName("readFiles").withPathSensitivity(PathSensitivity.RELATIVE)
}

// LumenMusic casts nothing: the Cast SDK is there to compile against and stays out of the APK.
// scripts/check-music-apk.sh fails if the finished APK still refers to it (R8 doesn't).
if (musicApp) for (type in listOf("debug", "release")) configurations.named { it == "${type}RuntimeClasspath" }.configureEach {
    for (g in listOf("com.google.android.gms", "com.google.android.datatransport", "com.google.firebase", "androidx.mediarouter")) exclude(group = g)
}

dependencies {
    implementation(project(":core"))

    implementation(platform(libs.compose.bom))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    // Installs the Compose/AndroidX baseline profiles on first run so ART AOT-compiles
    // the hot startup paths (needs a non-debuggable build to take effect).
    implementation(libs.androidx.profileinstaller)
    // -PPROFILEABLE=true only: per-composable trace sections for Perfetto (never in normal builds)
    if (project.findProperty("PROFILEABLE") == "true") {
        implementation(libs.compose.runtime.tracing)
        implementation(libs.androidx.tracing.perfetto)
        implementation(libs.androidx.tracing.perfetto.binary)
    }
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.foundation)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.coil.compose)
    // Coil 3 fetches over the network only with a network module: OkHttp, on :core's image client
    implementation(libs.coil.network.okhttp)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.palette.ktx)
    implementation(libs.kotlinx.coroutines.android)
    // QR codes for the About links (encoder only; R8 keeps just what's used).
    implementation(libs.zxing.core)
    // Google Cast sender (phone layout only; guarded: devices without Google Play services get no
    // Cast button). Default Media Receiver: no receiver app of our own (cast/CastHub).
    implementation(libs.play.services.cast.framework)
    implementation(libs.androidx.mediarouter)
    implementation(libs.androidx.fragment) // over the Cast SDK's Fragment 1.1.0 (see libs.versions.toml)

    // The parts of the app
    implementation(project(":player"))
    implementation(project(":data"))
    implementation(project(":ui"))
    implementation(project(":music"))
    implementation(project(":titles"))

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
}
