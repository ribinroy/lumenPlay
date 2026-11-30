import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// LumenPlay for phones and tablets: its own APK and package (installs next to the TV app),
// standard Compose Material 3 for touch, on the same :core and the same Media3 engine
// (:player) as the TV app. See docs/mobile-app.md.

// Same version source as :app (version.properties, overridable by -P / env).
val versionProps = Properties().apply {
    val f = rootProject.file("version.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

fun versionValue(key: String, fallback: String): String =
    (project.findProperty(key) as String?) ?: System.getenv(key) ?: versionProps.getProperty(key) ?: fallback

// Release signing: the same opt-in keystore as :app (never committed; see RELEASING.md).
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
    namespace = "com.ribin.lumenplay.mobile"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.ribin.lumenplay.mobile"
        minSdk = 28
        targetSdk = 34
        versionCode = versionValue("VERSION_CODE", "100").toInt()
        versionName = versionValue("VERSION_NAME", "0.1.0")
        buildConfigField("boolean", "DEV_LOGS", "false")
    }

    signingConfigs {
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
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = if (hasReleaseSigning) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        getByName("debug") {
            isMinifyEnabled = false
            buildConfigField("boolean", "DEV_LOGS", "true")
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
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":player"))

    val composeBom = platform("androidx.compose:compose-bom:2024.09.03")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.profileinstaller:profileinstaller:1.3.1")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.6")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.6")
    implementation("androidx.navigation:navigation-compose:2.8.2")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
}
