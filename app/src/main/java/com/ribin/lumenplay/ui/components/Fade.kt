package com.ribin.lumenplay.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember

/**
 * Is anything of this fade (0..1) to be seen? For `if (!fade.showing()) return`: the caller
 * recomposes when that changes, not on every frame of the fade — as long as it reads the value
 * itself in draw blocks (`graphicsLayer { alpha = … }`) only.
 */
@Composable
internal fun State<Float>.showing(): Boolean {
    val shown by remember(this) { derivedStateOf { value > 0.001f } }
    return shown
}
