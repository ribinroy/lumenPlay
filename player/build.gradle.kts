plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

// Media3 playback engine of the Android app (:app, TV and phone layouts alike): the ExoPlayer
// setup (OkHttp data source on :core's client, byte-capped buffer, passthrough, network retry,
// track mapping), the device capability probe and the Media3-bound player logic (stream
// opener, timeline, Up Next pre-buffer, error wording). No Compose, no screens: :app draws the
// player UI on top of this. Platform-neutral player state machines live in :core (core.player).
android {
    namespace = "com.ribin.lumenplay.player"
    compileSdk = 34

    defaultConfig {
        minSdk = 28
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    api(project(":core"))

    // Media3 (1.4.x: see gradle/libs.versions.toml). HLS for server transcodes, OkHttp data source so media requests share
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
        // Media3 1.4.1 brings Guava 33.0.0-android (GHSA-xxph-c9ww-hj94); same major, patched.
        api(libs.guava)
    }
}
