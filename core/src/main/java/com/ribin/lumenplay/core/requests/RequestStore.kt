package com.ribin.lumenplay.core.requests

import com.ribin.lumenplay.core.kv.KeyValueStore
import com.ribin.lumenplay.core.kv.stringKey
import com.ribin.lumenplay.core.profiles.Profile
import com.ribin.lumenplay.core.profiles.ProfileScope
import com.ribin.lumenplay.core.security.Secrets
import com.ribin.lumenplay.core.util.Js
import com.ribin.lumenplay.core.util.bool
import com.ribin.lumenplay.core.util.int
import com.ribin.lumenplay.core.util.long
import com.ribin.lumenplay.core.util.str
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The connected request server, one per "Who's watching?" profile (requests are made in a
 * person's name, so a profile never borrows the owner's). The whole entry is encrypted.
 */
class RequestStore(
    private val store: KeyValueStore,
    private val secrets: Secrets,
    private val profile: StateFlow<String> = MutableStateFlow(Profile.OWNER),
    /** Whose connection a profile uses: Kids keeps the one of the profile it was set up from (for Settings; RequestsHub sends nothing in Kids). */
    private val owner: (String) -> String = { it },
) {
    val connection: Flow<RequestConnection?> = combine(store.data, profile) { p, id ->
        p[key(id)]?.takeIf(secrets::isEncrypted)?.let { decode(secrets.decrypt(it)) }
    }.distinctUntilChanged()

    suspend fun save(c: RequestConnection) {
        val k = key(profile.value)
        store.edit { it[k] = secrets.encrypt(encode(c)) }
    }

    suspend fun clear() {
        val k = key(profile.value)
        store.edit { it.remove(k) }
    }

    /** Every sign-in of [profiles], not only the active one's ("Forgot PIN?"). */
    suspend fun clearAll(profiles: Collection<String>) {
        val keys = (profiles + profile.value).map(::key)
        store.edit { e -> keys.forEach { e.remove(it) } }
    }

    private fun key(id: String) = stringKey(ProfileScope.key("request_server", owner(id)))

    internal companion object {
        fun encode(c: RequestConnection): String = buildJsonObject {
            val i = c.info
            put("url", i.url); put("name", i.name); put("version", i.version); put("ms", i.mediaServer.name)
            i.mediaServerName?.let { put("msName", it) }
            put("m4k", i.movies4k); put("s4k", i.series4k); put("partial", i.partialRequests); put("specials", i.specials); put("seerr", i.seerr)
            put("uid", c.user.id); put("user", c.user.name); put("perm", c.user.permissions)
            when (val a = c.auth) {
                is RequestAuth.Session -> put("cookie", a.cookie)
                is RequestAuth.ApiKey -> put("apiKey", a.key)
            }
        }.toString()

        fun decode(raw: String): RequestConnection? = runCatching {
            val o = Js.parseObject(raw)
            RequestConnection(
                RequestServerInfo(
                    url = o.str("url")!!, name = o.str("name")!!, version = o.str("version").orEmpty(),
                    mediaServer = RequestMediaServer.valueOf(o.str("ms")!!), mediaServerName = o.str("msName"),
                    movies4k = o.bool("m4k") ?: false, series4k = o.bool("s4k") ?: false,
                    partialRequests = o.bool("partial") ?: true, specials = o.bool("specials") ?: false, seerr = o.bool("seerr") ?: true,
                ),
                RequestUser(o.int("uid")!!, o.str("user").orEmpty(), o.long("perm") ?: 0L),
                o.str("cookie")?.let { RequestAuth.Session(it) } ?: RequestAuth.ApiKey(o.str("apiKey")!!),
            )
        }.getOrNull()
    }
}
