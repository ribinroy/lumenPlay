package com.ribin.lumenplay.ui.settings

import com.ribin.lumenplay.core.jellyfin.JellyfinAuth
import com.ribin.lumenplay.core.model.JellyfinSession
import com.ribin.lumenplay.core.jellyfin.QuickConnectApproval
import com.ribin.lumenplay.core.requests.RequestConnection
import com.ribin.lumenplay.core.requests.RequestMediaServer
import com.ribin.lumenplay.core.requests.RequestRules
import com.ribin.lumenplay.core.requests.RequestServerInfo
import com.ribin.lumenplay.core.requests.RequestSignIn
import com.ribin.lumenplay.core.store.StoredServers
import com.ribin.lumenplay.data.AppGraph
import com.ribin.lumenplay.data.RequestsHub
import kotlinx.coroutines.flow.first

/**
 * Settings → Servers → Requests: the sheets that connect a Seerr / Jellyseerr / Overseerr server
 * (the TV's and the phone's hosts draw them). Address → how to sign in → connected. The account
 * LumenPlay already uses comes first, the API key (admin rights) last. The web app has the same
 * texts (tv/web/src/requests/connect.ts).
 */
class RequestsConnect(
    private val graph: AppGraph,
    private val openSheet: (SheetRequest) -> Unit,
    private val onOpenRequests: () -> Unit,
    private val onForget: () -> Unit,
) {
    private val hub get() = graph.requests
    private val signIn = RequestSignIn()

    /** The row in Settings was picked. */
    fun open() {
        val c = hub.stored.value
        if (c == null) { openSheet(address()); return }
        val options = listOfNotNull(
            SheetOption(MINE, "My requests", "What you asked for, and where it stands.").takeIf { hub.connected }, // (not in Kids)
            SheetOption(AGAIN, "Sign in again", c.info.url).takeIf { hub.signedOut.value },
            SheetOption(OTHER, "Connect another server"),
            SheetOption(FORGET, "Disconnect", "Your requests stay on the server."),
        )
        openSheet(SheetRequest.Options(TITLE, connectedLine(c), options, emptyList()) { id ->
            when (id) {
                MINE -> onOpenRequests()
                AGAIN -> openSheet(ways(c.info))
                OTHER -> openSheet(address())
                FORGET -> onForget()
            }
        })
    }

    private fun address() = SheetRequest.Fields(
        "Connect a request server", ADDRESS_HINT, listOf(SheetField("Address", "192.168.0.20:5055")), "Connect",
    ) { v ->
        signIn.find(v[0]).fold({ info -> openSheet(ways(info)); null }, { RequestsHub.errorText(it) })
    }

    private fun ways(info: RequestServerInfo): SheetRequest {
        val media = when (info.mediaServer) {
            RequestMediaServer.PLEX -> "Plex"
            RequestMediaServer.JELLYFIN -> "Jellyfin"
            RequestMediaServer.EMBY -> "Emby"
            RequestMediaServer.NONE -> null
        }.takeIf { info.mediaLogin }
        val options = listOfNotNull(
            SheetOption(PLEX, "Continue with your Plex account", "The one LumenPlay is signed in with.").takeIf { media == "Plex" },
            SheetOption(QUICK, "Continue with your Jellyfin account", "The one LumenPlay is signed in with.").takeIf { media == "Jellyfin" },
            SheetOption(MEDIA, "$media username and password").takeIf { media == "Jellyfin" || media == "Emby" },
            SheetOption(LOCAL, "Email and password", "An account of the request server itself.").takeIf { info.localLogin },
            SheetOption(KEY, "API key", "Has admin rights. Only if nothing else works."),
        )
        return SheetRequest.Options("Sign in to ${info.name}", "Requests are made in your name.", options, emptyList()) { id ->
            openSheet(
                when (id) {
                    PLEX -> plex(info)
                    QUICK -> quickConnect(info)
                    MEDIA -> SheetRequest.Fields("Sign in with $media", PASSWORD_HINT, listOf(SheetField("Username", ""), SheetField("Password", "", secret = true)), "Sign in") { v ->
                        done(signIn.withMediaServer(info, v[0], v[1]))
                    }
                    LOCAL -> SheetRequest.Fields("Sign in to ${info.name}", PASSWORD_HINT, listOf(SheetField("Email", ""), SheetField("Password", "", secret = true)), "Sign in") { v ->
                        done(signIn.withLocal(info, v[0], v[1]))
                    }
                    else -> apiKey(info)
                },
            )
        }
    }

    private suspend fun servers(): StoredServers = graph.serverStore.servers.first()

    private fun plex(info: RequestServerInfo) = SheetRequest.Fields(
        "Continue with Plex",
        "Your Plex sign-in is sent to ${info.url}, which checks it with plex.tv. Continue only if you trust this server.",
        emptyList(), "Continue",
    ) {
        val token = servers().plex?.plexTvToken
        if (token == null) "Connect Plex in LumenPlay first." else done(signIn.withPlex(info, token))
    }

    private fun quickConnect(info: RequestServerInfo) = SheetRequest.Fields(
        "Continue with Jellyfin",
        "LumenPlay lets ${info.url} sign in as you through Jellyfin's Quick Connect. Continue only if you trust this server.",
        emptyList(), "Continue",
    ) {
        val session = servers().jellyfin?.toSession() as? JellyfinSession
        if (session == null) "Connect Jellyfin in LumenPlay first."
        else done(signIn.withQuickConnect(info) { code ->
            val r: QuickConnectApproval.Result = JellyfinAuth(graph.identity()).approveQuickConnect(session, code)
            if (r.approved) null else "Your Jellyfin server didn't accept the sign-in. Does the request server use the same one?"
        })
    }

    private fun apiKey(info: RequestServerInfo) = SheetRequest.Fields(
        "API key", RequestRules.API_KEY_NOTE, listOf(SheetField("API key", "From the server's settings", secret = true)), "Continue",
    ) { v ->
        signIn.usersFor(info, v[0]).fold({ users ->
            openSheet(
                SheetRequest.Options("Who are you?", "Requests are made as this user.", users.map { SheetOption(it.id.toString(), it.name) }, emptyList()) { id ->
                    val u = users.first { it.id.toString() == id }
                    save(signIn.withApiKey(info, v[0], u))
                },
            )
            null
        }, { RequestsHub.errorText(it) })
    }

    private suspend fun done(r: Result<RequestConnection>): String? =
        r.fold({ hub.connect(it); null }, { RequestsHub.errorText(it) })

    private fun save(c: RequestConnection) = hub.connectLater(c)

    companion object {
        const val TITLE = "Requests"
        const val ROW_HINT = "Ask for movies and shows you don't have, through Seerr, Jellyseerr or Overseerr."
        const val SIGNED_OUT = "Signed out"
        private const val ADDRESS_HINT = "The Seerr, Jellyseerr or Overseerr you run at home. Requests go to it; it decides what happens next."
        private const val PASSWORD_HINT = "Sent once to the request server and never stored."

        fun connectedLine(c: RequestConnection): String =
            "${c.info.name} as ${c.user.name}" + if (c.viaApiKey) " (API key)" else ""

        private const val MINE = "mine"
        private const val AGAIN = "again"
        private const val OTHER = "other"
        private const val FORGET = "forget"
        private const val PLEX = "plex"
        private const val QUICK = "quick"
        private const val MEDIA = "media"
        private const val LOCAL = "local"
        private const val KEY = "key"
    }
}
