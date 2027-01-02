plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}

// What the TV and the phone layout share about titles: the view models of Home, the libraries, details,
// collections, people, search and requests, the rules and texts next to them, and Watch together's sheets.
// The screens themselves are in :app (TV) and :phone.
android {
    namespace = "com.ribin.lumenplay.ui.titles"
}

dependencies {
    implementation(project(":ui"))
}
