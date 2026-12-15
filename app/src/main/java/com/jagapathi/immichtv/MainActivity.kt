package com.jagapathi.immichtv

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.ViewTreeObserver
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.compose.rememberNavController
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Surface
import com.jagapathi.immichtv.data.AppSettings
import com.jagapathi.immichtv.data.PreferenceRepository
import com.jagapathi.immichtv.ui.navigation.Auth
import com.jagapathi.immichtv.ui.navigation.Main
import com.jagapathi.immichtv.ui.navigation.NavGraph
import com.jagapathi.immichtv.ui.navigation.Profiles
import com.jagapathi.immichtv.ui.theme.ImmichTVTheme
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.MutableStateFlow
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var repository: PreferenceRepository

    private val relaunchTick = MutableStateFlow(0)

    @OptIn(ExperimentalTvMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        keepSplashScreenUntilSettingsLoad()

        setContent {
            val settings by repository.settings.collectAsStateWithLifecycle()
            val loadedSettings = settings ?: return@setContent
            // Decided once: later logins, profile switches, and logouts navigate explicitly.
            // Open directly when a single unlocked profile is active; otherwise show the picker.
            val startDestination: Any = remember { initialDestinationFor(loadedSettings) }

            ImmichTVTheme(appTheme = loadedSettings.theme) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    val navController = rememberNavController()
                    val tick by relaunchTick.collectAsStateWithLifecycle()

                    // On Android 12+, Back moves the root singleTask activity to the back instead of
                    // finishing it. When reopened from the TV launcher, return to the picker if
                    // multiple profiles exist or the active profile is PIN-locked.
                    LaunchedEffect(tick) {
                        if (tick == 0) return@LaunchedEffect
                        val current = repository.settings.value ?: return@LaunchedEffect
                        val destination: Any = when {
                            current.profiles.isEmpty() -> Auth()
                            shouldShowProfilePicker(current) -> Profiles
                            else -> return@LaunchedEffect
                        }
                        val alreadyRoot = navController.previousBackStackEntry == null && when (destination) {
                            is Profiles -> navController.currentDestination?.hasRoute<Profiles>() == true
                            is Auth -> navController.currentDestination?.hasRoute<Auth>() == true
                            else -> false
                        }
                        if (!alreadyRoot) {
                            navController.navigate(destination) {
                                popUpTo(navController.graph.id) { inclusive = true }
                            }
                        }
                    }

                    NavGraph(
                        navController = navController,
                        startDestination = startDestination
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.action == Intent.ACTION_MAIN) {
            relaunchTick.value++
        }
    }

    /**
     * Holds the system splash screen until settings are read, so the first frame already has
     * the chosen theme and the right screen instead of flashing defaults.
     */
    private fun keepSplashScreenUntilSettingsLoad() {
        val content = findViewById<View>(android.R.id.content)
        content.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (repository.settings.value == null) return false
                content.viewTreeObserver.removeOnPreDrawListener(this)
                return true
            }
        })
    }

    companion object {
        internal fun shouldShowProfilePicker(settings: AppSettings): Boolean {
            val active = settings.activeProfile
            return settings.profiles.isNotEmpty() &&
                (settings.profiles.size > 1 || active == null || active.hasPin)
        }

        internal fun initialDestinationFor(settings: AppSettings): Any {
            val active = settings.activeProfile
            return when {
                settings.profiles.isEmpty() -> Auth()
                settings.profiles.size == 1 && active != null && !active.hasPin -> Main(active.id)
                else -> Profiles
            }
        }
    }
}
