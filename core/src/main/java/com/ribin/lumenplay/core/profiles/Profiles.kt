package com.ribin.lumenplay.core.profiles

import com.ribin.lumenplay.core.model.Artwork
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.model.SignedInUser
import com.ribin.lumenplay.core.util.Js
import com.ribin.lumenplay.core.util.arr
import com.ribin.lumenplay.core.util.bool
import com.ribin.lumenplay.core.util.obj
import com.ribin.lumenplay.core.util.objects
import com.ribin.lumenplay.core.util.str
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * One user on one server: a Plex Home user (id = uuid) or a Jellyfin user (id = user id).
 * [avatarUrl] is public https (plex.tv); [avatar] a server-relative Jellyfin image.
 */
data class ProfileUser(
    val kind: ServerKind,
    val id: String,
    val name: String,
    val avatarUrl: String? = null,
    val avatar: Artwork? = null,
    /** Plex: switching to this user needs its PIN. */
    val needsPin: Boolean = false,
    val admin: Boolean = false,
) {
    val display: SignedInUser get() = SignedInUser(name, avatarUrl, avatar)
}

/**
 * A "Who's watching?" choice: one person, with their user on each server they have one on.
 * The [OWNER] profile is whoever signed LumenPlay in (the stored server sign-ins); any other
 * profile replaces those sign-ins while it is active and hides a server it has no user on.
 */
data class Profile(
    val id: String,
    val name: String,
    val plex: ProfileUser? = null,
    val jellyfin: ProfileUser? = null,
) {
    val isOwner: Boolean get() = id == OWNER
    /** LumenPlay's own Kids profile (core `kids`), not a person on a server. */
    val isKids: Boolean get() = id == KIDS
    val needsPin: Boolean get() = plex?.needsPin == true
    val kinds: List<ServerKind> get() = listOfNotNull(plex?.kind, jellyfin?.kind)
    /** Avatar source: the Plex picture if any (plex.tv), else the Jellyfin one. */
    val avatarUser: ProfileUser? get() = plex?.takeIf { it.avatarUrl != null } ?: jellyfin?.takeIf { it.avatar != null } ?: plex ?: jellyfin

    companion object {
        const val OWNER = "owner"
        const val KIDS = "kids"
    }
}

/** Builds the profile list across servers. Pure (JVM-tested). */
object ProfileBuilder {

    /**
     * [ownerPlex] / [ownerJellyfin]: the signed-in users (become the owner profile, first).
     * [plexHome] / [jellyfinUsers]: everyone else that server knows (the owners are skipped).
     * A Plex Home user and a Jellyfin user with the same name (Plex title or username vs.
     * Jellyfin name, case / punctuation-insensitive) are one person; the rest stand alone.
     */
    fun build(
        ownerPlex: ProfileUser?,
        plexHome: List<ProfileUser>,
        ownerJellyfin: ProfileUser?,
        jellyfinUsers: List<ProfileUser>,
        plexUsernames: Map<String, String> = emptyMap(),
    ): List<Profile> {
        if (ownerPlex == null && ownerJellyfin == null) return emptyList()
        val owner = Profile(
            id = Profile.OWNER,
            name = (ownerPlex ?: ownerJellyfin)!!.name,
            plex = ownerPlex?.let { o -> plexHome.firstOrNull { it.id == o.id }?.let { h -> o.copy(avatarUrl = o.avatarUrl ?: h.avatarUrl) } ?: o }
                ?.copy(needsPin = false), // the owner's own sign-in never asks for its PIN here
            jellyfin = ownerJellyfin,
        )
        val jfLeft = jellyfinUsers.filter { it.id != ownerJellyfin?.id }.distinctBy { it.id }.toMutableList()
        val others = ArrayList<Profile>()
        for (p in plexHome.filter { it.id != ownerPlex?.id }.distinctBy { it.id }) {
            val names = setOfNotNull(norm(p.name), plexUsernames[p.id]?.let(::norm)).filter { it.isNotEmpty() }
            val jf = jfLeft.firstOrNull { norm(it.name) in names }?.also { jfLeft.remove(it) }
            others += Profile(id = "p:${p.id}", name = p.name, plex = p, jellyfin = jf)
        }
        jfLeft.forEach { j -> others += Profile(id = "j:${j.id}", name = j.name, jellyfin = j) }
        return listOf(owner) + others
    }

    /** "Who's watching?" only makes sense with a real choice. */
    fun pickerNeeded(profiles: List<Profile>) = profiles.size > 1

