package com.ribin.lumenplay.core.util

/**
 * Tiny logging seam for :core. Silent by default; the app enables it only when
 * `BuildConfig.DEBUG` and plugs in android.util.Log. Never log tokens or full URLs with
 * credentials — :core keeps tokens in headers, so URLs are safe to log.
 */
object CoreLog {
    @Volatile var enabled: Boolean = false
    @Volatile var sink: (tag: String, message: String, error: Throwable?) -> Unit = { _, _, _ -> }

    fun w(tag: String, message: String, error: Throwable? = null) {
        if (enabled) sink(tag, message, error)
    }
}
