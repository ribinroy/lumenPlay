package com.ribin.lumenplay.core.store

import com.ribin.lumenplay.core.kids.KidsFilter
import com.ribin.lumenplay.core.kids.KidsTries
import com.ribin.lumenplay.core.kv.KeyValueStore
import com.ribin.lumenplay.core.kv.booleanKey
import com.ribin.lumenplay.core.kv.stringKey
import com.ribin.lumenplay.core.profiles.Profile
import com.ribin.lumenplay.core.security.Secrets
import com.ribin.lumenplay.core.util.CoreLog
import com.ribin.lumenplay.core.util.Js
import com.ribin.lumenplay.core.util.bool
import com.ribin.lumenplay.core.util.int
import com.ribin.lumenplay.core.util.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The Kids profile's setup. [pin] is the hashed record (core KidsPin), never the PIN. */
data class KidsConfig(
    val filter: KidsFilter,
    val pin: String,
    /** The profile it was set up from: Kids uses that profile's signed-in servers. */
    val baseId: String = Profile.OWNER,
    /** The stored setup can't be read: locked with the strictest filter; only "Forgot PIN?" gets out. */
    val broken: Boolean = false,
) {
    override fun toString() = "KidsConfig($filter, base=$baseId, broken=$broken)"

    companion object {
        val BROKEN = KidsConfig(KidsFilter.STRICTEST, pin = "", broken = true)
    }
}

/** [config] null = Kids isn't set up. [active]: Kids is who's watching. */
data class KidsState(val config: KidsConfig? = null, val active: Boolean = false)

/**
 * Kids on disk, encrypted like the sign-ins (next to the profiles). Fails closed: anything
 * unreadable is a locked, strictest Kids rather than none.
 */
class KidsStore(private val store: KeyValueStore, private val secrets: Secrets) {

    suspend fun read(): KidsState = withContext(Dispatchers.IO) {
        val kv = runCatching { store.data.first() }.getOrElse {
            CoreLog.w(TAG, "kids setup unreadable", it)
            return@withContext KidsState(KidsConfig.BROKEN, active = true)
        }
        val stored = kv[CONFIG] ?: return@withContext KidsState()
        KidsState(decode(secrets.decrypt(stored)) ?: KidsConfig.BROKEN, kv[ACTIVE] == true)
    }

    suspend fun save(config: KidsConfig) {
        val enc = withContext(Dispatchers.IO) { secrets.encrypt(encode(config)) }
        store.edit { it[CONFIG] = enc }
    }

    suspend fun setActive(on: Boolean) { store.edit { it[ACTIVE] = on } }

    suspend fun tries(): KidsTries = KidsTries.decode(store.data.first()[TRIES])

    suspend fun saveTries(t: KidsTries) { store.edit { if (t.fails == 0) it.remove(TRIES) else it[TRIES] = t.encode() } }

    suspend fun clear() { store.edit { it.remove(CONFIG); it.remove(ACTIVE); it.remove(TRIES) } }

    private fun encode(c: KidsConfig) = buildJsonObject {
        put("age", c.filter.maxAge); put("unrated", c.filter.showUnrated); put("pin", c.pin); put("base", c.baseId)
    }.toString()

    private fun decode(text: String): KidsConfig? = runCatching {
        val o = Js.parseObject(text)
        KidsConfig(KidsFilter(o.int("age")!!, o.bool("unrated") == true), o.str("pin")!!, o.str("base") ?: Profile.OWNER)
    }.getOrNull()

    private companion object {
        const val TAG = "KidsStore"
        val CONFIG = stringKey("kids")
        val ACTIVE = booleanKey("kids_active")
        val TRIES = stringKey("kids_tries")
    }
}
