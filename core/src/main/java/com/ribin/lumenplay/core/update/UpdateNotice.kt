package com.ribin.lumenplay.core.update

/**
 * The "a new version is out" card under the header: when to ask for one and when to show it. Pure.
 * Web port: tv/web/src/updateNotice.ts; both replay spec/cases/update-notice.json.
 */
object UpdateNotice {
    /** The app asks at a start (or coming back), at most this often: GitHub allows 60 calls an hour per address. */
    const val CHECK_EVERY_MS = 60 * 60 * 1000L
    /** "Later" keeps that version quiet this long; a newer one is shown at once. */
    const val LATER_MS = 3 * 24 * 60 * 60 * 1000L

    /** The pages it may stand on: never a player, Live TV, Now playing, a title's page, Search, Settings or signing in. */
    val PLACES = setOf("home", "movies", "shows", "favorites", "music")

    /** [on]: Settings → Display → Tell me about updates. A clock set back counts as due. */
    fun checkDue(on: Boolean, kids: Boolean, lastCheckMs: Long, nowMs: Long): Boolean =
        on && !kids && nowMs - lastCheckMs !in 0 until CHECK_EVERY_MS

    /** [version]: the newer version found, if any; [laterVersion] / [laterAtMs]: what "Later" was last said to, and when. */
    fun shows(on: Boolean, kids: Boolean, place: String?, version: String?, laterVersion: String?, laterAtMs: Long, nowMs: Long): Boolean =
        on && !kids && version != null && place in PLACES &&
            !(version == laterVersion && nowMs - laterAtMs in 0 until LATER_MS)

    /** No key for this long before the card takes the focus: it never pulls it away from under a thumb. */
    const val KEYS_REST_MS = 1000L
    /** An OK this soon after that was meant for the page. */
    const val EARLY_OK_MS = 700L

    /** [version]: what the card offers now, null = no card; [taken]: the version it had the focus for already. [clear]: nothing else is over the page. */
    fun takesFocus(version: String?, taken: String?, clear: Boolean, sinceKeyMs: Long): Boolean =
        version != null && version != taken && clear && sinceKeyMs >= KEYS_REST_MS

    /** An OK on the card that took the focus by itself [sinceFocusMs] ago; [repeat]: the key is held. */
    fun okCounts(sinceFocusMs: Long, repeat: Boolean): Boolean = !repeat && sinceFocusMs >= EARLY_OK_MS
}
