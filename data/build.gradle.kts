import java.util.Properties

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}

// What the app does without a screen: AppGraph and everything in it (profiles, favorites, Live TV, requests,
// deletes, the music player and its service, Watch together, casting, the updater), the two editions
// (Edition.kt), the routes, and BuildConfig's switches. In src/debug: the demo mode and the dev seed.
// The Compose compiler is on although nothing is drawn here: it marks the classes the screens are given as
// stable or not. Without it all of them would count as unstable and screens would redraw more often.
val musicApp = project.findProperty("MUSIC_APP") == "true" // LumenMusic: see app/build.gradle.kts

// ---------------------------------------------------------------------------
// Dev seed (DEBUG builds only)
// ---------------------------------------------------------------------------
// The untracked, gitignored /dev.properties may hold PLEX_URL / PLEX_TOKEN for a test
// server. They are NOT compiled into any APK: `scripts/push-dev-seed.sh` pushes them to the
// device over adb, where the debug-only DevSeed (src/debug) reads and deletes the file. Only
// SCREENSAVER_SECONDS (not a secret) is read here. Never commit dev.properties.
val devProps = Properties().apply {
    val f = rootProject.file("dev.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "com.ribin.lumenplay.data"

    defaultConfig {
        // (a library has no version or application id of its own: these are the app's)
        buildConfigField("String", "APPLICATION_ID", if (musicApp) "\"com.ribin.lumenmusic\"" else "\"com.ribin.lumenplay\"")
        buildConfigField("String", "VERSION_NAME", "\"${rootProject.extra["appVersionName"]}\"")
        buildConfigField("int", "VERSION_CODE", "${rootProject.extra["appVersionCode"]}")
        // Public repo the in-app updater checks for releases (owner/repo): this repo — CI
        // publishes the signed APK to its GitHub Releases (see RELEASING.md).
        // LumenMusic has releases of its own there, never the latest one (see Edition.kt).
        // -PUPDATE_FEED=http://10.0.2.2:… : the updater asks a local pretend release (emulator tests only)
        val releases = "https://api.github.com/repos/ribinroy/lumenPlay/releases"
        buildConfigField("String", "UPDATE_FEED", "\"${project.findProperty("UPDATE_FEED") ?: if (musicApp) "$releases?per_page=20" else "$releases/latest"}\"")
        buildConfigField("boolean", "MUSIC_APP", "$musicApp")
        // -PTEXTURE_VIDEO=true (test builds): video in a TextureView so adb screenshots capture it
        buildConfigField("boolean", "TEXTURE_VIDEO", if (project.findProperty("TEXTURE_VIDEO") == "true") "true" else "false")
    }

    buildTypes {
        getByName("release") {
            buildConfigField("boolean", "DEV_LOGS", if (project.findProperty("DEV_LOGS") == "true") "true" else "false") // -PDEV_LOGS=true: diagnostics in a release build
            buildConfigField("int", "SCREENSAVER_DEBUG_SECONDS", (project.findProperty("SCREENSAVER_SECONDS") as String? ?: "0")) // -PSCREENSAVER_SECONDS=N: test builds start it after N idle s
        }
        getByName("debug") {
            // Dev logging keys off this flag, not off DEBUG (the app's debug build is not debuggable, see
            // app/build.gradle.kts). Never logs tokens.
            buildConfigField("boolean", "DEV_LOGS", "true")
            // `am start -S -n com.ribin.lumenplay/.DevLaunch --ez demo true`: fictional
            // in-memory servers + generated artwork. Its code is in src/debug (data/demo), so no other
            // build has it; src/release holds the empty counterparts.
            // Testing aid: `-PscreensaverSeconds=20` (or SCREENSAVER_SECONDS in dev.properties)
            // starts the screensaver after that many idle seconds instead of minutes. 0 = off.
            buildConfigField("int", "SCREENSAVER_DEBUG_SECONDS",
                ((project.findProperty("screensaverSeconds") as String?) ?: devProps.getProperty("SCREENSAVER_SECONDS") ?: "0").trim().toIntOrNull()?.coerceAtLeast(0)?.toString() ?: "0")
        }
    }

    buildFeatures { buildConfig = true }
}

// Files the tests read that Gradle can't know of (DemoSpecExportTest, ReleaseAssetsTest). Undeclared, a
// change of them alone would take the last result from the build cache.
tasks.withType<Test>().configureEach {
    inputs.files(rootProject.file("spec/demo.json"), rootProject.file(".github/workflows/release.yml"))
        .withPropertyName("readFiles").withPathSensitivity(PathSensitivity.RELATIVE)
}

dependencies {
    api(project(":core"))
    // The Media3 engine + device probe, which also brings the Media3 libraries (exoplayer, hls, okhttp
    // data source, session, ui).
    api(project(":player"))

    // Coil 3 fetches over the network only with a network module: OkHttp, on :core's image client
    implementation(libs.coil.network.okhttp)
    // Google Cast sender (phone layout only; guarded: devices without Google Play services get no
    // Cast button). Default Media Receiver: no receiver app of our own (cast/CastHub).
    implementation(libs.play.services.cast.framework)
    implementation(libs.androidx.mediarouter)
    implementation(libs.androidx.fragment) // over the Cast SDK's Fragment 1.1.0 (see libs.versions.toml)
}
