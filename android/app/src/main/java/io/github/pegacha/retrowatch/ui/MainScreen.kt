package io.github.pegacha.retrowatch.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.pegacha.retrowatch.ble.ConnectionState
import io.github.pegacha.retrowatch.ble.FoundWatch
import io.github.pegacha.retrowatch.data.Permissions
import io.github.pegacha.retrowatch.watch.WatchStatus

/** The tabs on the floating bar. */
private enum class Tab(val label: String, val icon: ImageVector) {
    TODAY("Today", Icons.Filled.Favorite),
    WATCH("Watch", Icons.Filled.Info),
    SETTINGS("Settings", Icons.Filled.Settings),
    PHONE("Phone", Icons.Filled.Phone),
}

/**
 * The app's single screen. Until the app has its permissions and a paired watch it shows
 * the setup step; after that, four tabs on a floating bar.
 */
@Composable
fun MainScreen(viewModel: MainViewModel) {
    val status by viewModel.watchStatus.collectAsStateWithLifecycle()
    val permissions by viewModel.permissions.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(Tab.TODAY) }
    var choosingNotificationApps by rememberSaveable { mutableStateOf(false) }
    val setupDone = permissions.allGranted && status.savedAddress != null

    AppBackground {
        if (choosingNotificationApps) {
            val apps by viewModel.notificationAppList.collectAsStateWithLifecycle()
            NotificationAppsScreen(
                apps = apps,
                onForwardedChange = viewModel::setAppForwarded,
                onBack = { choosingNotificationApps = false },
            )
            return@AppBackground
        }

        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                ScreenHeader(if (setupDone) tab.label else "RetroWatch") {
                    if (setupDone) ConnectionPill(status)
                }
            },
            bottomBar = {
                if (setupDone) {
                    FloatingBar {
                        Tab.entries.forEach { item ->
                            FloatingBarItem(selected = item == tab, label = item.label, icon = item.icon, onClick = { tab = item })
                        }
                    }
                }
            },
        ) { padding ->
            val modifier = Modifier.padding(padding)
            when {
                !permissions.allGranted -> TabContent(modifier) { PermissionsStep(onGranted = viewModel::onResume) }
                status.savedAddress == null -> TabContent(modifier) { PairingStep(viewModel) }
                else -> Crossfade(targetState = tab, label = "tab") { shown ->
                    when (shown) {
                        Tab.TODAY -> TodayTab(viewModel, modifier)
                        Tab.WATCH -> WatchTab(viewModel, modifier)
                        Tab.SETTINGS -> SettingsTab(viewModel, modifier)
                        Tab.PHONE -> PhoneTab(viewModel, modifier, onChooseNotificationApps = { choosingNotificationApps = true })
                    }
                }
            }
        }
    }
}

/** The connection state and battery, at the top right of every tab. */
@Composable
private fun ConnectionPill(status: WatchStatus) {
    val colors = MaterialTheme.colorScheme
    when (status.connection) {
        ConnectionState.READY -> StatusPill(
            text = status.batteryPercent?.let { if (status.charging) "$it% ⚡" else "$it%" } ?: "Connected",
            dotColor = colors.tertiary,
        )
        ConnectionState.CONNECTING -> StatusPill("Connecting", dotColor = colors.secondary)
        ConnectionState.DISCONNECTED -> StatusPill("Offline", dotColor = colors.error)
    }
}

@Composable
private fun PermissionsStep(onGranted: () -> Unit) {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        onGranted()
    }

    Section(title = "Permissions needed") {
        Text("RetroWatch needs Bluetooth access to find and talk to your watch, and permission to show a notification while it stays connected.")
        Button(onClick = { launcher.launch(Permissions.all) }) { Text("Grant permissions") }
    }
}

@Composable
private fun PairingStep(viewModel: MainViewModel) {
    val scan by viewModel.scan.collectAsStateWithLifecycle()

    Section(title = "Pair your watch") {
        Text("Wake the watch and make sure no other app is connected to it.")

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = viewModel::startScan, enabled = !scan.isScanning) { Text("Find my watch") }
            if (scan.isScanning) CircularProgressIndicator()
        }

        scan.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }

        scan.foundWatches.forEach { watch: FoundWatch ->
            Text(
                text = "${watch.name}  ·  ${watch.address}  ·  ${watch.signalStrength} dBm",
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { viewModel.pair(watch) }
                    .padding(vertical = 12.dp),
            )
        }

        if (!scan.isScanning && scan.foundWatches.isEmpty() && scan.error == null) {
            Text("No watch found yet.", style = MaterialTheme.typography.bodySmall)
        }
    }
}
