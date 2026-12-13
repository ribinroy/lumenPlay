package com.ribin.lumenplay.core.player

/**
 * Player logging (tag [TAG]): off unless the app installs a [sink] — it does in builds with
 * `-PDEV_LOGS=true` (android.util.Log). JVM unit tests leave it off.
 */
object PlayerLog {
    const val TAG = "LumenPlayer"

    /** Where the player's log lines go. */
    interface Sink {
        fun i(message: String)
        fun w(message: String, error: Throwable?)
    }

    /** Null = logging off. */
    @JvmField var sink: Sink? = null

    val enabled: Boolean get() = sink != null

    inline fun i(message: () -> String) {
        sink?.i(message())
    }

    inline fun w(error: Throwable? = null, message: () -> String) {
        sink?.w(message(), error)
    }
}
