package com.ribin.lumenplay.data

import android.app.Activity
import android.graphics.Bitmap
import kotlinx.coroutines.Deferred

/**
 * What the modules under :app need of the application object, which is :app's own (LumenPlayApp, the only
 * one there is): `applicationContext as AppHost`.
 */
interface AppHost {
    /** Process-wide singletons (stores, clients, repository, Home cache). */
    val graph: AppGraph

    /** Completes once [graph] exists (a provider call can arrive while the application starts). */
    val graphReady: Deferred<AppGraph>

    /** The app's one activity (the music notification opens it). */
    val mainActivity: Class<out Activity>

    /** The note the covers show without a picture, [px] square (the music notification's). */
    fun noCoverBitmap(px: Int): Bitmap
}
