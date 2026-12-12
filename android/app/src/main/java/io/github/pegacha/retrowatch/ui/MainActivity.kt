package io.github.pegacha.retrowatch.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.pegacha.retrowatch.ble.ConnectionState
import io.github.pegacha.retrowatch.ui.theme.RetroWatchTheme

/** The app's screens. Few enough that a navigation library isn't worth it. */
private enum class Screen { MAIN, WATCH_SETTINGS, NOTIFICATION_APPS }

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            RetroWatchTheme {
                var screen by rememberSaveable { mutableStateOf(Screen.MAIN) }

                when (screen) {
                    Screen.MAIN -> MainScreen(
                        viewModel,
                        onOpenSettings = { screen = Screen.WATCH_SETTINGS },
                        onOpenNotificationApps = { screen = Screen.NOTIFICATION_APPS },
                    )
                    Screen.WATCH_SETTINGS -> {
                        val settings by viewModel.watchSettings.collectAsStateWithLifecycle()
                        val status by viewModel.watchStatus.collectAsStateWithLifecycle()
                        SettingsScreen(
                            saved = settings,
                            connected = status.connection == ConnectionState.READY,
                            onSave = { changed ->
                                viewModel.saveWatchSettings(changed)
                                screen = Screen.MAIN
                            },
                            onBack = { screen = Screen.MAIN },
                        )
                    }
                    Screen.NOTIFICATION_APPS -> {
                        val apps by viewModel.notificationAppList.collectAsStateWithLifecycle()
                        NotificationAppsScreen(
                            apps = apps,
                            onForwardedChange = viewModel::setAppForwarded,
                            onBack = { screen = Screen.MAIN },
                        )
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.onResume()
    }
}
