package com.subforge.app.ui.navigation

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.subforge.app.SubForgeApplication
import com.subforge.app.ui.screens.EditorScreen
import com.subforge.app.ui.screens.HomeScreen
import com.subforge.app.ui.screens.ModelsScreen
import com.subforge.app.ui.screens.SettingsScreen

private enum class TopTab(val route: String, val label: String, val icon: ImageVector) {
    HOME("home", "项目", Icons.Default.Home),
    MODELS("models", "模型中心", Icons.Default.Memory),
    SETTINGS("settings", "翻译设置", Icons.Default.Tune)
}

@Composable
fun SubForgeApp(app: SubForgeApplication) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val showBottomBar = TopTab.entries.any { it.route == currentRoute }

    Scaffold(
        bottomBar = {
            if (showBottomBar) {
                NavigationBar {
                    TopTab.entries.forEach { tab ->
                        NavigationBarItem(
                            selected = currentRoute == tab.route,
                            onClick = {
                                if (currentRoute != tab.route) {
                                    navController.navigate(tab.route) {
                                        popUpTo(TopTab.HOME.route) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                }
                            },
                            icon = { Icon(tab.icon, contentDescription = tab.label) },
                            label = { Text(tab.label) }
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = TopTab.HOME.route,
            modifier = Modifier.padding(innerPadding)
        ) {
            composable(TopTab.HOME.route) {
                HomeScreen(
                    app = app,
                    onOpenProject = { projectId ->
                        navController.navigate("editor/$projectId")
                    },
                    onOpenModels = {
                        navController.navigate(TopTab.MODELS.route) {
                            launchSingleTop = true
                        }
                    }
                )
            }
            composable(TopTab.MODELS.route) {
                ModelsScreen(app = app)
            }
            composable(TopTab.SETTINGS.route) {
                SettingsScreen(app = app)
            }
            composable(
                route = "editor/{projectId}",
                arguments = listOf(navArgument("projectId") { type = NavType.LongType })
            ) { entry ->
                val projectId = entry.arguments?.getLong("projectId") ?: return@composable
                EditorScreen(
                    app = app,
                    projectId = projectId,
                    onNavigateBack = { navController.popBackStack() },
                    onOpenModels = { navController.navigate(TopTab.MODELS.route) }
                )
            }
        }
    }
}
