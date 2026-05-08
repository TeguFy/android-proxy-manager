package com.tegufy.proxymanager.ui

import androidx.compose.runtime.Composable
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.hilt.navigation.compose.hiltViewModel
import com.tegufy.proxymanager.viewmodel.ProxyViewModel

sealed class Screen(val route: String) {
    object Home : Screen("home")
    object AddProxy : Screen("add_proxy?id={id}") {
        fun route(id: Long? = null) = if (id != null) "add_proxy?id=$id" else "add_proxy?id=-1"
    }
    object AppList : Screen("app_list")
    object Settings : Screen("settings")
}

@Composable
fun NavGraph(navController: NavHostController) {
    val viewModel: ProxyViewModel = hiltViewModel()

    NavHost(navController = navController, startDestination = Screen.Home.route) {
        composable(Screen.Home.route) {
            HomeScreen(navController = navController, viewModel = viewModel)
        }
        composable(Screen.AddProxy.route) { backStack ->
            val id = backStack.arguments?.getString("id")?.toLongOrNull() ?: -1L
            AddProxyScreen(
                editId = id.takeIf { it > 0 },
                viewModel = viewModel,
                onBack = { navController.popBackStack() }
            )
        }
        composable(Screen.AppList.route) {
            AppProxyScreen(
                viewModel = viewModel,
                onBack = { navController.popBackStack() }
            )
        }
        composable(Screen.Settings.route) {
            SettingsScreen(
                viewModel = viewModel,
                onBack = { navController.popBackStack() }
            )
        }
    }
}
