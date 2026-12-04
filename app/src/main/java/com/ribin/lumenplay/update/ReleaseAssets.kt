package com.ribin.lumenplay.update

/** One asset of a GitHub release, as listed by the releases API. */
internal data class ReleaseAsset(val name: String, val url: String, val size: Long)

/** The fixed-name copy attached to every release (see .github/workflows/release.yml). */
internal const val FIXED_APK_NAME = "lumenplay.apk"

/**
 * The APK to download from a release's [assets]. Every release carries the same APK twice:
 * `lumenplay-<version>.apk` and the fixed-name `lumenplay.apk` (the stable
 * `releases/latest/download/lumenplay.apk` link). Prefer the versioned name, then any other
 * `.apk`, so the pick doesn't depend on the order the API lists them in. Only https URLs count.
 */
internal fun pickApkAsset(assets: List<ReleaseAsset>): ReleaseAsset? {
    val apks = assets.filter { it.name.endsWith(".apk", ignoreCase = true) && it.url.startsWith("https://") }
    return apks.firstOrNull { !it.name.equals(FIXED_APK_NAME, ignoreCase = true) } ?: apks.firstOrNull()
}
