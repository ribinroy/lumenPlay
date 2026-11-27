package com.ribin.lumenplay.core.prefs

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey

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

    abstract fun read(p: Preferences): T
    abstract fun write(p: MutablePreferences, value: T)
    abstract fun remove(p: MutablePreferences)

    /** True when a value is stored but can't be read back as-is (wrong type / unknown / out of range). */
    abstract fun isInvalid(p: Preferences): Boolean

    override fun toString() = "Pref($key)"
}

class BoolPref(key: String, get: (AppSettings) -> Boolean) : Pref<Boolean>(key, get) {
    private val k = booleanPreferencesKey(key)
    override fun read(p: Preferences): Boolean = p.typed<Boolean>(k) ?: default
    override fun write(p: MutablePreferences, value: Boolean) { p[k] = value }
    override fun remove(p: MutablePreferences) { p.remove(k) }
    override fun isInvalid(p: Preferences) = p.asMap().containsKey(k) && p.typed<Boolean>(k) == null
}

/** An int restricted to [choices]; a stored value outside them snaps to the nearest choice. */
class IntPref(
    key: String,
    val choices: List<Int>,
    /** Label for one value, e.g. "10 s". */
    val format: (Int) -> String,
    get: (AppSettings) -> Int,
) : Pref<Int>(key, get) {
    private val k = intPreferencesKey(key)
    override fun read(p: Preferences): Int {
        val v = p.typed<Int>(k) ?: return default
        return if (v in choices) v else choices.minBy { kotlin.math.abs(it.toLong() - v) }
    }
    override fun write(p: MutablePreferences, value: Int) { p[k] = value }
    override fun remove(p: MutablePreferences) { p.remove(k) }
    override fun isInvalid(p: Preferences): Boolean {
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
    private val k = stringPreferencesKey(key)
    private val byId = values.associateBy { it.id }
    override fun read(p: Preferences): E = p.typed<String>(k)?.let(byId::get) ?: default
    override fun write(p: MutablePreferences, value: E) { p[k] = value.id }
    override fun remove(p: MutablePreferences) { p.remove(k) }
    override fun isInvalid(p: Preferences): Boolean =
        p.asMap().containsKey(k) && p.typed<String>(k)?.let(byId::get) == null
}

/** Ordered language list (ISO 639-2/B), stored as "eng,ger". Unknown codes are dropped. */
class LanguagesPref(key: String, get: (AppSettings) -> List<String>) : Pref<List<String>>(key, get) {
    private val k = stringPreferencesKey(key)
    override fun read(p: Preferences): List<String> = p.typed<String>(k)?.let(::decode) ?: default
    override fun write(p: MutablePreferences, value: List<String>) { p[k] = encode(value) }
    override fun remove(p: MutablePreferences) { p.remove(k) }
    override fun isInvalid(p: Preferences) = p.asMap().containsKey(k) && p.typed<String>(k) == null

    companion object {
        fun encode(codes: List<String>): String =
            codes.mapNotNull(Languages::normalize).distinct().joinToString(",")

        fun decode(raw: String): List<String> =
            raw.split(',').mapNotNull { Languages.normalize(it) }.distinct()
    }
}

/** Type-checked read: a value stored with another type reads as absent (never a ClassCastException). */
private inline fun <reified T> Preferences.typed(k: Preferences.Key<*>): T? = asMap()[k] as? T
