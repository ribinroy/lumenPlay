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

/**
 * The versionCode release CI gives tag "vMAJ.MIN.PAT": MAJ * 10000 + MIN * 100 + PAT
 * (.github/workflows/release.yml), or null for any other shape. Lets the check skip a release
 * Android would refuse as a downgrade (an installed test build with a higher code).
 */
internal fun releaseVersionCode(versionName: String): Long? {
    val m = Regex("""^[vV]?(\d+)\.(\d+)\.(\d+)$""").matchEntire(versionName.trim()) ?: return null
    val (maj, min, pat) = m.destructured
    return maj.toLong() * 10_000 + min.toLong() * 100 + pat.toLong()
}
