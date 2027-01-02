package com.ribin.lumenplay.data

/** Release builds: no dev seed (the debug source set has the real one). */
object DevSeed {
    @Suppress("UNUSED_PARAMETER", "RedundantSuspendModifier")
    suspend fun seedIfNeeded(graph: AppGraph) = Unit
}
