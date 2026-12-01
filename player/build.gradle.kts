plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

// Shared Media3 playback engine for the TV app (:app) and the phone / tablet app (:mobile):
// the ExoPlayer setup (OkHttp data source on :core's client, byte-capped buffer, passthrough,
// network retry, track mapping) and the device capability probe. No Compose, no screens:
// each app draws its own player UI on top of this.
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

    // Media3 1.4.x is the newest line that builds against compileSdk 34 (1.5+ requires
    // compileSdk 35). HLS for server transcodes, OkHttp data source so media requests share
    // :core's client (cleartext guard, pool) with tokens in headers, and a MediaSession so
    // remotes / the system see the playback state. `api`: both apps use the player types.
    val media3 = "1.4.1"
    api("androidx.media3:media3-exoplayer:$media3")
    api("androidx.media3:media3-exoplayer-hls:$media3")
    api("androidx.media3:media3-datasource-okhttp:$media3")
    api("androidx.media3:media3-session:$media3")
    api("androidx.media3:media3-ui:$media3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
}
