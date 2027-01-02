package com.ribin.lumenplay.link

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log

/**
 * Details' YouTube trailer fallback (core `RemoteTrailer`): the video opens in the YouTube app —
 * never in our player (no stream extraction, no progress / resume). The TV YouTube app wins when
 * installed, then the phone one, then anything that handles the link (e.g. a browser). The
 * manifest's `<queries>` make these visible on Android 11+.
 */
object YoutubeTrailer {
    const val TV_PACKAGE = "com.google.android.youtube.tv"
    const val PHONE_PACKAGE = "com.google.android.youtube"

    private fun appUri(id: String) = Uri.parse("vnd.youtube:$id")
    private fun webUri(id: String) = Uri.parse("https://www.youtube.com/watch?v=$id")

    /** The first intent something can handle for video [id], or null (then no button). */
    fun intent(context: Context, id: String): Intent? {
        val pm = context.packageManager
        val candidates = buildList {
            for (pkg in listOf(TV_PACKAGE, PHONE_PACKAGE)) {
                add(Intent(Intent.ACTION_VIEW, appUri(id)).setPackage(pkg))
                add(Intent(Intent.ACTION_VIEW, webUri(id)).setPackage(pkg))
            }
            add(Intent(Intent.ACTION_VIEW, appUri(id)))
            add(Intent(Intent.ACTION_VIEW, webUri(id)))
        }
        return runCatching { candidates.firstOrNull { it.resolveActivity(pm) != null } }.getOrNull()
    }

    /** Opens [intent] (from [intent]); false if it couldn't be started. */
    fun open(context: Context, intent: Intent): Boolean = try {
        context.startActivity(intent.apply { if (context !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
        true
    } catch (e: ActivityNotFoundException) {
        Log.w("YoutubeTrailer", "no app for the trailer", e)
        false
    } catch (e: SecurityException) {
        Log.w("YoutubeTrailer", "trailer app refused", e)
        false
    }
}
