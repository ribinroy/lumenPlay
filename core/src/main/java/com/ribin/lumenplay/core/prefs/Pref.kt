package com.ribin.lumenplay.core.prefs

import com.ribin.lumenplay.core.kv.KvKey
import com.ribin.lumenplay.core.kv.KvSnapshot
import com.ribin.lumenplay.core.kv.MutableKvSnapshot
import com.ribin.lumenplay.core.kv.stringKey
import com.ribin.lumenplay.core.kv.booleanKey
import com.ribin.lumenplay.core.kv.intKey
import com.ribin.lumenplay.core.time.TimeZones


/**
 * One typed preference stored in the single settings DataStore. [default] always equals the
 * value [get] returns on [AppSettings.DEFAULT], so the data classes are the one source of
 * truth for defaults. Reading never throws: a missing, mistyped or unknown stored value
 * falls back to [default] (or the nearest allowed value for [IntPref]).
 */
sealed class Pref<T>(
    /** DataStore key — stable, never rename (it is the on-disk format). */
    val key: String,
    /** Reads this setting from a decoded [AppSettings] (what the UI binds to). */
    val get: (AppSettings) -> T,
) {
    val default: T get() = get(AppSettings.DEFAULT)

    abstract fun read(p: KvSnapshot): T
    abstract fun write(p: MutableKvSnapshot, value: T)
    abstract fun remove(p: MutableKvSnapshot)

    /** True when a value is stored but can't be read back as-is (wrong type / unknown / out of range). */
    abstract fun isInvalid(p: KvSnapshot): Boolean

    override fun toString() = "Pref($key)"
}

class BoolPref(key: String, get: (AppSettings) -> Boolean) : Pref<Boolean>(key, get) {
    private val k = booleanKey(key)
    override fun read(p: KvSnapshot): Boolean = p.typed<Boolean>(k) ?: default
    override fun write(p: MutableKvSnapshot, value: Boolean) { p[k] = value }
    override fun remove(p: MutableKvSnapshot) { p.remove(k) }
    override fun isInvalid(p: KvSnapshot) = p.asMap().containsKey(k) && p.typed<Boolean>(k) == null
}

/** An int restricted to [choices]; a stored value outside them snaps to the nearest choice. */
class IntPref(
    key: String,
    val choices: List<Int>,
    /** Label for one value, e.g. "10 s". */
    val format: (Int) -> String,
    get: (AppSettings) -> Int,
) : Pref<Int>(key, get) {
    private val k = intKey(key)
    override fun read(p: KvSnapshot): Int {
        val v = p.typed<Int>(k) ?: return default
        return if (v in choices) v else choices.minBy { kotlin.math.abs(it.toLong() - v) }
    }
    override fun write(p: MutableKvSnapshot, value: Int) { p[k] = value }
    override fun remove(p: MutableKvSnapshot) { p.remove(k) }
    override fun isInvalid(p: KvSnapshot): Boolean {
        if (!p.asMap().containsKey(k)) return false
        val v = p.typed<Int>(k) ?: return true
        return v !in choices
    }
}

/** One of [values], stored by its stable [Choice.id]. */
class ChoicePref<E>(
    key: String,
    val values: List<E>,
    get: (AppSettings) -> E,
) : Pref<E>(key, get) where E : Enum<E>, E : Choice {
    private val k = stringKey(key)
    private val byId = values.associateBy { it.id }
    override fun read(p: KvSnapshot): E = p.typed<String>(k)?.let(byId::get) ?: default
    override fun write(p: MutableKvSnapshot, value: E) { p[k] = value.id }
    override fun remove(p: MutableKvSnapshot) { p.remove(k) }
    override fun isInvalid(p: KvSnapshot): Boolean =
        p.asMap().containsKey(k) && p.typed<String>(k)?.let(byId::get) == null
}

/** Ordered language list (ISO 639-2/B), stored as "eng,ger". Unknown codes are dropped. */
class LanguagesPref(key: String, get: (AppSettings) -> List<String>) : Pref<List<String>>(key, get) {
    private val k = stringKey(key)
    override fun read(p: KvSnapshot): List<String> = p.typed<String>(k)?.let(::decode) ?: default
    override fun write(p: MutableKvSnapshot, value: List<String>) { p[k] = encode(value) }
    override fun remove(p: MutableKvSnapshot) { p.remove(k) }
    override fun isInvalid(p: KvSnapshot) = p.asMap().containsKey(k) && p.typed<String>(k) == null

    companion object {
        fun encode(codes: List<String>): String =
            codes.mapNotNull(Languages::normalize).distinct().joinToString(",")

        fun decode(raw: String): List<String> =
            raw.split(',').mapNotNull { Languages.normalize(it) }.distinct()
    }
}

/** A time zone: [TimeZones.AUTOMATIC] or a zone id ("Europe/Berlin"). One this device can't show reads as the default. */
class ZonePref(key: String, get: (AppSettings) -> String) : Pref<String>(key, get) {
    private val k = stringKey(key)
    override fun read(p: KvSnapshot): String = p.typed<String>(k)?.takeIf(TimeZones::known) ?: default
    override fun write(p: MutableKvSnapshot, value: String) { p[k] = value }
    override fun remove(p: MutableKvSnapshot) { p.remove(k) }
    override fun isInvalid(p: KvSnapshot) = p.asMap().containsKey(k) && p.typed<String>(k)?.let(TimeZones::known) != true
}

/** Type-checked read: a value stored with another type reads as absent (never a ClassCastException). */
private inline fun <reified T> KvSnapshot.typed(k: KvKey<*>): T? = asMap()[k] as? T
