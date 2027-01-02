package com.ribin.lumenplay.ui.phone

import androidx.compose.runtime.Composable

/** Release builds have no demo mode (the debug source set has the real ones); never reached. */
@Suppress("UNUSED_PARAMETER")
@Composable
fun DemoPhonePlayer(serverKey: String, id: String, onExit: () -> Unit, together: Boolean = false) = Unit

fun demoSignIn(): SignInModel = error("not in this build")
