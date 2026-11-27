plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

// UI-free shared core: server auth, encrypted storage, hardened HTTP, browse clients and the
// domain model. NO Compose / UI dependencies here — keep it portable (a later Kotlin
// Multiplatform / web port should only need to replace the Android-specific storage bits).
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
}

dependencies {
    implementation("androidx.datastore:datastore-preferences:1.1.1")
    api("com.squareup.okhttp3:okhttp:4.12.0")
    api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.8.1")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
}
