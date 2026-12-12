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

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            RetroWatchTheme {
                var showingSettings by rememberSaveable { mutableStateOf(false) }

                if (showingSettings) {
                    val settings by viewModel.watchSettings.collectAsStateWithLifecycle()
                    val status by viewModel.watchStatus.collectAsStateWithLifecycle()
                    SettingsScreen(
                        saved = settings,
                        connected = status.connection == ConnectionState.READY,
                        onSave = { changed ->
                            viewModel.saveWatchSettings(changed)
                            showingSettings = false
                        },
                        onBack = { showingSettings = false },
                    )
                } else {
                    MainScreen(viewModel, onOpenSettings = { showingSettings = true })
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.onResume()
    }
}
