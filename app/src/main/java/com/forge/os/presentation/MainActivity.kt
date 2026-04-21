package com.forge.os.presentation

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.forge.os.presentation.screens.ChatScreen
import com.forge.os.presentation.screens.OnboardingScreen
import com.forge.os.presentation.screens.OnboardingViewModel
import com.forge.os.presentation.screens.SettingsScreen
import com.forge.os.presentation.screens.StatusScreen
import com.forge.os.presentation.screens.WorkspaceScreen
import com.forge.os.presentation.theme.ForgeTheme
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            ForgeTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    val navController = rememberNavController()
                    val context = LocalContext.current
                    val startDest = if (OnboardingViewModel.isOnboarded(context)) "chat" else "onboarding"

                    NavHost(
                        navController = navController,
                        startDestination = startDest
                    ) {
                        composable("onboarding") {
                            OnboardingScreen(
                                onDone = {
                                    navController.navigate("chat") {
                                        popUpTo("onboarding") { inclusive = true }
                                    }
                                }
                            )
                        }
                        composable("chat") {
                            ChatScreen(
                                onNavigateToWorkspace = { navController.navigate("workspace") },
                                onNavigateToSettings = { navController.navigate("settings") },
                                onNavigateToStatus = { navController.navigate("status") }
                            )
                        }
                        composable("workspace") {
                            WorkspaceScreen(onNavigateBack = { navController.popBackStack() })
                        }
                        composable("settings") {
                            SettingsScreen(onNavigateBack = { navController.popBackStack() })
                        }
                        composable("status") {
                            StatusScreen(onNavigateBack = { navController.popBackStack() })
                        }
                    }
                }
            }
        }
    }
}
