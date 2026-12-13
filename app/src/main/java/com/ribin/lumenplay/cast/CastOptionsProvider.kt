package com.ribin.lumenplay.cast

import android.content.Context
import com.google.android.gms.cast.CastMediaControlIntent
import com.google.android.gms.cast.framework.CastOptions
import com.google.android.gms.cast.framework.OptionsProvider
import com.google.android.gms.cast.framework.SessionProvider
import com.google.android.gms.cast.framework.media.CastMediaOptions
import com.google.android.gms.cast.framework.media.NotificationOptions
import com.ribin.lumenplay.MainActivity

/**
 * The Cast SDK's options (named in the manifest): Google's Default Media Receiver — no receiver
 * app of our own to register or host —, the SDK's media notification / lock-screen controls
 * opening LumenPlay (never the SDK's AppCompat expanded controller), and the receiver app
 * stopped when the phone stops casting.
 */
class CastOptionsProvider : OptionsProvider {
    override fun getCastOptions(context: Context): CastOptions {
        val activity = MainActivity::class.java.name
        val media = CastMediaOptions.Builder()
            .setNotificationOptions(NotificationOptions.Builder().setTargetActivityClassName(activity).build())
            .setExpandedControllerActivityClassName(activity)
            .build()
        return CastOptions.Builder()
            .setReceiverApplicationId(CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID)
            .setCastMediaOptions(media)
            .setStopReceiverApplicationWhenEndingSession(true)
            .build()
    }

    override fun getAdditionalSessionProviders(context: Context): List<SessionProvider>? = null
}
