package com.ribin.lumenplay.core

import com.ribin.lumenplay.core.model.JellyfinSession
import com.ribin.lumenplay.core.model.PlexSession
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind

object Fixtures {
    fun read(name: String): String =
        requireNotNull(javaClass.classLoader!!.getResource("fixtures/$name")) { "missing fixture $name" }.readText()

    val PLEX = Server(ServerKind.PLEX, "machine-abc", "Home Server")
    val JELLYFIN = Server(ServerKind.JELLYFIN, "server-xyz", "Den")
    val EMBY = Server(ServerKind.EMBY, "emby-123", "Attic")
    const val TOKEN = "SECRET-TEST-TOKEN"

    fun plexSession(base: String = "http://192.168.1.20:32400") = PlexSession(PLEX, base, TOKEN)
    fun jellyfinSession(base: String = "http://192.168.1.30:8096") = JellyfinSession(JELLYFIN, base, TOKEN, "user-1")

    val IDENTITY = ClientIdentity(deviceId = "lumenplay-test-device", version = "0.1.0")
}
