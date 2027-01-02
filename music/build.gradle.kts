plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}

// Music's screens in both layouts and both apps: the tab's pages, albums, folders, the mini player, Now
// playing with its queue and lyrics, the search rows. The player itself is in :data (Music, MusicService).
android {
    namespace = "com.ribin.lumenplay.ui.music"
}

dependencies {
    implementation(project(":ui"))
}