    private fun norm(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
}

/** Plex Home + Jellyfin user JSON → [ProfileUser]s, and the profile-list cache format. */
object ProfileJson {

    /**
     * plex.tv `/api/v2/home/users` (an object with `users`, or a bare array) → Home users,
     * plus uuid → username (for name matching).
     */
    fun plexHomeUsers(json: String): Pair<List<ProfileUser>, Map<String, String>> {
        val trimmed = json.trimStart()
        val list = if (trimmed.startsWith("[")) Js.parseArray(json).objects()
        else Js.parseObject(json).let { it.arr("users") ?: it.arr("Users") }?.objects().orEmpty()
        val names = HashMap<String, String>()
        val users = list.mapNotNull { u ->
            val uuid = u.str("uuid") ?: return@mapNotNull null
            val name = u.str("title") ?: u.str("friendlyName") ?: u.str("username") ?: return@mapNotNull null
            u.str("username")?.let { names[uuid] = it }
            ProfileUser(
                kind = ServerKind.PLEX,
                id = uuid,
                name = name,
                avatarUrl = u.str("thumb")?.takeIf { it.startsWith("https://") },
                needsPin = u.bool("protected") == true,
                admin = u.bool("admin") == true,
            )
        }
        return users to names
    }

    /** plex.tv `/api/v2/user` → the token's own uuid. */
    fun plexUuid(json: String): String? = Js.parseObject(json).str("uuid")

    /** Jellyfin `/Users/Public` (array of UserDto) → users. */
    fun jellyfinUsers(json: String): List<ProfileUser> = Js.parseArray(json).objects().mapNotNull { u ->
        val id = u.str("Id") ?: return@mapNotNull null
        ProfileUser(
            kind = ServerKind.JELLYFIN,
            id = id,
            name = u.str("Name") ?: return@mapNotNull null,
            avatar = u.str("PrimaryImageTag")?.let { Artwork("/Users/$id/Images/Primary", it) },
        )
    }

    fun encode(profiles: List<Profile>): String = buildJsonObject {
        put("v", 1)
        putJsonArray("profiles") {
            profiles.forEach { p ->
                add(buildJsonObject {
                    put("id", p.id); put("name", p.name)
                    p.plex?.let { put("plex", user(it)) }
                    p.jellyfin?.let { put("jf", user(it)) }
                })
            }
        }
    }.toString()

    /** Lenient: a broken cache is an empty list. */
    fun decode(text: String?): List<Profile> {
        if (text.isNullOrBlank()) return emptyList()
        val root = runCatching { Js.parseObject(text) }.getOrNull() ?: return emptyList()
        return root.arr("profiles")?.objects().orEmpty().mapNotNull { o ->
            Profile(
                id = o.str("id") ?: return@mapNotNull null,
                name = o.str("name") ?: return@mapNotNull null,
                plex = o.obj("plex")?.let { user(it, ServerKind.PLEX) },
                jellyfin = o.obj("jf")?.let { user(it, ServerKind.JELLYFIN) },
            )
        }
    }

    private fun user(u: ProfileUser): JsonObject = buildJsonObject {
        put("id", u.id); put("name", u.name)
        u.avatarUrl?.let { put("url", it) }
        u.avatar?.let { put("art", it.path); it.tag?.let { t -> put("tag", t) } }
        if (u.needsPin) put("pin", true)
        if (u.admin) put("admin", true)
    }

    private fun user(o: JsonObject, kind: ServerKind): ProfileUser? {
        return ProfileUser(
            kind = kind,
            id = o.str("id") ?: return null,
            name = o.str("name") ?: return null,
            avatarUrl = o.str("url")?.takeIf { it.startsWith("https://") },
            avatar = o.str("art")?.let { Artwork(it, o.str("tag")) },
            needsPin = o.bool("pin") == true,
            admin = o.bool("admin") == true,
        )
    }
}

/** Per-profile names for files / preference keys: the owner keeps the original name. */
object ProfileScope {
    /** "resume.json" for the owner, "resume.p_abc123.json" for another profile. */
    fun fileName(base: String, ext: String, profileId: String): String =
        if (profileId == Profile.OWNER) "$base.$ext" else "$base.${safe(profileId)}.$ext"

    /** "home_rows" for the owner, "home_rows@p_abc123" for another profile. */
    fun key(base: String, profileId: String): String =
        if (profileId == Profile.OWNER) base else "$base@${safe(profileId)}"

    private fun safe(id: String) = id.map { if (it.isLetterOrDigit() || it == '-') it else '_' }.joinToString("").take(80)
}
