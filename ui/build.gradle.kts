plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}

// The look and the parts every screen is made of, TV and phone: theme and tokens, cards, rails, header,
// menus, Settings' rows and side sheets, the phone layout's sizes, sheets and tab bar, Delete and Identify
// (from every card's menu), the update card. No screens: those are in the modules above this one.
android {
    namespace = "com.ribin.lumenplay.ui"
}

dependencies {
    api(project(":data"))
}
