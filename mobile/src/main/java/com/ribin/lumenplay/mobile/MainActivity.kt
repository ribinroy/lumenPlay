package com.ribin.lumenplay.mobile

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.ribin.lumenplay.mobile.signin.SignInScreen
import com.ribin.lumenplay.mobile.ui.Routes
import com.ribin.lumenplay.mobile.ui.details.DetailsScreen
import com.ribin.lumenplay.mobile.ui.home.HomeScreen
import com.ribin.lumenplay.mobile.ui.player.PlayerScreen
import com.ribin.lumenplay.mobile.ui.theme.Lumen
import com.ribin.lumenplay.mobile.ui.theme.LumenMobileTheme
import kotlinx.coroutines.flow.map

/** Single activity: Compose navigation between sign-in, Home, Details and the player. */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val graph = (application as MobileApp).graph
        setContent {
            LumenMobileTheme { Root(graph) }
        }
    }
}

@Composable
private fun Root(graph: MobileGraph) {
    // null until the stored servers are read: then sign-in (nothing configured) or Home
    val configured by remember(graph) { graph.serverStore.servers.map { !it.isEmpty } }.collectAsState(initial = null)
    // the start destination is decided once (signing in later navigates; it never resets the graph)
    var start by rememberSaveable { mutableStateOf<String?>(null) }
    if (start == null) configured?.let { start = if (it) Routes.HOME else Routes.SIGN_IN }
    val startRoute = start
    if (startRoute == null) {
        Box(Modifier.fillMaxSize().background(Lumen.Bg))
        return
    }
    val nav = rememberNavController()
    NavHost(nav, startDestination = startRoute, modifier = Modifier.fillMaxSize().background(Lumen.Bg)) {
        composable(Routes.SIGN_IN) {
            val canClose = configured == true && nav.previousBackStackEntry != null
            SignInScreen(
                canClose = canClose,
                onDone = {
                    if (nav.previousBackStackEntry != null) nav.popBackStack()
                    else nav.navigate(Routes.HOME) { popUpTo(Routes.SIGN_IN) { inclusive = true } }
                },
            )
        }
        composable(Routes.HOME) {
            HomeScreen(
                onOpen = { nav.navigate(Routes.details(it)) },
                onPlay = { nav.navigate(Routes.player(it)) },
                onAddServer = { nav.navigate(Routes.SIGN_IN) },
            )
        }
        composable(
            Routes.DETAILS,
            arguments = listOf(
                navArgument(Routes.ARG_SERVER) { type = NavType.StringType },
                navArgument(Routes.ARG_ID) { type = NavType.StringType },
            ),
        ) {
            DetailsScreen(
                onBack = { nav.popBackStack() },
                onPlay = { item, pos -> nav.navigate(Routes.player(item, pos)) },
                onOpenVersion = { v -> nav.navigate(Routes.details(v)) { popUpTo(Routes.DETAILS) { inclusive = true } } },
            )
        }
        composable(
            Routes.PLAYER,
            arguments = listOf(
                navArgument(Routes.ARG_SERVER) { type = NavType.StringType },
                navArgument(Routes.ARG_ID) { type = NavType.StringType },
                navArgument(Routes.ARG_POS) { type = NavType.LongType; defaultValue = Routes.POS_AUTO },
            ),
        ) {
            PlayerScreen(onExit = { nav.popBackStack() })
        }
    }
}
