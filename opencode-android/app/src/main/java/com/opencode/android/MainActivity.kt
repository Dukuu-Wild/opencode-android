package com.opencode.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.opencode.android.ui.LocalStrings
import com.opencode.android.ui.stringsFor
import androidx.compose.ui.Modifier
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.opencode.android.onboarding.OnboardingState
import com.opencode.android.storage.StoragePermission
import com.opencode.android.ui.ApiKeyScreen
import com.opencode.android.ui.ChatScreen
import com.opencode.android.ui.FolderScreen
import com.opencode.android.ui.MainScreen
import com.opencode.android.ui.SettingsScreen
import com.opencode.android.ui.StorageScreen
import com.opencode.android.ui.WelcomeScreen

class MainActivity : ComponentActivity() {

    private var storageGranted by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val onboarding = OnboardingState(this)

        setContent {
            MaterialTheme {
                val navController = rememberNavController()
                val start = remember { if (onboarding.completed) "main" else "welcome" }
                var language by remember { mutableStateOf(onboarding.language) }

                CompositionLocalProvider(LocalStrings provides stringsFor(language)) {
                Scaffold { padding ->
                    NavHost(
                        navController = navController,
                        startDestination = start,
                        modifier = Modifier.padding(padding),
                    ) {
                        composable("welcome") {
                            WelcomeScreen(onNext = { navController.navigate("storage") })
                        }
                        composable("storage") {
                            StorageScreen(
                                granted = storageGranted,
                                onRequest = { StoragePermission.request(this@MainActivity) },
                                onBack = { navController.popBackStack() },
                                onNext = { navController.navigate("folder") },
                            )
                        }
                        composable("folder") {
                            FolderScreen(
                                initialPath = onboarding.projectPath,
                                onBack = { navController.popBackStack() },
                                onNext = { path ->
                                    onboarding.projectPath = path
                                    navController.navigate("apikey")
                                },
                            )
                        }
                        composable("apikey") {
                            ApiKeyScreen(
                                initialProvider = onboarding.providerId,
                                onBack = { navController.popBackStack() },
                                onFinish = { provider, key, model ->
                                    onboarding.providerId = provider
                                    onboarding.model = model
                                    onboarding.completed = true
                                    navController.navigate("main") {
                                        popUpTo("welcome") { inclusive = true }
                                    }
                                    // auth.json is written during first agent start (rootfs
                                    // may not be extracted yet) — key passed via nav-scoped holder
                                    PendingSecrets.apiKey = key
                                },
                            )
                        }
                        composable("main") {
                            MainScreen(
                                onboarding = onboarding,
                                onOpenChat = { navController.navigate("chat") },
                                onOpenSettings = { navController.navigate("settings") },
                            )
                        }
                        composable("chat") {
                            ChatScreen(onBack = { navController.popBackStack() })
                        }
                        composable("settings") {
                            SettingsScreen(
                                onboarding = onboarding,
                                onBack = { navController.popBackStack() },
                                onLanguageChange = { language = it },
                            )
                        }
                    }
                }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        storageGranted = StoragePermission.isGranted(this)
    }
}

/** Holds the API key between the wizard finishing and the first agent start.
 *  Never persisted on the Android side. */
object PendingSecrets {
    var apiKey: String? = null
}
