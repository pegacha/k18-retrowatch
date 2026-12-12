package io.github.pegacha.retrowatch.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.pegacha.retrowatch.health.HealthConnectExport
import io.github.pegacha.retrowatch.health.HealthConnectState
import io.github.pegacha.retrowatch.update.UpdateState
import java.time.format.DateTimeFormatter

/** What RetroWatch does on the phone: notifications, Health Connect and its own updates. */
@Composable
fun PhoneTab(viewModel: MainViewModel, modifier: Modifier, onChooseNotificationApps: () -> Unit) {
    val permissions by viewModel.permissions.collectAsStateWithLifecycle()
    val healthConnect by viewModel.healthConnect.collectAsStateWithLifecycle()
    val updates by viewModel.updates.collectAsStateWithLifecycle()

    TabContent(modifier) {
        NotificationsSection(permissions.notificationAccess, onChooseNotificationApps)
        HealthConnectSection(healthConnect, onPermissionsChanged = viewModel::onResume)
        UpdatesSection(updates, permissions.installUpdates, viewModel::checkForUpdates)
    }
}

@Composable
private fun NotificationsSection(granted: Boolean, onChooseApps: () -> Unit) {
    val context = LocalContext.current

    Section(title = "Notifications") {
        if (granted) {
            Text("On. New phone notifications are sent to the watch.")
            OutlinedButton(onClick = onChooseApps) { Text("Choose apps") }
        } else {
            Text("Off. Allow RetroWatch to read notifications so it can forward them to the watch.")
            Button(onClick = { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }) {
                Text("Open notification access settings")
            }
        }
    }
}

@Composable
private fun HealthConnectSection(healthConnect: HealthConnectState, onPermissionsChanged: () -> Unit) {
    val timeFormat = DateTimeFormatter.ofPattern("HH:mm")
    val requestPermissions = rememberLauncherForActivityResult(
        PermissionController.createRequestPermissionResultContract(),
    ) { onPermissionsChanged() }

    Section(title = "Health Connect") {
        when {
            !healthConnect.available -> Text("Health Connect isn't available on this phone.")
            !healthConnect.permitted -> {
                Text("Copy steps, sleep, heart rate, blood pressure and SpO₂ to Health Connect, for other health apps.")
                Button(onClick = { requestPermissions.launch(HealthConnectExport.PERMISSIONS) }) { Text("Connect") }
            }
            else -> {
                Text("On. Watch data is copied after every sync.")
                InfoRow("Last copied", healthConnect.lastExport?.format(timeFormat) ?: "-")
            }
        }
        healthConnect.error?.let { Text("Last copy failed: $it", style = MaterialTheme.typography.bodySmall) }
    }
}

@Composable
private fun UpdatesSection(updates: UpdateState, canInstall: Boolean, onCheckNow: () -> Unit) {
    val context = LocalContext.current
    val timeFormat = DateTimeFormatter.ofPattern("HH:mm")

    Section(title = "App updates") {
        InfoRow("Installed", "build ${updates.installedBuild}")
        InfoRow("Last checked", updates.lastChecked?.format(timeFormat) ?: "-")
        Text(updates.message, style = MaterialTheme.typography.bodyMedium)
        if (!canInstall) {
            Text("Allow RetroWatch to install apps so it can update itself.")
            Button(onClick = {
                val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                context.startActivity(intent)
            }) { Text("Allow updates") }
        }
        OutlinedButton(onClick = onCheckNow) { Text("Check now") }
    }
}
