plugins {
    alias(libs.plugins.android.library)
}

// Media3 playback engine of the Android app (:app, TV and phone layouts alike): the ExoPlayer
// setup (OkHttp data source on :core's client, byte-capped buffer, passthrough, network retry,
// track mapping), the device capability probe and the Media3-bound player logic (stream
// opener, timeline, Up Next pre-buffer, error wording). No Compose, no screens: :app draws the
// player UI on top of this. Platform-neutral player state machines live in :core (core.player).
android {
    namespace = "com.ribin.lumenplay.player"
    compileSdk = 37
    compileSdkMinor = 1 // 37.1: Compose 1.13 requires it

    defaultConfig {
        minSdk = 28
    }

    // :app:lintDebug runs these modules' lint analysis, but reports only :app's own findings: what it
    // would find in the tests here goes nowhere.
    lint { ignoreTestSources = true }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

// There are no instrumented tests: no empty androidTest variant for lint to look through.
androidComponents {
    beforeVariants { (it as com.android.build.api.variant.HasAndroidTestBuilder).enableAndroidTest = false }
}

dependencies {
    api(project(":core"))

    // Media3. HLS for server transcodes, OkHttp data source so media requests share
    // :core's client (cleartext guard, pool) with tokens in headers, and a MediaSession so
    // remotes / the system see the playback state. `api`: :app uses the player types.
    api(libs.media3.exoplayer)
    api(libs.media3.exoplayer.hls)
    api(libs.media3.datasource.okhttp)
    api(libs.media3.session)
    api(libs.media3.ui)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.junit)
    testImplementation(libs.okhttp.mockwebserver)
    constraints {
        // Media3 1.11.1 brings Guava 33.3.1-android (GHSA-xxph-c9ww-hj94); same major, patched.
        api(libs.guava)
    }
}
