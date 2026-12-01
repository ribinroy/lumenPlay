package com.ribin.lumenplay.update

/**
 * Whether release [candidate] is newer than [current]: "0.10.1" > "0.9.3". A leading "v" and any
 * "-suffix" are ignored, missing parts count as 0 and non-numeric parts compare as 0. Same rules
 * as the TV web app's updater (tv/web/src/update.ts `isNewer`).
 */
internal fun isNewerVersion(candidate: String, current: String): Boolean {
    fun parts(v: String) = v.trim().removePrefix("v").removePrefix("V")
        .substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
    val a = parts(candidate)
    val b = parts(current)
    for (i in 0 until maxOf(a.size, b.size)) {
        val x = a.getOrElse(i) { 0 }
        val y = b.getOrElse(i) { 0 }
        if (x != y) return x > y
    }
    return false
}
