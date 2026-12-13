plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

// UI-free shared core: server auth, encrypted storage, hardened HTTP, browse clients and the
// domain model. NO Compose / UI dependencies here — keep it portable (a later Kotlin
// Multiplatform / web port should only need to replace the Android-specific storage bits).
val livePlex = providers.gradleProperty("livePlex").orNull == "true"

android {
    namespace = "com.ribin.lumenplay.core"
    compileSdk = 34

    defaultConfig {
        minSdk = 28
        consumerProguardFiles("consumer-rules.pro")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    testOptions {
        // JVM unit tests only touch pure code; any stray android.* stub returns defaults.
        unitTests.isReturnDefaultValues = true
    }

    // The live smoke test (src/liveSmokeTest) TALKS TO A REAL PLEX SERVER (read-only GETs).
    // Tests never use the user's servers by default, so its sources are only compiled when
    // -PlivePlex=true is passed, and only the explicit :core:liveSmokeTest task runs them.
    if (livePlex) sourceSets.getByName("test").java.srcDir("src/liveSmokeTest/java")
}

// Every ordinary unit-test task (:core:test, :core:testDebugUnitTest, ...) skips the live
// package even when -PlivePlex=true has compiled it in.
tasks.withType<Test>().configureEach {
    if (name != "liveSmokeTest") filter.excludeTestsMatching("com.ribin.lumenplay.core.live.*")
}

// Opt-in only: ./gradlew :core:liveSmokeTest -PlivePlex=true with LUMENPLAY_PLEX_URL /
// LUMENPLAY_PLEX_TOKEN set (see PlexLiveSmokeTest). Touches a real Plex server, read-only.
tasks.register<Test>("liveSmokeTest") {
    group = "verification"
    description = "READ-ONLY smoke test against a REAL Plex server (needs -PlivePlex=true + env vars)."
    // Reuse the debug unit-test classpath (compiled classes + deps) without running that task.
    val unit = tasks.getByName<Test>("testDebugUnitTest")
    testClassesDirs = unit.testClassesDirs
    classpath = unit.classpath
    filter.includeTestsMatching("com.ribin.lumenplay.core.live.*")
    outputs.upToDateWhen { false }
    testLogging { showStandardStreams = true }
    doFirst {
        if (!livePlex) throw GradleException("liveSmokeTest touches a real Plex server: pass -PlivePlex=true to run it")
    }
}

dependencies {
    implementation(libs.androidx.datastore.preferences)
    api(libs.okhttp)
    api(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
}
