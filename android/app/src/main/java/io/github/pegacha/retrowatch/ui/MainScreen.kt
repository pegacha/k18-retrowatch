package io.github.pegacha.retrowatch.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.pegacha.retrowatch.ble.FoundWatch
import io.github.pegacha.retrowatch.data.Permissions

/** The bottom bar's tabs. */
private enum class Tab(val label: String, val icon: ImageVector) {
    TODAY("Today", Icons.Filled.Favorite),
    WATCH("Watch", Icons.Filled.Info),
    SETTINGS("Settings", Icons.Filled.Settings),
    PHONE("Phone", Icons.Filled.Phone),
}

/**
 * The app's single screen. Until the app has its permissions and a paired watch it shows
 * the setup step; after that, four tabs on a bottom bar.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(viewModel: MainViewModel) {
    val status by viewModel.watchStatus.collectAsStateWithLifecycle()
    val permissions by viewModel.permissions.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(Tab.TODAY) }
    var choosingNotificationApps by rememberSaveable { mutableStateOf(false) }

    if (choosingNotificationApps) {
        val apps by viewModel.notificationAppList.collectAsStateWithLifecycle()
        NotificationAppsScreen(
            apps = apps,
            onForwardedChange = viewModel::setAppForwarded,
            onBack = { choosingNotificationApps = false },
        )
        return
    }

    val setupDone = permissions.allGranted && status.savedAddress != null
    Scaffold(
        topBar = { TopAppBar(title = { Text(if (setupDone) tab.label else "RetroWatch") }) },
        bottomBar = {
            if (setupDone) {
                NavigationBar {
                    Tab.entries.forEach { item ->
                        NavigationBarItem(
                            selected = item == tab,
                            onClick = { tab = item },
                            icon = { Icon(item.icon, contentDescription = null) },
                            label = { Text(item.label) },
                        )
                    }
                }
            }
        },
    ) { padding ->
        val modifier = Modifier.padding(padding)
        when {
            !permissions.allGranted -> TabContent(modifier) { PermissionsStep(onGranted = viewModel::onResume) }
            status.savedAddress == null -> TabContent(modifier) { PairingStep(viewModel) }
            else -> when (tab) {
                Tab.TODAY -> TodayTab(viewModel, modifier)
                Tab.WATCH -> WatchTab(viewModel, modifier)
                Tab.SETTINGS -> SettingsTab(viewModel, modifier)
                Tab.PHONE -> PhoneTab(viewModel, modifier, onChooseNotificationApps = { choosingNotificationApps = true })
            }
        }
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
