package com.ribin.lumenplay.core.link

import com.ribin.lumenplay.core.store.StoredServers

/**
 * Configured servers → what LumenTV receives. [deviceId] is this install's Jellyfin
 * DeviceId: Jellyfin binds access tokens to it, so LumenTV must send the same id with the
 * imported token (a different id would make the server rewrite the token's device record).
 */
fun StoredServers.toLinkedServers(deviceId: String): List<LinkedServer> = listOfNotNull(
    plex?.takeIf { it.ready() }?.let { p ->
        LinkedServer(
            kind = LinkedServer.Kind.PLEX,
            baseUrl = p.baseUrl.trimEnd('/'),
            serverId = p.machineId,
            serverName = p.serverName,
            userName = p.user?.name.orEmpty(),
            userAvatarUrl = p.user?.avatarUrl?.takeIf { it.startsWith("https://") },
            token = p.token,
        )
    },
    jellyfin?.takeIf { it.ready() }?.let { j ->
        LinkedServer(
            kind = LinkedServer.Kind.JELLYFIN,
            baseUrl = j.baseUrl.trimEnd('/'),
            serverId = j.serverId,
            serverName = j.serverName,
            userName = j.userName,
            userAvatarUrl = j.avatarTag?.let { "${j.baseUrl.trimEnd('/')}/Users/${j.userId}/Images/Primary?tag=$it" },
            token = j.token,
            userId = j.userId,
            deviceId = deviceId,
        )
    },
    emby?.takeIf { it.ready() }?.let { e ->
        LinkedServer(
            kind = LinkedServer.Kind.EMBY,
            baseUrl = e.baseUrl.trimEnd('/'),
            serverId = e.serverId,
            serverName = e.serverName,
            userName = e.userName,
            userAvatarUrl = e.avatarTag?.let { "${e.baseUrl.trimEnd('/')}/Users/${e.userId}/Images/Primary?tag=$it" },
            token = e.token,
            userId = e.userId,
            deviceId = deviceId,
        )
    },
)
