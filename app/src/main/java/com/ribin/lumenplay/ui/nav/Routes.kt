package com.ribin.lumenplay.ui.nav

import android.net.Uri
import com.ribin.lumenplay.core.library.PersonRef
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.music.Folder
import com.ribin.lumenplay.core.music.MusicRef
import com.ribin.lumenplay.core.music.MusicType
import com.ribin.lumenplay.ui.music.FolderTrail

/**
 * Navigation routes (single activity, Compose navigation). A server is addressed as
 * "<KIND>:<serverId>" (URL-encoded in the route).
 */
object Routes {
    const val HOME = "home"
    const val ONBOARDING = "onboarding"
    const val SETTINGS = "settings"
    const val DETAILS = "details/{server}/{id}"
    /** A Plex collection / Jellyfin box set: its titles (merged across servers). */
    const val COLLECTION = "collection/{server}/{id}"
    /** [ARG_TRAILER]: a title's trailer — nothing is reported to the server or remembered locally. */
    const val PLAYER = "player/{server}/{id}?pos={pos}&trailer={trailer}&together={together}&file={file}"
    /** A cast / crew member: who they are + their titles on every server ([person]). */
    const val PERSON = "person/{server}/{id}?name={name}&role={role}"
    /** Top-nav tabs. Movies and Shows are separate destinations (saved / restored independently). */
    const val MOVIES = "movies"
    const val SHOWS = "shows"
    /** Every participating server's favorites, merged (the Movies / Shows grid). */
    const val FAVORITES = "favorites"
    const val SEARCH = "search"
    /** Live TV (Jellyfin / Emby): channels + guide, and the player for one channel. */
    const val LIVE = "live"
    const val LIVE_PLAYER = "live/{server}/{id}"
    /** Music (Jellyfin / Emby / Plex libraries): the tab, an album / artist / playlist ([musicItem]), what plays now. */
    const val MUSIC = "music"
    const val MUSIC_ITEM = "music/{kind}/{server}/{id}"
    /** A music folder and those above it ([musicFolder]). */
    const val MUSIC_FOLDER = "musicfolder/{server}/{trail}"
    const val MUSIC_PLAYING = "music/playing?queue={queue}"
    /** A title the user's servers don't have, from the request server ([ARG_ID] = "movie:603" / "tv:1399"). */
    const val REQUEST_TITLE = "request/{id}"
    /** The user's own requests. */
    const val REQUESTS = "requests"

    const val ARG_SERVER = "server"
    const val ARG_ID = "id"
    const val ARG_POS = "pos"
    const val ARG_TRAILER = "trailer"
    /** The file to play, when the title has several (a MediaSource / Plex Media id); absent = the player picks. */
    const val ARG_FILE = "file"
    /** Start a Watch together group with this title. */
    const val ARG_TOGETHER = "together"
    const val ARG_KIND = "kind"
    const val ARG_NAME = "name"
    const val ARG_ROLE = "role"
    const val ARG_QUEUE = "queue"
    const val ARG_TRAIL = "trail"

    fun requestTitle(item: MediaItem) = "request/${Uri.encode(item.id)}"

    fun musicItem(type: MusicType, ref: MusicRef) = "music/${type.name.lowercase()}/${Uri.encode(ref.serverKey)}/${Uri.encode(ref.id)}"
    /** [trail]: the folder last, the top one first; all on one server. */
    fun musicFolder(trail: List<Folder>) = "musicfolder/${Uri.encode(trail[0].ref.serverKey)}/${Uri.encode(FolderTrail.write(trail))}"
    fun musicPlaying(queue: Boolean) = "music/playing?queue=$queue"

    fun serverKey(server: Server) = server.key

    fun details(item: MediaItem) = "details/${Uri.encode(serverKey(item.server))}/${Uri.encode(item.id)}"

    /** [ref]'s page; the ref itself is handed over in [PersonHandoff] (its face isn't in the route). */
    fun person(ref: PersonRef): String {
        PersonHandoff.put(ref)
        return person(serverKey(ref.server), ref.id, ref.name, ref.role.orEmpty())
    }

    /** A person route from its parts (re-pushing a kept page, see ChainNav). */
    fun person(serverKey: String, id: String, name: String, role: String) =
        "person/${Uri.encode(serverKey)}/${Uri.encode(id)}?name=${Uri.encode(name)}&role=${Uri.encode(role)}"

    fun livePlayer(server: Server, channelId: String) = "live/${Uri.encode(serverKey(server))}/${Uri.encode(channelId)}"

    fun collection(item: MediaItem) = "collection/${Uri.encode(serverKey(item.server))}/${Uri.encode(item.id)}"

    /**
     * Play [item] (the chosen version) from [positionMs] (0 = from the start). Pass
     * [POS_AUTO] to apply Settings → Resume to the saved position (may ask first). A trailer
     * (Details' Trailer button: type [MediaType.OTHER]) plays as one: no reports, no resume memory.
     */
    fun player(item: MediaItem, positionMs: Long) =
        "player/${Uri.encode(serverKey(item.server))}/${Uri.encode(item.id)}?pos=${positionMs.coerceAtLeast(POS_AUTO)}" +
            (if (item.type == MediaType.OTHER) "&trailer=true" else "") + (item.fileId?.let { "&file=${Uri.encode(it)}" } ?: "")

    /** Deep link targets (server key + item id from a validated lumenplay:// link). */
    fun details(serverKey: String, id: String) = "details/${Uri.encode(serverKey)}/${Uri.encode(id)}"
    fun player(serverKey: String, id: String, positionMs: Long) =
        "player/${Uri.encode(serverKey)}/${Uri.encode(id)}?pos=${positionMs.coerceAtLeast(POS_AUTO)}"

    /** "Use the saved position and the Resume preference" (see core ResumePolicy.AUTO). */
    const val POS_AUTO = -1L
}

/**
 * The [PersonRef] a person route was opened with (its face isn't in the route). In memory only,
 * and only the last [MAX] people (a small LRU: a long browsing session doesn't keep every ref).
 */
object PersonHandoff {
    private const val MAX = 16
    private val refs = object : LinkedHashMap<String, PersonRef>(MAX, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, PersonRef>?) = size > MAX
    }

    fun put(ref: PersonRef) { synchronized(refs) { refs[key(Routes.serverKey(ref.server), ref.id)] = ref } }

    fun get(serverKey: String, id: String): PersonRef? = synchronized(refs) { refs[key(serverKey, id)] }

    private fun key(serverKey: String, id: String) = "$serverKey|$id"
}
