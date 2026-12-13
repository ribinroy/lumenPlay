package com.ribin.lumenplay.core.kv

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * :core's platform-neutral key → value storage, shaped like DataStore Preferences (what backs it
 * on Android: core.platform.DataStoreKeyValueStore) so the stores read the same either way.
 * Values are Boolean / Int / Long / Float / Double / String / Set<String>.
 */
interface KeyValueStore {
    /** Every committed snapshot (the current one first). */
    val data: Flow<KvSnapshot>

    /** Atomically change the stored values; returns the snapshot written. */
    suspend fun edit(transform: suspend (MutableKvSnapshot) -> Unit): KvSnapshot
}

/** A stored key: its [name] is the on-disk format (never rename). Keys are equal by name. */
class KvKey<T>(val name: String) {
    override fun equals(other: Any?) = other is KvKey<*> && other.name == name
    override fun hashCode() = name.hashCode()
    override fun toString() = name
}

fun booleanKey(name: String) = KvKey<Boolean>(name)
fun intKey(name: String) = KvKey<Int>(name)
fun longKey(name: String) = KvKey<Long>(name)
fun stringKey(name: String) = KvKey<String>(name)

/** One snapshot of a [KeyValueStore]. Equal when they hold the same keys and values. */
open class KvSnapshot internal constructor(protected val map: MutableMap<KvKey<*>, Any>) {
    /** The stored value (unchecked: a value stored with another type fails where it is used, as in DataStore). */
    @Suppress("UNCHECKED_CAST")
    operator fun <T> get(key: KvKey<T>): T? = map[key] as T?

    operator fun contains(key: KvKey<*>): Boolean = map.containsKey(key)

    /** Every stored value by key (read-only view). */
    fun asMap(): Map<KvKey<*>, Any> = map

    /** A changeable copy. */
    fun toMutable(): MutableKvSnapshot = MutableKvSnapshot(LinkedHashMap(map))

    /** An unchangeable copy. */
    fun toSnapshot(): KvSnapshot = KvSnapshot(LinkedHashMap(map))

    override fun equals(other: Any?) = other is KvSnapshot && other.map == map
    override fun hashCode() = map.hashCode()
    override fun toString() = map.toString()

    companion object {
        val EMPTY: KvSnapshot = KvSnapshot(LinkedHashMap())
    }
}

class MutableKvSnapshot internal constructor(map: MutableMap<KvKey<*>, Any>) : KvSnapshot(map) {
    operator fun <T> set(key: KvKey<T>, value: T) {
        map[key] = requireNotNull(value) { "null value for $key" }
    }

    fun remove(key: KvKey<*>) {
        map.remove(key)
    }

    fun clear() = map.clear()
}

fun emptyKv(): KvSnapshot = KvSnapshot.EMPTY

fun mutableKvOf(vararg pairs: Pair<KvKey<*>, Any>): MutableKvSnapshot = MutableKvSnapshot(linkedMapOf(*pairs))

/** An in-memory [KeyValueStore] (tests, previews); nothing persists. */
class InMemoryKeyValueStore(initial: KvSnapshot = KvSnapshot.EMPTY) : KeyValueStore {
    private val state = MutableStateFlow(initial.toSnapshot())
    private val lock = Mutex()
    override val data: Flow<KvSnapshot> = state

    override suspend fun edit(transform: suspend (MutableKvSnapshot) -> Unit): KvSnapshot = lock.withLock {
        val next = state.value.toMutable().also { transform(it) }.toSnapshot()
        state.value = next
        next
    }
}
