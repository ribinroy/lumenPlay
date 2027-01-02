package com.ribin.lumenplay.data

import kotlinx.coroutines.flow.MutableStateFlow

/**
 * App-wide UI flags, provided to Compose at the root (LumenPlayRoot). The ONE hook for
 * Settings: wire [lightweight] to the persisted `lightweightMode` pref once it exists
 * (default false = the full LumenTV look).
 */
object UiFlags {
    val lightweight = MutableStateFlow(false)
    val navSoundEnabled = MutableStateFlow(true)
    val navSoundVolume = MutableStateFlow(0.55f)
}
