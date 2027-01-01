package com.ribin.lumenplay.update

import com.ribin.lumenplay.core.update.ReleaseAsset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReleaseAssetsTest {
    private fun asset(name: String, url: String = "https://github.com/r/releases/download/v1/$name") =
        ReleaseAsset(name, url, 100)

    private val versioned = asset("lumenplay-0.4.0.apk")
    private val fixed = asset("lumenplay.apk")
    private val ipk = asset("lumenplay-0.4.0-lg-webos.ipk")

    @Test fun prefersVersionedApkWhicheverComesFirst() {
        assertEquals(versioned, pickApkAsset(listOf(fixed, versioned, ipk)))
        assertEquals(versioned, pickApkAsset(listOf(ipk, versioned, fixed)))
    }

    @Test fun fallsBackToFixedName() = assertEquals(fixed, pickApkAsset(listOf(ipk, fixed)))

    @Test fun oldReleaseWithOnlyVersionedApk() = assertEquals(versioned, pickApkAsset(listOf(versioned)))

    @Test fun noApk() = assertNull(pickApkAsset(listOf(ipk)))

    @Test fun ignoresNonHttps() =
        assertEquals(fixed, pickApkAsset(listOf(asset("lumenplay-0.4.0.apk", "http://x/a.apk"), fixed)))
}
