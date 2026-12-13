import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// ---------------------------------------------------------------------------
// Versioning (same scheme as LumenTV)
// ---------------------------------------------------------------------------
// Version, in priority order: a Gradle property (-PVERSION_NAME / ORG_GRADLE_PROJECT_VERSION_NAME),
// an environment variable (CI derives both from the release tag), the latest release tag in git
// (vX.Y.Z → code MAJOR*10000 + MINOR*100 + PATCH, like CI; the TV web app reads the same tag), then
// /version.properties (no git). Nobody bumps a version file by hand.
val versionProps = Properties().apply {
    val f = rootProject.file("version.properties")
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
    (project.findProperty(key) as String?)       // -Pkey=... or ORG_GRADLE_PROJECT_key
        ?: System.getenv(key)                    // plain env var
        ?: tagVersion?.let { if (key == "VERSION_CODE") it.second else it.first } // the latest release tag
        ?: versionProps.getProperty(key)         // version.properties
        ?: fallback

val appVersionName: String = versionValue("VERSION_NAME", "0.1.0")
val appVersionCode: Int = versionValue("VERSION_CODE", "100").toInt()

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

// ---------------------------------------------------------------------------
// Dev seed (DEBUG builds only)
// ---------------------------------------------------------------------------
// The untracked, gitignored /dev.properties may hold PLEX_URL / PLEX_TOKEN for a test
// server. They are compiled ONLY into the debug BuildConfig; release always gets empty
// strings, so the token can never ship in a release APK. Never commit dev.properties.
val devProps = Properties().apply {
    val f = rootProject.file("dev.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

// ---------------------------------------------------------------------------
// OpenSubtitles API key (the app's own "API consumer" key)
// ---------------------------------------------------------------------------
// Built in so on-demand subtitle search works with no setup. Looked up as a Gradle property,
// an env var (CI: secrets.OPENSUBTITLES_API_KEY), then the untracked /local.properties.
// Missing = empty: the player then asks for a key in Settings. Never commit it.
val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
val openSubtitlesKey: String =
    (project.findProperty("OPENSUBTITLES_API_KEY") as String?)
        ?: System.getenv("OPENSUBTITLES_API_KEY")?.takeIf { it.isNotBlank() }
        ?: localProps.getProperty("OPENSUBTITLES_API_KEY")
        ?: ""

/** Java string literal for a buildConfigField (escapes quotes/backslashes). */
fun javaString(v: String?): String =
    "\"" + (v ?: "").trim().replace("\\", "\\\\").replace("\"", "\\\"") + "\""

android {
    namespace = "com.ribin.lumenplay"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.ribin.lumenplay"
        minSdk = 28
        targetSdk = 34
        versionCode = appVersionCode
        versionName = appVersionName
        // Public repo the in-app updater checks for releases (owner/repo): this repo — CI
        // publishes the signed APK to its GitHub Releases (see RELEASING.md).
        buildConfigField("String", "UPDATE_REPO", "\"ribinroy/lumenPlay\"")
        buildConfigField("String", "OPENSUBTITLES_API_KEY", javaString(openSubtitlesKey))
        // -PTEXTURE_VIDEO=true (test builds): video in a TextureView so adb screenshots capture it
        // -PPROFILEABLE=true (test builds): adb / perfetto may trace this build
        manifestPlaceholders["profileableShell"] = if (project.findProperty("PROFILEABLE") == "true") "true" else "false"
        buildConfigField("boolean", "TEXTURE_VIDEO", if (project.findProperty("TEXTURE_VIDEO") == "true") "true" else "false")
        // empty by default (release); the debug build type overrides them from dev.properties
        buildConfigField("String", "DEV_PLEX_URL", javaString(""))
        buildConfigField("String", "DEV_PLEX_TOKEN", javaString(""))
        buildConfigField("boolean", "DEV_LOGS", "false")
        buildConfigField("int", "SCREENSAVER_DEBUG_SECONDS", "0")
        // Debug demo mode (fictional servers for README screenshots); never in release.
        buildConfigField("boolean", "DEMO_MODE", "false")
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
            // release NEVER carries dev credentials
            buildConfigField("String", "DEV_PLEX_URL", javaString(""))
            buildConfigField("String", "DEV_PLEX_TOKEN", javaString(""))
            buildConfigField("boolean", "DEV_LOGS", if (project.findProperty("DEV_LOGS") == "true") "true" else "false") // -PDEV_LOGS=true: diagnostics in a release build
            buildConfigField("int", "SCREENSAVER_DEBUG_SECONDS", (project.findProperty("SCREENSAVER_SECONDS") as String? ?: "0")) // -PSCREENSAVER_SECONDS=N: test builds start it after N idle s
            buildConfigField("boolean", "DEMO_MODE", "false")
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
        }
        getByName("debug") {
            isMinifyEnabled = false
            buildConfigField("String", "DEV_PLEX_URL", javaString(devProps.getProperty("PLEX_URL")))
            buildConfigField("String", "DEV_PLEX_TOKEN", javaString(devProps.getProperty("PLEX_TOKEN")))
            // isDebuggable is false (AOT speed), so BuildConfig.DEBUG is false too: dev logging
            // keys off this flag instead. Never logs tokens.
            buildConfigField("boolean", "DEV_LOGS", "true")
            // `am start -S -n com.ribin.lumenplay/.MainActivity --ez demo true`: fictional
            // in-memory servers + generated artwork (see data/demo). Debug builds only.
            buildConfigField("boolean", "DEMO_MODE", "true")
            // Testing aid: `-PscreensaverSeconds=20` (or SCREENSAVER_SECONDS in dev.properties)
            // starts the screensaver after that many idle seconds instead of minutes. 0 = off.
            buildConfigField("int", "SCREENSAVER_DEBUG_SECONDS",
                ((project.findProperty("screensaverSeconds") as String?) ?: devProps.getProperty("SCREENSAVER_SECONDS") ?: "0").trim().toIntOrNull()?.coerceAtLeast(0)?.toString() ?: "0")
            // Non-debuggable lets ART AOT-compile it (speed-profile + the bundled Compose
            // baseline profiles) instead of JIT-only interpreted debug mode — much faster
            // cold start on the stick. Flip to true temporarily to attach a debugger / run-as.
            isDebuggable = false
            // Sign local debug builds with the release key when the local keystore is
            // present, so `adb install -r` of a dev build upgrades a release install in
            // place — a debug-key build would force an uninstall and wipe the server
            // sign-ins. Without a keystore it keeps the debug key.
            if (hasReleaseSigning) signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    // SoundPool opens raw sounds as file descriptors, which needs them STORED (uncompressed) in
    // the APK. AAPT leaves wav / mp3 / ogg uncompressed by default but compresses flac: the nav
    // chime (res/raw/nav_move.flac) then crashed SoundPool.load (Resources$NotFoundException).
    androidResources {
        noCompress += "flac"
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
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.palette.ktx)
    implementation(libs.kotlinx.coroutines.android)
    // QR codes for the About links (encoder only; R8 keeps just what's used).
    implementation(libs.zxing.core)

    // Player: the Media3 engine + device probe live in the shared :player module, which
    // also brings the Media3 libraries (exoplayer, hls, okhttp data source, session, ui).
    implementation(project(":player"))

    testImplementation(libs.junit)
    testImplementation(libs.okhttp.mockwebserver)
}
