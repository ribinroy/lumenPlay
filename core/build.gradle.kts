plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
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
    implementation(libs.androidx.datastore.preferences)
    api(libs.okhttp)
    api(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
}
