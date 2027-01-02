plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}

// Settings (the sections are the same in both layouts and both apps) with connecting a server, Kids mode
// and its PIN, the profiles ("Who's watching?") and the first run.
android {
    namespace = "com.ribin.lumenplay.ui.settings"
}

// Files the tests read that Gradle can't know of (LicencesTest). Undeclared, a change of them alone would
// take the last result from the build cache.
tasks.withType<Test>().configureEach {
    inputs.files(rootProject.file("gradle/libs.versions.toml"), rootProject.fileTree("app/src/main/assets"))
        .withPropertyName("readFiles").withPathSensitivity(PathSensitivity.RELATIVE)
}

dependencies {
    implementation(project(":ui"))
    implementation(project(":music"))
    // QR codes for the About links (encoder only; R8 keeps just what's used).
    implementation(libs.zxing.core)
}
