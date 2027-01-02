package com.ribin.lumenplay.ui.home

import androidx.compose.runtime.Composable

/** A child recomposition scope: state read inside [content] recomposes only this. */
@Composable
fun Deferred(content: @Composable () -> Unit) = content()
