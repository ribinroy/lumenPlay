package com.ribin.lumenplay.core.util

/**
 * [sortedBy] with [key] worked out once per element. `sortedBy` runs its selector twice per
 * comparison (≈ 2·n·log n times), which is a lot of Unicode normalising and regexes for a list
 * of names. Same order: stable, ties as they came.
 */
inline fun <T, K : Comparable<K>> Iterable<T>.sortedByOnce(key: (T) -> K): List<T> =
    map { it to key(it) }.sortedBy { it.second }.map { it.first }
