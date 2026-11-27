package com.ribin.lumenplay.data

import android.content.Context

/**
 * The copy (server) picked on Details for a title, remembered per title so Details opens
 * on it next time. Keys are provider ids ("imdb:tt…"); values "KIND:serverId". No tokens.
 */
class VersionChoices(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("version_choices", Context.MODE_PRIVATE)

    fun get(titleKey: String): String? = if (com.ribin.lumenplay.data.demo.DemoMode.active) null else prefs.getString(titleKey, null)

    fun put(titleKey: String, server: String) {
        if (com.ribin.lumenplay.data.demo.DemoMode.active) return
        prefs.edit().putString(titleKey, server).apply()
    }
}
