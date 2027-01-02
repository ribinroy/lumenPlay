plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}

// The video player's screen on the TV and what the phone's shares with it (view model, lifecycle, video
// host, seek previews, subtitles), and Live TV with its guide. The Media3 engine below is :player.
android {
    namespace = "com.ribin.lumenplay.ui.video"
}

dependencies {
    implementation(project(":ui"))
    implementation(project(":titles"))
}
