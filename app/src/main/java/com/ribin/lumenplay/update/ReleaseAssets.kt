package com.ribin.lumenplay.update

import com.ribin.lumenplay.core.update.PublishedRelease
import com.ribin.lumenplay.core.update.ReleaseAsset

/**
 * One app's files among this repository's releases: tags are [tag] + version, files are [file]-<version>.apk,
 * LumenPlay's also [file].apk, the address that never changes (.github/workflows/release.yml).
 *
 * LumenPlay up to 0.6.1 takes the first `.apk` of the LATEST release that isn't called lumenplay.apk, whatever
 * its name. So LumenMusic's APK must never be in the same release as LumenPlay's: it has releases of
 * its own, which are never the latest one. ReleaseAssetsTest holds the workflow to that.
 */
enum class ReleaseLine(val tag: String, val file: String) {
    LUMENPLAY("v", "lumenplay"),
    MUSIC("lumenmusic-v", "lumenmusic");

    private val versioned = Regex("""${Regex.escape(file)}-\d+\.\d+\.\d+\.apk""", RegexOption.IGNORE_CASE)

    /**
     * This app's APK among [assets], by its exact name: the versioned one, else the fixed one; never
     * another app's. Only https addresses count ([scheme]: a test build asking a local feed gets its file
     * the same way).
     */
    fun pick(assets: List<ReleaseAsset>, scheme: String = "https"): ReleaseAsset? {
        val own = assets.filter { it.url.startsWith("$scheme://") }
        return own.firstOrNull { versioned.matches(it.name) } ?: own.firstOrNull { it.name.equals("$file.apk", ignoreCase = true) }
    }

    /** This app's newest release in [all], with its APK. */
    fun newest(all: List<PublishedRelease>, scheme: String = "https"): Pair<PublishedRelease, ReleaseAsset>? =
        all.mapNotNull { r -> pick(r.assets, scheme)?.let { r to it } }
            .reduceOrNull { best, r -> if (isNewerVersion(r.first.version, best.first.version)) r else best }
}
