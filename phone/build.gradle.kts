plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}

// The phone layout's screens: Home, libraries, details, search, Settings' pages, the players, Live TV.
// The navigation between them (PhoneRoot, and MusicApp for LumenMusic) is in :app.
android {
    namespace = "com.ribin.lumenplay.ui.phone"
}

dependencies {
    implementation(project(":ui"))
    implementation(project(":music"))
    implementation(project(":titles"))
    implementation(project(":settings"))
    implementation(project(":video"))
}
