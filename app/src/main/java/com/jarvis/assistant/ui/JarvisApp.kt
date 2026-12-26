package com.jarvis.assistant.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.jarvis.assistant.ui.home.JarvisHomeScreen
import com.jarvis.assistant.ui.home.JarvisViewModel
import com.jarvis.assistant.ui.settings.JarvisSettingsScreen
import com.jarvis.assistant.ui.theme.JarvisTheme

object JarvisRoutes {
    const val ROUTE_HOME = "jarvis_home"
    const val ROUTE_SETTINGS = "jarvis_settings"
}

@Composable
fun JarvisApp(
    wakePhraseFromIntent: String? = null,
    onConsumeWakeIntent: () -> Unit = {}
) {
    val viewModel: JarvisViewModel = viewModel()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val navController = rememberNavController()

    LaunchedEffect(wakePhraseFromIntent) {
        if (!wakePhraseFromIntent.isNullOrBlank()) {
            viewModel.handleWakeWordDetected(wakePhraseFromIntent)
            onConsumeWakeIntent()
        }
    }

    JarvisTheme(themeMode = settings.themeMode) {
        NavHost(
            navController = navController,
            startDestination = JarvisRoutes.ROUTE_HOME
        ) {
            composable(JarvisRoutes.ROUTE_HOME) {
                JarvisHomeScreen(
                    viewModel = viewModel,
                    onOpenSettings = {
                        navController.navigate(JarvisRoutes.ROUTE_SETTINGS) {
                            launchSingleTop = true
                        }
                    }
                )
            }
            composable(JarvisRoutes.ROUTE_SETTINGS) {
                JarvisSettingsScreen(
                    viewModel = viewModel,
                    onBack = { navController.popBackStack() }
                )
            }
        }
    }
}
