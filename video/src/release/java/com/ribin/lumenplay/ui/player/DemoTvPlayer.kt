package com.ribin.lumenplay.ui.player

import androidx.compose.runtime.Composable

/** Release builds have no demo mode (the debug source set has the real one); never reached. */
@Suppress("UNUSED_PARAMETER")
@Composable
fun DemoTvPlayer(serverKey: String, id: String, onExit: () -> Unit, together: Boolean = false) = Unit
