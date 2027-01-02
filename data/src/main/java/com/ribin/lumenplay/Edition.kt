package com.ribin.lumenplay

import com.ribin.lumenplay.data.BuildConfig
import com.ribin.lumenplay.ui.nav.Routes
import com.ribin.lumenplay.ui.phone.MusicSettingsRules
import com.ribin.lumenplay.ui.phone.PhoneSettingsRules
import com.ribin.lumenplay.ui.phone.SettingsRules
import com.ribin.lumenplay.update.ReleaseLine

/**
 * Which app this build is: LumenPlay, or LumenMusic (`-PMUSIC_APP=true`, app/build.gradle.kts), the
 * music player alone for Android phones. Here and nowhere else: screens both apps have ask [edition] for
 * what differs, and never which app they are in. LumenMusic's own screens: ui/phone/MusicApp.kt.
 */
class Edition(
    val name: String,
    /** What the servers list this device as, next to [name]. */
    val device: String,
    /** The route everything else lies on: Back ends here. */
    val home: String,
    /** Its files among the releases on GitHub. */
    val releases: ReleaseLine,
    val settings: SettingsRules,
    val words: Words,
    /** Libraries this app is built without (app/build.gradle.kts). */
    val leftOut: Set<String> = emptySet(),
) {
    class Words(
        val welcome: String,
        val connect: String,
        val lead: String,
        val about: String,
        val notConnected: String,
        /** Settings → Servers, under "Show in …". */
        val shownIn: String,
        val profiles: String,
    )

    companion object {
        /** Constants, so R8 leaves the other app's screens, and what only they use, out of the APK. */
        const val MUSIC_ONLY = BuildConfig.MUSIC_APP
        const val CAST = !MUSIC_ONLY
        const val KIDS = !MUSIC_ONLY
        const val REQUESTS = !MUSIC_ONLY

        val LUMENPLAY: Edition get() = lumenPlay
        val MUSIC: Edition get() = lumenMusic
    }
}

private val lumenPlay by lazy {
    Edition(
        "LumenPlay", "Android TV", Routes.HOME, ReleaseLine.LUMENPLAY, PhoneSettingsRules,
        Edition.Words(
            welcome = "WELCOME TO LUMEN PLAY",
            connect = "Connect your libraries",
            lead = "Sign in to Plex, Jellyfin or Emby — or all three. Everything lands in one Home, with one player.",
            about = "one home for Plex, Jellyfin and Emby",
            notConnected = "Not connected. Sign in to add its libraries to Home.",
            shownIn = "On Home, in Movies, Shows and Search.",
            profiles = "Who's watching?",
        ),
    )
}

private val lumenMusic by lazy {
    Edition(
        "LumenMusic", "Android phone", Routes.MUSIC, ReleaseLine.MUSIC, MusicSettingsRules,
        Edition.Words(
            welcome = "WELCOME TO LUMENMUSIC",
            connect = "Connect your music",
            lead = "Sign in to Plex, Jellyfin or Emby — or all three. Their music libraries become one, with one player.",
            about = "your music from Plex, Jellyfin and Emby",
            notConnected = "Not connected. Sign in to add its music.",
            shownIn = "In Music, Favorites and Search.",
            profiles = "Who's listening?",
        ),
        leftOut = setOf("com.google.android.gms", "com.google.android.datatransport", "com.google.firebase"),
    )
}

/** This app's. */
val edition: Edition = if (Edition.MUSIC_ONLY) Edition.MUSIC else Edition.LUMENPLAY
