package com.ribin.lumenplay.ui.nav

import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.runtime.Composable
import androidx.navigation.NamedNavArgument
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable

private typealias Scope = AnimatedContentTransitionScope<NavBackStackEntry>

/**
 * A page of the app. As [composable], except that it stays as it is under Now playing while that comes out
 * of the bar over it and goes back there (ui/music/NowPlaying.kt moves itself).
 */
internal fun NavGraphBuilder.page(
    route: String,
    arguments: List<NamedNavArgument> = emptyList(),
    enterTransition: (Scope.() -> EnterTransition?)? = null,
    exitTransition: (Scope.() -> ExitTransition?)? = null,
    popEnterTransition: (Scope.() -> EnterTransition?)? = enterTransition,
    popExitTransition: (Scope.() -> ExitTransition?)? = exitTransition,
    content: @Composable AnimatedContentScope.(NavBackStackEntry) -> Unit,
) = composable(
    route, arguments,
    enterTransition = enterTransition,
    exitTransition = { if (targetState.destination.route == Routes.MUSIC_PLAYING) ExitTransition.KeepUntilTransitionsFinished else exitTransition?.invoke(this) },
    popEnterTransition = { if (initialState.destination.route == Routes.MUSIC_PLAYING) EnterTransition.None else popEnterTransition?.invoke(this) },
    popExitTransition = popExitTransition,
    content = content,
)
